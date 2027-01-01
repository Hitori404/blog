"""所有网络请求由内存响应替代。归档只包含测试用的 ZIP 条目。"""
import base64
from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile, ZipInfo

from deploy import artifact as a
from deploy import github as gh

SHA = "a" * 40
BASE = "b" * 40
REPO = {"id": a.REPO_ID, "full_name": a.REPO}


def response(status, data=None, **headers):
    reply = Mock(status=status)
    reply.getheader.side_effect = headers.get
    raw = data if isinstance(data, bytes) else json.dumps(data).encode()
    reply.read.side_effect = io.BytesIO(raw).read
    return reply


def make_jar(path, version=6, changed=False, feature=b"unchanged"):
    with ZipFile(path, "w") as out:
        out.writestr("META-INF/MANIFEST.MF", "Build-Jdk-Spec: 21\n"
                     "Main-Class: org.springframework.boot.loader.launch.JarLauncher\n"
                     "Start-Class: com.example.blog.BlogApplication\n")
        out.writestr(a.CLASSES + "com/example/blog/BlogApplication.class", feature)
        out.writestr(a.CLASSES + "application.yml", "mode: never\nclean-disabled: true\n")
        for i in range(1, version + 1):
            out.writestr(a.SQL + f"V{i}__example.sql", "-- edited" if changed and i == 1 else f"-- v{i}")


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.jar = self.folder / "source.jar"
        make_jar(self.jar)
        self.output = self.folder / "release"
        self.archive = self.folder / "input.zip"
        a.package(self.jar, self.output, SHA, 42, 2)

    def wrap(self, **extra):
        with ZipFile(self.archive, "w") as archive:
            for file in self.output.iterdir():
                archive.write(file, file.name)
            for name, value in extra.items():
                archive.writestr(name, value)
        return "sha256:" + a.sha256(self.archive)

    def read(self, **options):
        expected = options["digest"] if "digest" in options else self.wrap()
        return a.unpack(self.archive, self.folder / "verified.jar", expected,
                        options.get("sha", SHA), 42, options.get("attempt", 2))

    def test_exact_archive_and_jar(self):
        meta = self.read()
        self.assertEqual(a.sha256(self.jar), meta["jar_sha256"])
        self.assertEqual(self.jar.read_bytes(), (self.folder / "verified.jar").read_bytes())

    def test_outer_digest_not_from_archive(self):
        self.wrap()
        with self.assertRaises(a.Pause):
            self.read(digest="sha256:" + "0" * 64)

    def test_replaced_jar_in_repacked_archive(self):
        make_jar(self.output / "blog.jar", feature=b"other build")
        with self.assertRaises(a.Pause):
            self.read()

    def test_untrusted_paths_are_never_extracted(self):
        digest = self.wrap(**{"../bad": "extra"})
        with self.assertRaises(a.Pause):
            a.unpack(self.archive, self.folder / "verified.jar", digest, SHA, 42, 2)
        self.assertFalse((self.folder / "bad").exists())

    def test_inner_jar_paths_and_links(self):
        for name in ("../bad", "unsafe/../entry", r"unsafe\\entry", "symbolic"):
            with self.subTest(name=name):
                make_jar(self.jar)
                with ZipFile(self.jar, "a") as jar:
                    entry = ZipInfo(name)
                    if name == "symbolic":
                        entry.external_attr = 0o120777 << 16
                    jar.writestr(entry, "unsafe")
                with self.assertRaises(a.Pause):
                    a.inspect_jar(self.jar)

    def test_archive_without_posix_type_and_link_rejection(self):
        for kind in (0o120777, 0o644):
            with ZipFile(self.archive, "w") as archive:
                for file in self.output.iterdir():
                    member = ZipInfo(file.name)
                    member.external_attr = kind << 16
                    archive.writestr(member, file.read_bytes())
            checksum = "sha256:" + a.sha256(self.archive)
            if kind == 0o644:
                self.assertEqual(self.read(digest=checksum)["commit"], SHA)
            else:
                with self.assertRaises(a.Pause):
                    self.read(digest=checksum)

    def test_ambiguous_manifest_is_never_staged(self):
        path = self.output / "release.json"
        original = path.read_bytes()
        for invalid in (original.replace(b'"format": 1', b'"format": true'),
                        b'{"run_id": 23, ' + original[1:]):
            with self.subTest(invalid=invalid[:32]):
                path.write_bytes(invalid)
                with self.assertRaises(a.Pause):
                    self.read()
                self.assertFalse((self.folder / "verified.jar").exists())

    def test_attempt_replay(self):
        with self.assertRaises(a.Pause):
            self.read(attempt=3)

    def test_wrong_commit(self):
        with self.assertRaises(a.Pause):
            self.read(sha=BASE)

    def test_migration_manifest_must_match_jar(self):
        path = self.output / "release.json"
        meta = json.loads(path.read_bytes())
        meta["migrations"].pop()
        path.write_text(json.dumps(meta))
        with self.assertRaises(a.Pause):
            self.read()

    def test_history_is_not_only_max_version(self):
        info = a.inspect_jar(self.jar)
        history = [[i, str(i), "SQL", m["script"], m["checksum"], True]
                   for i, m in enumerate(info["migrations"], 1)]
        a.check_history(info, history)
        for bad in [history[1:], history[::-1], [history[0][:-1] + [False]] + history[1:]]:
            with self.assertRaises(a.Pause):
                a.check_history(info, bad)

    def test_v6_v7_changed_removed_and_same_schema(self):
        original = a.inspect_jar(self.jar)
        make_jar(self.jar, feature=b"feature")
        a.compatible(original, a.inspect_jar(self.jar))
        for version, changed in ((7, False), (5, False), (6, True)):
            make_jar(self.jar, version, changed)
            with self.assertRaises(a.Pause):
                a.compatible(original, a.inspect_jar(self.jar))

    def test_flyway_crc(self):
        sql = Path("src/main/resources/db/migration/V6__submission_category.sql")
        self.assertEqual(a.migration(sql.name, sql.read_bytes())["checksum"], 1122572829)

    def test_repository_v6_v7_v8_manifests(self):
        directory = Path("src/main/resources/db/migration")
        versions = [next(directory.glob(f"V{v}__*.sql")) for v in range(1, 9)]
        checksums = [-2013314123, -862847747, -1740577680, -57825389, -217000817, 1122572829, 1496316755, 2097440538]
        history = [[i, str(i), "SQL", path.name, checksums[i - 1], True]
                   for i, path in enumerate(versions, 1)]
        info = {}
        for v in (6, 7, 8):
            make_jar(self.jar, version=0)
            with ZipFile(self.jar, "a") as jar:
                for file in versions[:v]:
                    jar.write(file, a.SQL + file.name)
            if v == 8:
                with self.assertRaises(a.Pause):
                    a.inspect_jar(self.jar)
                with ZipFile(self.jar, "a") as jar:
                    jar.write(directory / "beforeEachMigrate.sql", a.PUBLICATION_CALLBACK)
            info[v] = a.inspect_jar(self.jar)
            a.check_history(info[v], history[:v])
        with self.assertRaises(a.Pause):
            a.compatible(info[6], info[7])
        with self.assertRaises(a.Pause):
            a.check_history(info[7], history[:6])
        with self.assertRaises(a.Pause):
            a.compatible(info[7], info[8])
        make_jar(self.jar, version=0)
        with ZipFile(self.jar, "a") as jar:
            for file in versions:
                jar.write(file, a.SQL + file.name)
            jar.writestr(a.PUBLICATION_CALLBACK, "-- changed")
        changed = a.inspect_jar(self.jar)
        self.assertEqual(changed["migrations"], info[8]["migrations"])
        with self.assertRaises(a.Pause):
            a.compatible(info[8], changed)
        with ZipFile(self.jar, "a") as jar:
            jar.writestr(a.SQL + "afterMigrate.sql", "-- unapproved")
        with self.assertRaises(a.Pause):
            a.inspect_jar(self.jar)

    def test_disagreeing_artifact_sources_stop_before_download(self):
        api = gh.GitHub(None)
        meta = {"id": 7, "name": f"blog-{SHA}-2", "expired": False, "digest": self.wrap()}
        parent = dict(id=42, repository_id=a.REPO_ID, head_repository_id=a.REPO_ID,
                      head_sha=SHA, head_branch="main")
        detail = dict(meta, size_in_bytes=self.archive.stat().st_size, workflow_run=parent)
        for changed in ({"expired": True}, {"digest": "sha256:" + "0" * 64},
                        {"name": f"blog-{SHA}-1"}, {"workflow_run": dict(parent, head_sha=BASE)},
                        {"workflow_run": dict(parent, head_repository_id=1)},
                        {"workflow_run": dict(parent, id=41)}):
            listed = {**meta, **changed}
            api.api = lambda path: detail if path == "/actions/artifacts/7" else {
                "total_count": 1, "artifacts": [listed]}
            with self.subTest(field=next(iter(changed))), self.assertRaises(a.Pause):
                api.download(SHA, 42, 2, self.folder)

    def test_download_scope_and_no_authorization_forwarding(self):
        api = gh.GitHub(None)
        info = dict(name=f"blog-{SHA}-2", expired=False, id=7, size_in_bytes=20, digest=self.wrap(),
                    workflow_run=dict(id=42, repository_id=a.REPO_ID, head_repository_id=a.REPO_ID,
                                      head_sha=SHA, head_branch="main"))
        api.api = lambda path: info if path == "/actions/artifacts/7" else {
            "total_count": 1, "artifacts": [{"id": 7, "name": info["name"], "workflow_run": None}]}
        api.headers = lambda: {"X-Only-For-API": "local-fixture"}

        def server(host, path, headers, limit, output):
            if host == gh.API_HOST:
                self.assertIn("X-Only-For-API", headers)
                return "https://example.blob.core.windows.net/files/blob"
            self.assertEqual(headers, {})
            output.write_bytes(self.archive.read_bytes())

        with patch("deploy.github.request", side_effect=server):
            self.assertEqual(api.download(SHA, 42, 2, self.folder)["commit"], SHA)
            info["expired"] = True
            with self.assertRaises(a.Pause):
                api.download(SHA, 42, 2, self.folder)

    def test_complete_api_sequence_and_separate_storage_request(self):
        api = gh.GitHub(None)
        marker = "only-in-api-header"
        api.headers = lambda: {"Authorization": "Bearer " + marker}
        head = dict(ref="refs/heads/main", object=dict(type="commit", sha=SHA))
        runs = dict(workflow_runs=[dict(repository=REPO, head_repository=REPO, path=a.WORKFLOW,
                    head_branch="main", head_sha=SHA, event="push", conclusion="success",
                    status="completed", id=42, run_attempt=2)])
        diff = dict(status="ahead", merge_base_commit={"sha": BASE}, files=[])
        workflow = dict(type="file", encoding="base64",
                        content=base64.b64encode(Path(a.WORKFLOW).read_bytes()).decode())
        detail = dict(id=7, name=f"blog-{SHA}-2", expired=False, digest=self.wrap(),
                      size_in_bytes=self.archive.stat().st_size, workflow_run=dict(
                          id=42, repository_id=a.REPO_ID, head_repository_id=a.REPO_ID, head_branch="main", head_sha=SHA))
        listing = dict(total_count=1, artifacts=[detail])
        storage = "example.blob.core.windows.net"
        with patch("deploy.github.http.client.HTTPSConnection") as https:
            conn = https.return_value
            conn.getresponse.side_effect = [
                *(response(200, x) for x in (head, runs, diff, workflow, listing, detail)),
                response(302, Location=f"https://{storage}/archive?sig=fixture"),
                response(200, self.archive.read_bytes()), response(200, runs), response(200, head)]
            self.assertEqual(api.head(), SHA)
            self.assertEqual(api.successful_run(SHA), (42, 2))
            api.review(BASE, SHA)
            self.assertEqual(api.download(SHA, 42, 2, self.folder)["commit"], SHA)
            self.assertEqual(api.successful_run(SHA), (42, 2))
            self.assertEqual(api.head(), SHA)
            self.assertEqual([c.args[0] for c in https.call_args_list],
                             [gh.API_HOST] * 7 + [storage] + [gh.API_HOST] * 2)
            for index, call in enumerate(conn.request.call_args_list):
                method, path = call.args
                self.assertEqual(method, "GET")
                self.assertNotIn(marker, path)
                if index == 7:
                    self.assertEqual(set(call.kwargs["headers"]), {"User-Agent"})
                else:
                    self.assertTrue(path.startswith(gh.ROOT + "/"))
                    self.assertEqual(call.kwargs["headers"].get("Authorization"), "Bearer " + marker)
        for item in self.folder.rglob("*"):
            if item.is_file():
                self.assertNotIn(marker.encode(), item.read_bytes())
                self.assertNotIn(b"sig=fixture", item.read_bytes())


class SourceTests(unittest.TestCase):
    def test_missing_or_invalid_credential_never_uses_anonymous_access(self):
        api = gh.GitHub(Path("not-a-real-file"))
        with (patch("deploy.github.http.client.HTTPSConnection") as https,
              patch("deploy.github.os.open", side_effect=FileNotFoundError()) as opened,
              self.assertRaises(a.Pause)):
            api.head()
        self.assertTrue(opened.call_args.args[1] & os.O_NOFOLLOW)
        https.assert_not_called()
        for uid, mode, raw, valid in [(0, 0o400, b"fixture\n", True), (0, 0o600, b"fixture", True),
                                      (0, 0o640, b"fixture", False), (1, 0o600, b"fixture", False),
                                      (0, 0o600, b"a\r\nb", False), (0, 0o600, b"", False)]:
            attr = Mock(st_uid=uid, st_mode=stat.S_IFREG | mode, st_size=len(raw))
            with (self.subTest(uid=uid, mode=mode, valid=valid),
                  patch("deploy.github.os.open", return_value=123),
                  patch("deploy.github.os.fdopen") as stream,
                  patch("deploy.github.os.fstat", return_value=attr)):
                stream.return_value.__enter__.return_value.read.return_value = raw
                if valid:
                    self.assertEqual(api.headers()["Authorization"], "Bearer fixture")
                else:
                    with self.assertRaises(a.Pause):
                        api.headers()

    def test_auth_only_for_approved_api_routes(self):
        headers = {"Authorization": "Bearer fixture"}
        path = gh.ROOT + "/git/ref/heads/main"
        with patch("deploy.github.http.client.HTTPSConnection") as https:
            for host, url, fields in [("example.blob.core.windows.net", "/download", headers),
                                      ("api.github.com.example", path, headers),
                                      (gh.API_HOST, "/repos/other/blog/git/ref/heads/main", headers),
                                      (gh.API_HOST, gh.ROOT + "/contents/../other", headers),
                                      (gh.API_HOST, path, {})]:
                with self.subTest(host=host, path=url), self.assertRaises(a.Pause):
                    gh.request(host, url, fields, 1024)
            https.assert_not_called()

    def test_no_redirect_chains_or_authenticated_response_saved_or_logged(self):
        marker = "only-in-api-header"
        headers = {"Authorization": "Bearer " + marker}
        signed = "https://test.blob.core.windows.net/download?sig=example"
        with (tempfile.TemporaryDirectory() as tmp, patch("deploy.github.http.client.HTTPSConnection") as https,
              io.StringIO() as log, redirect_stdout(log), redirect_stderr(log)):
            jar = Path(tmp) / "archive.zip"
            zip_path = gh.ROOT + "/actions/artifacts/123/zip"
            cases = [(gh.API_HOST, gh.ROOT + "/git/ref/heads/main", headers, None, response(302, Location=signed)),
                     (gh.API_HOST, zip_path, headers, jar, response(200, marker.encode())),
                     (gh.API_HOST, zip_path, headers, jar, response(302, Location=signed + "&x=" + marker)),
                     (gh.API_HOST, zip_path, headers, jar, response(403, marker.encode())),
                     ("test.blob.core.windows.net", "/download?sig=example", {}, jar, response(302, Location=signed)),
                     ("test.blob.core.windows.net", "/download?sig=example", {}, jar, OSError(signed))]
            for i, (host, path, fields, dest, reply) in enumerate(cases, 1):
                https.return_value.getresponse.side_effect = [reply]
                with self.assertRaises(a.Pause) as error:
                    gh.request(host, path, fields, 1024, dest)
                self.assertEqual(https.call_count, i)
                self.assertFalse(jar.exists())
                self.assertNotIn(marker, str(error.exception) + log.getvalue())
                self.assertNotIn("sig=example", str(error.exception) + log.getvalue())

    def test_rate_limit_waits_for_later_deadline_or_fallback(self):
        with patch("time.time", return_value=1000.25):
            for status, fields, expected in [
                (429, {"Retry-After": "4000", "X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "1200"}, 5001),
                (403, {"Retry-After": "Thu, 01 Jan 1970 00:30:00 GMT"}, 1800),
                (200, {"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "1440"}, 1440),
                (429, {"Retry-After": "invalid", "X-RateLimit-Reset": "invalid"}, 0),
                (503, {"Retry-After": "150"}, 1151),
            ]:
                with self.subTest(status=status), self.assertRaises(gh.RetryLater) as error:
                    gh.check_limit(response(status, **fields))
                self.assertEqual(error.exception.retry_at, expected)

    def test_head_must_be_a_commit_on_main(self):
        api = gh.GitHub(None)
        branch = {"ref": "refs/heads/main", "object": {"type": "commit", "sha": SHA}}
        api.api = lambda _: branch
        self.assertEqual(api.head(), SHA)
        for field, value in (("ref", "refs/tags/main"), ("object", {"type": "tag", "sha": SHA}),
                             ("object", {"type": "commit", "sha": SHA[:8]})):
            conflict = {**branch, field: value}
            api.api = lambda _: conflict
            with self.subTest(field=field), self.assertRaises(a.Pause):
                api.head()

    def test_run_scope(self):
        api = gh.GitHub(None)
        valid = dict(repository=REPO, head_repository=REPO, path=a.WORKFLOW, head_branch="main",
                     head_sha=SHA, event="push", conclusion="success", status="completed",
                     id=123, run_attempt=1)
        run = valid.copy()
        api.api = lambda _: {"workflow_runs": [run]}
        self.assertEqual(api.successful_run(SHA), (123, 1))
        for key, value in (("head_branch", "dev"), ("path", "unreviewed"), ("event", "pull_request"),
                           ("head_sha", BASE), ("conclusion", "failure"),
                           ("repository", {**REPO, "id": 1}), ("head_repository", {**REPO, "id": 1}),
                           ("run_attempt", 0), ("id", True)):
            run = {**valid, key: value}
            with self.subTest(field=key), self.assertRaises(a.Pause):
                api.successful_run(SHA)
        run = {**valid, "status": "in_progress"}
        self.assertIsNone(api.successful_run(SHA))

    def test_compare_and_workflow_pin(self):
        api = gh.GitHub(None)
        diff = {"status": "ahead", "merge_base_commit": {"sha": BASE}, "files": [{"filename": "README.md"}]}
        file = {"type": "file", "encoding": "base64", "content": base64.b64encode(Path(a.WORKFLOW).read_bytes())}
        api.api = lambda path: diff if path.startswith("/compare/") else file
        api.review(BASE, SHA)
        for name in ("src/main/resources/db/migration/V7__article_privacy.sql",
                     "src/main/java/com/example/blog/config/SecurityConfig.java", "pom.xml"):
            diff["files"] = [{"filename": "another", "previous_filename": name}]
            with self.assertRaises(a.Pause):
                api.review(BASE, SHA)
        diff["files"] = []
        file["content"] = base64.b64encode(b"modified")
        with self.assertRaises(a.Pause):
            api.review(BASE, SHA)

    def test_redirect_restrictions(self):
        for value in ("http://a.blob.core.windows.net/x", "https://bad.example/x",
                      "https://a.blob.core.windows.net.invalid/x", "https://a.githubuserContent.com:999/x",
                      "https://user@a.githubusercontent.com/x", "https://a.githubusercontent.com/x#fragment",
                      "https://a.githubusercontent.com//api.github.com", "https://api.github.com/x",
                      "https://a.githubusercontent.com:invalid/x", "https://a.githubusercontent.com/\r\nx"):
            with self.assertRaises(a.Pause):
                gh.storage_url(value)
