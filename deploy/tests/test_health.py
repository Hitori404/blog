"""健康探测离线回归。所有 HTTP 连接、验证文件和数据库查询都由测试替身提供。"""
import ssl
import tempfile
import unittest
from pathlib import Path
from unittest.mock import call, patch

from deploy import health, host
from deploy.artifact import Pause


def success(body, mime="text/html"):
    return 200, mime, None, body


def page(path, content):
    return success((f'<html><head><link rel="canonical" href="{health.SITE}{path}">'
                    f'</head><body><main>{content}</main></body></html>').encode())


def article(article_id, private=""):
    return page(f"/articles/{article_id}", f'<div data-article-id="{article_id}"{private}>'
                '<h1 class="article-title">示例</h1><article class="prose reading"></article></div>')


def sitemap(ids):
    paths = ["/", "/archive"] + [f"/articles/{i}" for i in ids]
    links = "".join(f"<url><loc>{health.SITE}{p}</loc></url>" for p in paths)
    xml = f'<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">{links}</urlset>'
    return success(xml.encode(), "application/xml")


class PublicChecksTest(unittest.TestCase):
    def setUp(self):
        icon = Path(__file__).resolve().parents[2] / "src/main/resources/static/favicon.png"
        directory = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(health, "VERIFICATION_DIR", directory))
        self.verification = directory / ("google" + "0" * 16 + ".html")
        self.verification.write_bytes(b"fixture")
        self.responses = {
            "/": page("/", '最新文章 <link rel="icon" href="/favicon.png">'),
            "/archive": page("/archive", "文章归档"),
            "/favicon.png": success(icon.read_bytes(), "image/png"),
            "/robots.txt": success(f"Sitemap: {health.SITE}/sitemap.xml\n".encode(), "text/plain"),
            "/sitemap.xml": sitemap([15, 70]),
            "/articles/15": article(15, ' data-private="false"'),
            "/articles/70": article(70),
            "/admin/login": success(b'<form action="/admin/login" method="post"><input name="username">'
                                    b'<input type="password" name="password"><input name="_csrf"></form>'),
            "/admin": (302, "text/html", "/admin/login", b""),
            "/admin/reviews": (303, "text/html", health.SITE + "/admin/login", b""),
            "/" + self.verification.name: success(b"fixture"),
        }
        self.get = self.enterContext(patch.object(health, "get", side_effect=self.responses.__getitem__))

    def test_ambiguous_or_linked_verification_file_rejected(self):
        second = self.verification.with_name("google" + "1" * 16 + ".html")
        second.write_bytes(b"another")
        with self.assertRaises(Pause):
            health.verification_file()
        second.unlink()
        self.verification.rename(self.verification.with_name("original"))
        self.verification.symlink_to("original")
        with self.assertRaises(Pause):
            health.verification_file()

    def test_healthy_and_prioritizes_public_70(self):
        health.public_checks([70, 15])
        self.assertEqual({c.args[0] for c in self.get.call_args_list},
                         self.responses.keys() - {"/articles/15"})

    def test_v7_reads_public_view_and_never_probes_hidden_article(self):
        with patch.object(host, "query", return_value=[15]) as query:
            ids = host.public_ids({"migrations": [{"version": 7}]})
            self.assertIn("public.public_article", query.call_args.args[0])
        self.responses["/sitemap.xml"] = sitemap(ids)
        health.public_checks(ids)
        self.get.assert_any_call("/articles/15")
        self.assertNotIn(call("/articles/70"), self.get.call_args_list)

    def test_v8_uses_public_view_and_still_rejects_unknown_rules(self):
        with patch.object(host, "query", return_value=[15]) as query:
            self.assertEqual(host.public_ids({"migrations": [{"version": 8}]}), [15])
            self.assertIn("public.public_article", query.call_args.args[0])
            with self.assertRaises(Pause):
                host.public_ids({"migrations": [{"version": 9}]})
            query.assert_called_once()

    def test_empty_site(self):
        self.responses["/sitemap.xml"] = sitemap([])
        health.public_checks([])
        self.assertFalse(any(c.args[0].startswith("/articles/") for c in self.get.call_args_list))

    def test_reject_leaked_private_article_duplicate_missing_or_wrong_domain(self):
        wrong_host = sitemap([15, 70])[3].replace(health.SITE.encode(), b"https://wrong.invalid")
        invalid = [sitemap(ids) for ids in ([15, 70, 71], [15, 70, 70], [15], [15, 99])]
        invalid.append(success(wrong_host, "application/xml"))
        malformed = sitemap([15, 70])[3].replace(b"</url><url>", b"", 1).replace(
            b"</urlset>", b"<url/></urlset>")
        invalid.append(success(malformed, "application/xml"))
        for i, response in enumerate(invalid):
            with self.subTest(case=i):
                self.responses["/sitemap.xml"] = response
                with self.assertRaises(Pause):
                    health.public_checks([15, 70])

    def test_reject_unhealthy_pages_and_auth_bypass(self):
        valid_icon = self.responses["/favicon.png"][3]
        login = self.responses["/admin/login"][3]
        bad = [
            ("/", (503, "text/html", None, b"offline")),
            ("/archive", page("/", "文章归档")),
            ("/favicon.png", success(b"not a png", "image/png")),
            ("/favicon.png", success(valid_icon[:24], "image/png")),
            ("/favicon.png", success(valid_icon[:64] + bytes([valid_icon[64] ^ 1]) + valid_icon[65:], "image/png")),
            ("/robots.txt", success(b"Sitemap: https://wrong.invalid/sitemap.xml", "text/plain")),
            ("/articles/70", page("/articles/70", '<article data-article-id="71"></article>')),
            ("/articles/70", page("/articles/70", '<div data-article-id="70"></div>')),
            ("/articles/70", article(70, ' data-private="true"')),
            ("/admin/login", success(b'<input name="username"><input name="password">')),
            ("/admin/login", success(login.replace(b"post", b"get"))),
            ("/admin/login", success(login.replace(b"/admin/login", b"/admin/setup"))),
            ("/admin/login", success(self.responses["/admin/login"][3] + b'<input name="code">')),
            ("/admin", success(b"private dashboard")),
            ("/admin/reviews", (302, "text/html", "//wrong.invalid/admin/login", b"")),
            ("/" + self.verification.name, success(b"mismatch")),
        ]
        for path, response in bad:
            with self.subTest(path=path), patch.dict(self.responses, {path: response}):
                with self.assertRaises(Pause):
                    health.public_checks([15, 70])


class TransportTest(unittest.TestCase):
    def test_tls_certificate_error_propagates_and_connection_is_closed(self):
        with patch.object(health.http.client, "HTTPSConnection") as factory:
            conn = factory.return_value
            conn.getresponse.side_effect = ssl.SSLCertVerificationError()
            with self.assertRaises(ssl.SSLCertVerificationError):
                health.get("/")
            self.assertEqual(factory.call_args.args[0], health.DOMAIN)
            context = factory.call_args.kwargs["context"]
            self.assertEqual(context.verify_mode, ssl.CERT_REQUIRED)
            self.assertTrue(context.check_hostname)
            self.assertEqual(conn.request.call_args.args, ("GET", "/"))
            conn.close.assert_called_once()

    def test_loopback_only_and_body_limit(self):
        with patch.object(health.http.client, "HTTPConnection") as factory:
            conn = factory.return_value
            conn.getresponse.return_value.read.return_value = b"x" * (12 * 1024 * 1024 + 1)
            with self.assertRaises(Pause):
                health.get("/", local=True)
            self.assertEqual(factory.call_args.args[:2], ("127.0.0.1", 8080))
            self.assertEqual(conn.request.call_args.kwargs["headers"]["Host"], health.DOMAIN)
            conn.close.assert_called_once()

    def test_ready_retries_until_local_html(self):
        responses = [ConnectionRefusedError(), (503, "text/html", None, b""), success(b"<main>")]
        with patch.object(health, "get", side_effect=responses) as get, patch.object(health.time, "sleep"):
            health.ready()
            self.assertEqual(get.call_args_list, [call("/", local=True)] * 3)

    def test_ready_stops_at_deadline(self):
        with patch.object(health, "get", return_value=success(b"wrong page")), \
                patch.object(health, "time") as clock:
            clock.monotonic.side_effect = [0, 0, 1]
            with self.assertRaises(Pause):
                health.ready(timeout=1)
            clock.sleep.assert_called_once()
