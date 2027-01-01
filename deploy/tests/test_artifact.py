"""所有网络请求由内存响应替代。归档只包含测试用的 ZIP 条目。"""
import base64
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo

from deploy import artifact as a
from deploy import github as gh

SHA = "a" * 40
BASE = "b" * 40
REPO = {"id": a.REPO_ID, "full_name": a.REPO}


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

    def test_repository_v6_v7_manifests(self):
        directory = Path("src/main/resources/db/migration")
        versions = [next(directory.glob(f"V{v}__*.sql")) for v in range(1, 8)]
        checksums = [-2013314123, -862847747, -1740577680, -57825389, -217000817, 1122572829, 1496316755]
        history = [[i, str(i), "SQL", path.name, checksums[i - 1], True]
                   for i, path in enumerate(versions, 1)]
        info = {}
        for v in (6, 7):
            make_jar(self.jar, version=0)
            with ZipFile(self.jar, "a") as jar:
                for file in versions[:v]:
                    jar.write(file, a.SQL + file.name)
            info[v] = a.inspect_jar(self.jar)
            a.check_history(info[v], history[:v])
        with self.assertRaises(a.Pause):
            a.compatible(info[6], info[7])
        with self.assertRaises(a.Pause):
            a.check_history(info[7], history[:6])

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


class SourceTests(unittest.TestCase):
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
                      "https://a.blob.core.windows.net.invalid/x", "https://a.githubuserContent.com:999/x"):
            with self.assertRaises(a.Pause):
                gh.storage_url(value)
