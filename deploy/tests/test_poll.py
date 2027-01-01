"""事务测试。在临时目录实际验证锁、备份、预写、替换和日志状态，隔离所有外部接口。"""
import configparser
import io
import json
import os
import subprocess
import stat
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, patch

from deploy import github, host, poll
from deploy.artifact import Pause, digest, sha256

BASE = "a" * 40
HEAD = "b" * 40
OLD = b"old package"
NEW = b"new package"
INFO = {"migrations": [{"version": 6}], "policy": {}}


class DeploymentTests(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(redirect_stdout(io.StringIO()))
        self.enterContext(patch("deploy.host.command", side_effect=AssertionError("unexpected subprocess")))
        self.enterContext(patch("deploy.health.get", side_effect=AssertionError("unexpected network")))
        self.enterContext(patch("deploy.host.public_ids", return_value=[70]))
        self.enterContext(patch("deploy.health.ready"))
        self.pages = self.enterContext(patch("deploy.health.public_checks"))
        self.schema = self.enterContext(patch("deploy.host.schema", return_value="same schema"))
        self.inspect = self.enterContext(patch("deploy.poll.inspect_jar", return_value=INFO))
        self.database = self.enterContext(patch("deploy.host.database_digest", return_value="test-db-digest"))

        def fake_dump(path):
            path.write_bytes(b"fake dump")
            return "test-db-digest"

        self.dump = self.enterContext(patch("deploy.host.dump_database", side_effect=fake_dump))
        self.enterContext(patch("deploy.host.shutil.disk_usage", return_value=Mock(free=2**31)))

        app, state = root / "app", root / "state"
        (app / "data").mkdir(parents=True)
        state.mkdir(mode=0o700)
        (app / "data/admin.bcrypt").touch()
        (app / "data/sample").write_bytes(b"test data")
        (app / ".release.lock").touch()
        (root / ".blog-release.lock").touch()
        config = (root / "blog.env", root / "blog.service", root / "blog.service.d")
        for f in config[:2]:
            f.touch()
        config[2].mkdir()
        (config[2] / "override.conf").touch()
        self.host = host.Host(app, state, config)
        self.host.jar.write_bytes(OLD)
        self.host.jar.chmod(0o600)
        self.host.enabled = Mock(return_value=True)
        self.host.service = Mock(return_value="invocation")
        self.host.start = Mock()
        self.host.stop = Mock()
        self.host.require_stopped = Mock()
        self.host.replace = Mock(wraps=self.host.replace)
        self.calls = Mock()
        for method in ("stop", "start", "replace"):
            self.calls.attach_mock(getattr(self.host, method), method)
        self.github = Mock()
        self.github.head.return_value = HEAD
        self.github.successful_run.return_value = (11, 1)
        self.github.download.side_effect = self.download
        self.current = state / "current.json"
        self.pending = state / "pending.json"
        self.base = dict(commit=BASE, jar_sha256=digest(OLD), fingerprint=self.host.fingerprint(INFO))
        host.atomic_json(self.current, self.base)

    @staticmethod
    def download(commit, run, attempt, directory):
        (directory / "blog.jar").write_bytes(NEW)
        return dict(commit=commit, run_id=run, run_attempt=attempt, jar_sha256=digest(NEW))

    def apply(self):
        poll.execute(self.host, self.github, apply=True)

    def unchanged(self):
        self.assertEqual(self.host.jar.read_bytes(), OLD)
        self.assertEqual(self.calls.mock_calls, [])
        self.assertFalse(list(self.host.app.glob(".blog-*")))
        self.assertFalse(list(self.host.state.glob("candidate-*")))

    def manual_only(self, installed, calls):
        self.assertEqual(self.host.jar.read_bytes(), installed)
        self.assertEqual([c[0] for c in self.calls.mock_calls], calls)
        self.assertEqual(poll.read_record(self.current), self.base)
        journal = poll.read_record(self.pending)
        self.assertEqual(journal["previous"], self.base)
        self.assertEqual(journal["candidate"]["commit"], HEAD)
        self.assertEqual(journal["snapshot"]["database"], "test-db-digest")
        backup = Path(journal["backup"])
        self.assertEqual((backup / self.host.jar.relative_to("/")).read_bytes(), OLD)
        self.assertFalse(list(self.host.app.glob(".blog-*")))
        self.github.reset_mock()
        with self.assertRaisesRegex(Pause, "上次发布未结束"):
            self.apply()
        with self.assertRaisesRegex(Pause, "上次发布未结束"):
            poll.execute(self.host, self.github)
        self.host.enabled.return_value = False
        with self.assertRaisesRegex(Pause, "上次发布未结束"):
            poll.execute(self.host, self.github, baseline=(BASE, digest(OLD)))
        self.assertEqual(self.github.mock_calls, [])
        self.assertEqual(poll.read_record(self.pending), journal)
        self.assertEqual([c[0] for c in self.calls.mock_calls], calls)

    def test_disabled_cannot_apply(self):
        self.host.enabled.return_value = False
        with self.assertRaises(Pause):
            self.apply()
        self.github.head.assert_not_called()
        self.unchanged()

    def test_busy_lock_cannot_start(self):
        with self.host.lock(), self.assertRaises(host.DeploymentBusy):
            self.apply()
        self.github.head.assert_not_called()
        self.unchanged()

    def test_service_keeps_default_identity_and_no_new_privileges(self):
        # 两条 ConditionPathExists 允许重复。显式 User=root 与 NoNewPrivileges
        # 在部署机上会使 runuser 无法切换到 postgres 执行只读检查。
        unit = configparser.ConfigParser(strict=False)
        unit.read(Path(__file__).resolve().parents[1] / "systemd/blog-deploy.service")
        service = unit["Service"]
        self.assertNotIn("User", service)
        self.assertTrue(service.getboolean("NoNewPrivileges"))

    def test_timer_polls_hourly_without_jitter(self):
        unit = configparser.ConfigParser()
        unit.optionxform = str
        unit.read(Path(__file__).resolve().parents[1] / "systemd/blog-deploy.timer")
        timer = unit["Timer"]
        self.assertEqual({k: v for k, v in timer.items() if k.startswith("On")},
                         {"OnBootSec": "1h", "OnUnitInactiveSec": "1h"})
        self.assertEqual(timer["AccuracySec"], "1s")
        self.assertIn(timer.get("RandomizedDelaySec", "0"), ("0", "0s"))

    def test_missing_baseline_cannot_publish(self):
        self.current.unlink()
        with self.assertRaises(Pause):
            self.apply()
        self.github.head.assert_not_called()
        self.unchanged()

    def test_baseline_is_manual_and_pinned(self):
        self.current.unlink()
        with self.assertRaises(Pause):
            poll.execute(self.host, self.github, baseline=(BASE, digest(OLD)))
        self.host.enabled.return_value = False
        with self.assertRaises(Pause):
            poll.execute(self.host, self.github, baseline=(BASE, digest(NEW)))
        self.assertFalse(self.current.exists())
        poll.execute(self.host, self.github, baseline=(BASE, digest(OLD)))
        self.assertEqual(poll.read_record(self.current), self.base)
        self.unchanged()

    def test_pending_blocks_both_apply_and_baseline(self):
        self.pending.touch()
        with self.assertRaises(Pause):
            self.apply()
        self.host.enabled.return_value = False
        with self.assertRaises(Pause):
            poll.execute(self.host, self.github, baseline=(BASE, digest(OLD)))
        self.unchanged()

    def test_cannot_rule_out_pending_on_io_error(self):
        with patch.object(Path, "lstat", side_effect=BlockingIOError()), self.assertRaises(BlockingIOError) as error:
            self.apply()
        self.assertNotIsInstance(error.exception, host.DeploymentBusy)
        self.github.head.assert_not_called()
        self.unchanged()

    def test_same_commit_is_noop(self):
        self.github.head.return_value = BASE
        self.apply()
        self.github.successful_run.assert_not_called()
        self.dump.assert_not_called()
        self.unchanged()

    def test_same_commit_still_checks_local_compatibility(self):
        self.github.head.return_value = BASE
        self.schema.return_value = "schema drift"
        with self.assertRaises(Pause):
            self.apply()
        self.github.successful_run.assert_not_called()
        self.unchanged()

    def test_identical_release_bytes_only_advance_commit(self):
        def same_jar(commit, run, attempt, directory):
            (directory / "blog.jar").write_bytes(OLD)
            return dict(commit=commit, run_id=run, run_attempt=attempt, jar_sha256=digest(OLD))

        self.github.download.side_effect = same_jar
        self.apply()
        self.assertEqual(poll.read_record(self.current)["commit"], HEAD)
        self.assertEqual(poll.read_record(self.current)["jar_sha256"], digest(OLD))
        self.dump.assert_not_called()
        self.unchanged()

    def test_wrong_run_attempt_pauses_before_backup(self):
        def stale(commit, run, attempt, directory):
            return self.download(commit, run, attempt + 1, directory)

        self.github.download.side_effect = stale
        with self.assertRaises(Pause):
            self.apply()
        self.dump.assert_not_called()
        self.unchanged()

    def test_check_mode_cannot_approve_stale_build(self):
        self.github.head.side_effect = [HEAD, "c" * 40]
        with self.assertRaises(Pause):
            poll.execute(self.host, self.github)
        self.dump.assert_not_called()
        self.unchanged()

    def test_github_denial_pauses_before_stop_without_retry(self):
        def response(status, body=None):
            reply = Mock(status=status)
            reply.getheader.return_value = None
            reply.read.return_value = json.dumps(body).encode()
            return reply

        repo = dict(id=github.REPO_ID, full_name=github.REPO)
        head = response(200, dict(ref="refs/heads/main", object=dict(type="commit", sha=HEAD)))
        run = response(200, dict(workflow_runs=[dict(
            repository=repo, head_repository=repo, path=github.WORKFLOW, head_branch="main",
            event="push", head_sha=HEAD, status="completed", conclusion="success", id=11, run_attempt=1)]))
        phases = (("initial head", [], 0), ("initial run", [head], 0),
                  ("final run", [head, run], 1), ("final head", [head, run, run], 1))
        for phase, prior, dumps in phases:
            for status in (401, 403, 429):
                with (self.subTest(phase=phase, status=status),
                      patch("deploy.github.http.client.HTTPSConnection") as https):
                    (self.host.state / "github-retry.json").unlink(missing_ok=True)
                    self.dump.reset_mock()
                    api = github.GitHub(None)
                    api.headers = Mock(return_value={"Authorization": "Bearer synthetic-test"})
                    api.review = Mock()
                    api.download = Mock(side_effect=self.download)
                    conn = https.return_value
                    conn.getresponse.side_effect = prior + [response(status)]
                    with self.assertRaises(Pause):
                        poll.execute(self.host, api, apply=True)
                    self.assertEqual(conn.request.call_count, len(prior) + 1)
                    self.assertEqual(self.dump.call_count, dumps)
                    self.assertEqual(poll.read_record(self.current), self.base)
                    self.assertFalse(self.pending.exists())
                    self.assertFalse((self.host.state / "failed.json").exists())
                    self.assertFalse((self.host.state / "backups").exists())
                    self.unchanged()

    def test_github_cooldown_survives_polls_until_later_reset(self):
        now = 1_800_000_000
        retry = self.host.state / "github-retry.json"
        headers = {"retry-after": "30", "x-ratelimit-remaining": "0", "x-ratelimit-reset": str(now + 7201)}
        limited = Mock(status=429)
        limited.getheader.side_effect = lambda name, default=None: headers.get(name.lower(), default)
        success = Mock(status=200)
        success.getheader.return_value = None
        current = dict(ref="refs/heads/main", object=dict(type="commit", sha=BASE))
        success.read.return_value = json.dumps(current).encode()
        with (patch("time.time", return_value=now) as clock,
              patch.object(github.GitHub, "headers", return_value={"Authorization": "Bearer synthetic-test"}),
              patch("deploy.github.http.client.HTTPSConnection") as https):
            conn = https.return_value
            conn.getresponse.side_effect = [limited, success]
            with self.assertRaises(Pause):
                poll.execute(self.host, github.GitHub(None), apply=True)
            self.assertTrue(retry.is_file())
            for elapsed in (3600, 7200):
                clock.return_value = now + elapsed
                poll.execute(self.host, github.GitHub(None), apply=True)
                conn.request.assert_called_once()
                self.host.service.assert_not_called()
            clock.return_value = now + 10800
            poll.execute(self.host, github.GitHub(None), apply=True)
            self.assertEqual(conn.request.call_count, 2)
            self.assertFalse(retry.exists())
            self.unchanged()

    def test_retry_fallback_is_shared_with_check_and_cannot_shorten_server_wait(self):
        state = self.host.state / "github-retry.json"
        now = 1_800_000_000
        self.github.head.side_effect = [github.RetryLater("限流", t) for t in (0, 0, now + 8000)]
        with patch("time.time", return_value=now) as clock:
            for i, (elapsed, until) in enumerate(((0, 60), (60, 180), (180, 8000)), 1):
                clock.return_value = now + elapsed
                with self.assertRaises(Pause):
                    self.apply()
                self.assertEqual(poll.read_record(state), {"until": now + until, "delay": 60 * 2 ** (i - 1)})
                clock.return_value = now + until - 1
                with self.assertRaisesRegex(Pause, "未执行预检"):
                    poll.execute(self.host, self.github)
                self.apply()
                self.assertEqual(self.github.head.call_count, i)
        self.dump.assert_not_called()
        self.unchanged()

    def test_invalid_cooldown_never_bypasses_backoff(self):
        host.atomic_json(self.host.state / "github-retry.json", {"until": True, "delay": 60})
        with self.assertRaises(Pause):
            self.apply()
        self.github.head.assert_not_called()
        self.unchanged()

    def test_newer_state_before_switch_never_overwritten(self):
        def latest():
            if self.github.head.call_count == 2:
                host.atomic_json(self.current, dict(self.base, commit="c" * 40))
            return HEAD

        self.github.head.side_effect = latest
        with self.assertRaises(Pause):
            self.apply()
        self.assertEqual(poll.read_record(self.current)["commit"], "c" * 40)
        self.unchanged()

    def test_data_changed_during_backup_review_does_not_stop_old_service(self):
        data = self.host.app / "data/sample"
        verify = self.host.backup_snapshot

        def change(backup):
            snapshot = verify(backup)
            data.write_bytes(b"new during review")
            return snapshot

        self.host.backup_snapshot = change
        with self.assertRaises(Pause):
            self.apply()
        self.assertFalse(self.pending.exists())
        self.assertEqual(data.read_bytes(), b"new during review")
        self.unchanged()

    def test_main_changed_during_final_snapshot_prevents_stop(self):
        read = self.host.data_snapshot

        def advance():
            snapshot = read()
            if self.host.service.called and list(self.host.app.glob(".blog-*")):
                self.github.head.return_value = "c" * 40
            return snapshot

        self.host.data_snapshot = advance
        with self.assertRaisesRegex(Pause, "有更新的 main"):
            self.apply()
        self.assertFalse(self.pending.exists())
        self.unchanged()

    def test_changed_content_after_stop_does_not_resume_old_jar(self):
        self.host.stop.side_effect = lambda: setattr(self.database, "return_value", "late write")
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(OLD, ["stop"])

    def test_snapshot_unavailable_after_stop_is_terminal(self):
        self.host.stop.side_effect = lambda: setattr(self.database, "side_effect", [OSError(), "test-db-digest"])
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(OLD, ["stop"])

    def test_journal_failure_after_replace_never_starts_either_version(self):
        def write(path, record):
            if path == self.pending and record["phase"] == "starting":
                raise OSError("disk full")
            host.atomic_json(path, record)

        with patch("deploy.poll.atomic_json", side_effect=write), self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace"])

    def test_old_jar_reappears_before_start(self):
        def external_replacement():
            if self.host.jar.read_bytes() == NEW:
                self.host.jar.write_bytes(OLD)

        self.host.require_stopped.side_effect = external_replacement
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(OLD, ["stop", "replace"])

    def test_schema_drift_after_stop_blocks_both_versions(self):
        self.host.stop.side_effect = lambda: setattr(self.schema, "return_value", "incompatible")
        with self.assertRaises(Pause):
            self.apply()
        self.host.replace.assert_not_called()
        self.host.start.assert_not_called()
        self.assertTrue(self.pending.exists())

    def test_failed_candidate_with_new_db_writes_cannot_rollback(self):
        def partial_start():
            self.database.return_value = "write before timeout"
            raise TimeoutError()

        self.host.start.side_effect = partial_start
        with self.assertRaises(Pause):
            self.apply()
        self.host.start.assert_called_once()
        self.assertEqual(self.host.stop.call_count, 2)
        self.assertEqual(self.host.jar.read_bytes(), NEW)
        self.assertEqual(poll.read_record(self.pending)["snapshot"]["database"], "test-db-digest")
        self.assertEqual(poll.read_record(self.current), self.base)

    def test_new_application_files_are_not_rolled_back(self):
        data = self.host.app / "data/sample"

        def fail(_):
            if self.host.jar.read_bytes() == NEW:
                data.write_bytes(b"changed")
                raise Pause("unhealthy")

        self.pages.side_effect = fail
        with self.assertRaises(Pause):
            self.apply()
        self.host.start.assert_called_once()
        self.assertTrue(self.pending.exists())
        self.assertEqual(data.read_bytes(), b"changed")

    def test_new_writes_do_not_interrupt_healthy_candidate(self):
        self.host.start.side_effect = lambda: setattr(self.database, "return_value", "new article")
        self.apply()
        self.host.stop.assert_called_once()
        self.assertEqual(self.host.jar.read_bytes(), NEW)
        self.assertFalse(self.pending.exists())

    def test_failure_to_persist_success_preserves_healthy_candidate(self):
        def write(path, data):
            if path == self.current:
                raise OSError("disk full")
            host.atomic_json(path, data)

        with patch("deploy.poll.atomic_json", side_effect=write), self.assertRaises(OSError):
            self.apply()
        self.assertTrue(self.pending.exists())
        self.assertEqual(self.host.jar.read_bytes(), NEW)
        self.assertEqual(poll.read_record(self.current), self.base)
        self.host.stop.assert_called_once()

    def test_pending_or_failed_build_does_not_download(self):
        self.github.successful_run.side_effect = [None, Pause("failed")]
        self.apply()
        with self.assertRaises(Pause):
            self.apply()
        self.github.download.assert_not_called()
        self.unchanged()

    def test_check_only_removes_scratch_and_keeps_state(self):
        before = self.current.read_bytes()
        poll.execute(self.host, self.github)
        self.github.download.assert_called_once()
        self.dump.assert_not_called()
        self.assertEqual(self.current.read_bytes(), before)
        self.assertEqual(set(self.host.state.iterdir()) - {self.host.state / ".deploy.lock"}, {self.current})
        self.unchanged()

    def test_v7_database_never_downgrades_to_v6_candidate(self):
        self.inspect.side_effect = [{**INFO, "migrations": [{"version": 6}, {"version": 7}]}, INFO]
        with self.assertRaises(Pause):
            self.apply()
        self.dump.assert_not_called()
        self.unchanged()

    def test_migration_pauses_before_backup(self):
        self.inspect.side_effect = [INFO, {**INFO, "migrations": [{"version": 6}, {"version": 7}]}]
        with self.assertRaises(Pause):
            self.apply()
        self.dump.assert_not_called()
        self.unchanged()

    def test_config_drift_pauses_before_download(self):
        self.host.config[1].write_bytes(b"changed")
        with self.assertRaises(Pause):
            self.apply()
        self.github.download.assert_not_called()
        self.unchanged()

    def test_failed_backup_never_stops_service(self):
        self.dump.side_effect = OSError("write failed")
        with self.assertRaises(OSError):
            self.apply()
        self.assertFalse((self.host.state / "backups").exists())
        self.assertFalse(self.pending.exists())
        self.unchanged()

    def test_unsafe_backup_input_is_rejected(self):
        (self.host.app / "data/link").symlink_to(self.current)
        with self.assertRaises(Pause):
            self.apply()
        self.unchanged()

    def test_revision_changed_during_backup_verification(self):
        verify = self.host.backup_snapshot

        def move_head(backup):
            self.github.head.return_value = "c" * 40
            return verify(backup)

        self.host.backup_snapshot = move_head
        with self.assertRaises(Pause):
            self.apply()
        self.assertFalse((self.host.state / "backups").exists())
        self.unchanged()

    def test_backup_corrupted_before_switch(self):
        verify = self.host.backup_snapshot

        def damage(backup):
            (backup / "blog.dump").write_bytes(b"corrupt")
            return verify(backup)

        self.host.backup_snapshot = damage
        with self.assertRaises(Pause):
            self.apply()
        self.assertFalse(self.pending.exists())
        self.unchanged()

    def test_head_moved_while_preparing(self):
        self.github.head.side_effect = [HEAD, "c" * 40]
        with self.assertRaises(Pause):
            self.apply()
        self.assertFalse(self.pending.exists())
        self.unchanged()

    def test_rebuilt_while_preparing(self):
        self.github.successful_run.side_effect = [(11, 1), (11, 2)]
        with self.assertRaises(Pause):
            self.apply()
        self.unchanged()

    def test_space_limit_prevents_backups(self):
        with patch("deploy.host.shutil.disk_usage", return_value=Mock(free=2**29)), self.assertRaises(Pause):
            self.apply()
        self.dump.assert_not_called()
        self.unchanged()

    def test_disabled_while_preparing(self):
        self.host.enabled.side_effect = [True, False]
        with self.assertRaises(Pause):
            self.apply()
        self.unchanged()

    def test_publish_preserves_metadata_and_verified_backup(self):
        before = self.host.jar.stat()
        self.apply()
        after = self.host.jar.stat()
        self.assertEqual([c[0] for c in self.calls.mock_calls], ["stop", "replace", "start"])
        self.assertNotEqual(before.st_ino, after.st_ino)
        self.assertEqual((before.st_mode, before.st_uid, before.st_gid),
                         (after.st_mode, after.st_uid, after.st_gid))
        self.assertEqual(self.host.jar.read_bytes(), NEW)
        self.assertEqual(poll.read_record(self.current)["commit"], HEAD)
        self.assertEqual(poll.read_record(self.current)["jar_sha256"], digest(NEW))
        self.assertFalse(self.pending.exists())
        self.assertFalse(list(self.host.app.glob(".blog-*")))
        backup, = (self.host.state / "backups").iterdir()
        self.assertEqual(stat.S_IMODE(backup.stat().st_mode), 0o700)
        self.assertEqual((backup / self.host.jar.relative_to("/")).read_bytes(), OLD)
        for item in (self.host.app / "data/sample", *self.host.config):
            self.assertTrue((backup / item.relative_to("/")).exists())
        self.assertEqual((backup / "blog.dump").read_bytes(), b"fake dump")
        for name, checksum in poll.read_record(backup / "sha256.json").items():
            self.assertEqual(sha256(backup / name), checksum)
        self.apply()
        self.host.stop.assert_called_once()
        self.dump.assert_called_once()

    def test_identical_snapshots_do_not_authorize_rollback(self):
        self.pages.side_effect = [None, Pause("unhealthy")]
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace", "start", "stop"])
        self.assertEqual(self.pages.call_count, 2)

    def test_failed_candidate_is_blocked_even_after_manual_recovery(self):
        self.pages.side_effect = [None, Pause("unhealthy")]
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace", "start", "stop"])
        # 仅在测试目录模拟人工恢复并归档中断记录，继续拒收同一故障提交。
        self.host.jar.write_bytes(OLD)
        self.pending.rename(self.host.state / "reviewed.json")
        self.host.enabled.return_value = True
        with self.assertRaisesRegex(Pause, "故障提交"):
            self.apply()
        self.github.download.assert_not_called()
        self.host.start.assert_called_once()

    def test_late_writers_after_matching_snapshot_cannot_race_a_rollback(self):
        data = self.host.app / "data/sample"
        snapshot = self.host.data_snapshot

        def after_candidate_stop():
            if self.host.stop.call_count == 2:
                # 让后续查询也只看到写入前的一致视图，模拟最后一次取样后才提交。
                last_read = snapshot()
                self.assertEqual(last_read, poll.read_record(self.pending)["snapshot"])
                self.host.data_snapshot = Mock(return_value=last_read)
                self.database.return_value = "late commit"
                data.write_bytes(b"late file")

        self.host.stop.side_effect = after_candidate_stop
        self.pages.side_effect = [None, Pause("unhealthy"), None]
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace", "start", "stop"])
        self.assertEqual(self.database.return_value, "late commit")
        self.assertEqual(data.read_bytes(), b"late file")

    def test_start_timeout_stops_candidate_without_restoring_old_package(self):
        self.host.start.side_effect = TimeoutError()
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace", "start", "stop"])

    def test_failed_stop_cannot_interrupt_healthy_old_instance_twice(self):
        self.host.stop.side_effect = OSError("simulated stop failure")
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(OLD, ["stop"])

    def test_stop_timeout_even_if_already_inactive_never_restarts_old_jar(self):
        def timed_out():
            self.host.service.side_effect = Pause("inactive")
            raise TimeoutError()

        self.host.stop.side_effect = timed_out
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(OLD, ["stop"])

    def test_failed_stop_cannot_start_under_unknown_service_state(self):
        def stopped():
            self.host.service.side_effect = OSError("cannot inspect unit")
            self.host.require_stopped.side_effect = Pause("unknown state")
            raise TimeoutError()

        self.host.stop.side_effect = stopped
        with self.assertRaises(Pause):
            self.apply()
        self.host.start.assert_not_called()
        self.host.stop.assert_called_once()
        self.assertTrue(self.pending.exists())

    def test_unrelated_jar_never_overwritten_on_failure(self):
        def replace_externally():
            self.host.jar.write_bytes(b"third-party update")

        self.host.stop.side_effect = replace_externally
        with self.assertRaises(Pause):
            self.apply()
        self.host.stop.assert_called_once()
        self.assertTrue(self.pending.exists())
        self.assertEqual(self.host.jar.read_bytes(), b"third-party update")
        self.host.replace.assert_not_called()
        self.host.start.assert_not_called()

    def test_wrong_staged_hash_removes_temporary_file(self):
        with self.assertRaises(Pause):
            self.host.stage(self.host.jar, digest(NEW))
        self.unchanged()

    def test_service_with_third_party_jar_is_not_stopped_as_our_candidate(self):
        def replace_externally(_):
            if self.host.jar.read_bytes() == NEW:
                self.host.jar.write_bytes(b"external change")
                raise Pause("unhealthy")

        self.pages.side_effect = replace_externally
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(b"external change", ["stop", "replace", "start"])

    def test_incompatible_schema_prevents_rollback(self):
        def change_schema(_):
            if self.host.jar.read_bytes() == NEW:
                self.schema.return_value = "unexpected schema"
                raise Pause("unhealthy")

        self.pages.side_effect = change_schema
        with self.assertRaises(Pause):
            self.apply()
        self.assertTrue(self.pending.exists())
        self.assertEqual(self.host.jar.read_bytes(), NEW)
        self.host.start.assert_called_once()
        self.assertEqual(poll.read_record(self.current), self.base)
        with self.assertRaises(Pause):
            self.apply()
        self.dump.assert_called_once()

    def test_candidate_stop_failure_leaves_pending_and_never_restarts(self):
        self.pages.side_effect = [None, Pause("unhealthy")]
        self.host.stop.side_effect = [None, TimeoutError()]
        with self.assertRaises(Pause):
            self.apply()
        self.manual_only(NEW, ["stop", "replace", "start", "stop"])


class DatabaseToolsTests(unittest.TestCase):
    def test_archive_is_verified_in_private_cluster_only(self):
        with tempfile.TemporaryDirectory() as tmp, patch("deploy.host.command") as command, \
                patch("deploy.host.isolated_postgres") as isolate, \
                patch("deploy.host.database_digest", return_value="fixture"):
            toc = b"".join(f"1; 1 2 TABLE DATA public {table} owner\n".encode() for table in host.TABLES)
            command.side_effect = [None, toc]
            run = Mock()
            isolate.return_value.__enter__.return_value = (run, ("-h", tmp, "-d", "postgres"))
            self.assertEqual(host.dump_database(Path(tmp) / "blog.dump"), "fixture")
            dump, listing = [c.args for c in command.call_args_list]
            self.assertIn("-Fc", dump)
            self.assertIn("--list", listing)
            self.assertNotIn("-d", listing)
            self.assertEqual(run.call_args.args[0:5], ("pg_restore", "-h", tmp, "-d", "postgres"))
            self.assertIn("--single-transaction", run.call_args.args)
            self.assertIn("--exit-on-error", run.call_args.args)

    def test_unknown_cluster_rejected_before_restore(self):
        def unexpected(*args, **kwargs):
            if host.PG + "psql" in args:
                return b"unexpected|127.0.0.1"
            return b""

        with patch("deploy.host.command", side_effect=unexpected) as command, self.assertRaises(Pause):
            with host.isolated_postgres():
                self.fail("accepted an unknown database cluster")
        self.assertFalse(any(host.PG + "pg_restore" in c.args for c in command.call_args_list))

    def test_health_retries_only_after_a_concurrent_visibility_change(self):
        instance = host.Host()
        with patch.object(instance, "service", return_value="instance"), patch("deploy.health.ready"), \
                patch("deploy.host.public_ids", side_effect=[[15], [15, 70], [15], [15]]), \
                patch("deploy.health.public_checks", side_effect=[Pause("race"), None, Pause("bad")]) as pages:
            instance.probe(INFO, "fake")
            self.assertEqual(pages.call_count, 2)
            with self.assertRaises(Pause):
                instance.probe(INFO, "fake")
            self.assertEqual(pages.call_count, 3)

    def test_failed_service_is_reset_only_after_main_pid_zero(self):
        with patch("deploy.host.properties") as props, patch("deploy.host.command") as command:
            props.return_value = {"ActiveState": "failed", "MainPID": "0"}
            host.Host().stop()
            command.assert_called_with("systemctl", "reset-failed", "blog.service")
            props.return_value = {"ActiveState": "failed", "MainPID": "1"}
            with self.assertRaises(Pause):
                host.Host().stop()

    @unittest.skipUnless(os.environ.get("BOCCHI_TEST_PG16") == "1", "需要显式启用本机 PostgreSQL 16 隔离测试")
    def test_real_pg16_roundtrip_and_changed_rows(self):
        # 两个一次性实例。仅用最小合成表验证恢复、等行数更新、序列推进和损坏归档。
        with tempfile.TemporaryDirectory() as tmp, host.isolated_postgres() as (run, conn), \
                patch("deploy.host.pg", side_effect=AssertionError("production interface forbidden")):
            def execute(sql):
                return run("psql", *conn, "-XqAt", "-v", "ON_ERROR_STOP=1", data=sql)

            for name in sorted(host.TABLES):
                execute(f"CREATE TABLE {name}(n int, label text); INSERT INTO {name} VALUES (1, 'sample');".encode())
            for name in sorted(host.SEQUENCES):
                execute(f"CREATE SEQUENCE {name};".encode())
            reference = host.database_digest(execute)
            path = Path(tmp) / "roundtrip.dump"
            with path.open("xb") as out:
                run("pg_dump", *conn, "-Fc", output=out)
            self.assertEqual(host.restore_digest(path), reference)
            execute(b"UPDATE article SET label='edited';")
            changed = host.database_digest(execute)
            self.assertNotEqual(reference, changed)
            execute(b"SELECT nextval('article_id_seq');")
            self.assertNotEqual(host.database_digest(execute), changed)
            path.write_bytes(path.read_bytes()[:100])
            with self.assertRaises(subprocess.CalledProcessError):
                host.restore_digest(path)
            self.assertEqual(execute(b"SELECT label FROM article;").strip(), b"edited")

    def test_incomplete_database_archive_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp, patch("deploy.host.command") as command:
            command.side_effect = [None, b"1; 1 2 TABLE DATA public article owner\n"]
            with self.assertRaises(Pause):
                host.dump_database(Path(tmp) / "blog.dump")

    def test_schema_guard_ignores_only_random_restrict_lines(self):
        info = {"migrations": [dict(version=1, script="V1__blog.sql", checksum=42)]}
        history = [[1, "1", "SQL", "V1__blog.sql", 42, True]]
        sql = b"CREATE TABLE public.article (id int);"
        with patch("deploy.host.query", return_value=history), patch("deploy.host.pg") as pg:
            pg.side_effect = [b"\\restrict a\n" + sql + b"\n\\unrestrict a", sql, sql + b"\n-- different"]
            initial = host.schema(info)
            self.assertEqual(initial, host.schema(info))
            self.assertNotEqual(initial, host.schema(info))

    def test_v7_check_uses_public_view(self):
        with patch("deploy.host.query", return_value=[70]) as query:
            checked = host.public_ids({"migrations": [{"version": 7}]})
        self.assertEqual(checked, [70])
        self.assertIn("public.public_article", query.call_args.args[0])
