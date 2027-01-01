"""默认只检查。仅启用后的 systemd 任务可发布，不提供跳过验证或自动迁移参数。"""
import argparse
from contextlib import ExitStack
import json
import math
import os
from pathlib import Path
import signal
import sys
import tempfile
import time

from .artifact import DIGEST, SHA, Pause, compatible, inspect_jar, require, sha256
from .github import GitHub, RetryLater
from .host import DeploymentBusy, Host, STATE, atomic_json, sync_dir

INSTALL = Path("/usr/local/lib/bocchi")
CREDENTIAL = "github-read"


def read_record(path):
    require(path.is_file() and not path.is_symlink(), "状态文件缺失或类型异常")
    record = json.loads(path.read_bytes())
    require(isinstance(record, dict), "状态记录格式不符")
    return record


def check_state(host, current):
    require(read_record(host.state / "current.json") == current, "发布期间版本记录已改变")


def check_latest(github, commit, run):
    require(github.successful_run(commit) == run and github.head() == commit,
            "有更新的 main 或构建已重跑，放弃旧任务")


def check_local(host, current, info):
    require(sha256(host.jar) == current["jar_sha256"], "当前 JAR 与记录不符")
    invocation = host.service(current["jar_sha256"])
    require(host.fingerprint(info) == current["fingerprint"], "配置或数据库结构已变化")
    return invocation


def record_current(host, commit, checksum):
    """仅供首次采纳或完成独立人工升级后登记。提交与 JAR 的对应关系须经人工确认。"""
    require(SHA.fullmatch(commit) and DIGEST.fullmatch(checksum) and sha256(host.jar) == checksum,
            "基线提交或摘要不符")
    info = inspect_jar(host.jar)
    host.probe(info, checksum)
    current = dict(commit=commit, jar_sha256=checksum, fingerprint=host.fingerprint(info))
    check_local(host, current, info)
    atomic_json(host.state / "current.json", current)
    print("已登记当前运行版本", commit)


def switch(host, current, info, updated, candidate, backup, snapshot, new_file):
    """停服前持久化现场。失败后只尝试停下本次候选，恢复由人工接管。"""
    pending = host.state / "pending.json"
    old, new = current["jar_sha256"], updated["jar_sha256"]
    journal = dict(previous=current, candidate=updated, backup=str(backup), snapshot=snapshot, phase="stopping")
    atomic_json(pending, journal)
    print("开始切换", updated["commit"], "备份目录", backup, flush=True)
    attempted = False
    try:
        host.stop()
        check_state(host, current)
        require(sha256(host.jar) == old, "停服前后原包发生变化")
        require(host.data_snapshot() == snapshot, "备份后数据已更新，取消切换")
        require(host.fingerprint(info) == current["fingerprint"], "停服后数据库或配置变化")
        host.require_stopped()
        host.replace(new_file, new)
        journal.update(phase="starting")
        atomic_json(pending, journal)
        host.require_stopped()
        require(sha256(host.jar) == new, "候选启动前运行文件已改变")
        attempted = True  # start 命令超时或失败时，候选进程也可能已经写入。
        host.start()
        host.probe(candidate, new, fresh=True)
        check_local(host, updated, candidate)
        check_state(host, current)
    except (Exception, KeyboardInterrupt) as failure:
        # 发布锁只协调部署器。即使摘要完全相同，外部事务和文件写入仍可在取样后提交。
        # 在缺少跨 PostgreSQL 和 data/ 的持续写入隔离时，任何失败分支都不得换回或启动旧包。
        print("切换未通过", type(failure).__name__, flush=True)
        if attempted:
            try:
                require(sha256(host.jar) == new, "运行文件已改变")
                host.stop()
                host.require_stopped()
            except (Exception, KeyboardInterrupt):
                raise Pause("无法确认候选已停止，保留 pending，须立即人工处理") from None
            # 人工恢复并归档 pending 后，仍拦截本次启动或验收失败的提交。
            atomic_json(host.state / "failed.json", dict(commit=updated["commit"], backup=str(backup)))
        raise Pause("无法独占数据库和数据目录，不自动回退，保留 pending，须立即人工处理") from None
    # 健康检查已成功，此后状态落盘错误时保留现场，不能把正常服务再次切回旧包。
    atomic_json(host.state / "current.json", updated)
    pending.unlink()
    sync_dir(host.state)
    print("部署成功", updated["commit"], "SHA-256", updated["jar_sha256"])


def poll(host, github, apply=False):
    current_file = host.state / "current.json"
    require(current_file.is_file(), "未登记当前版本，禁止自动初始化")
    current = read_record(current_file)
    require(SHA.fullmatch(current["commit"]) and DIGEST.fullmatch(current["jar_sha256"])
            and sha256(host.jar) == current["jar_sha256"], "版本记录或运行文件漂移")
    commit = github.head()
    if commit == current["commit"]:
        check_local(host, current, inspect_jar(host.jar))
        check_state(host, current)
        print("已是当前版本", commit)
        return
    failure = host.state / "failed.json"
    require(not failure.is_symlink() and (not failure.exists() or read_record(failure)["commit"] != commit),
            "故障提交或状态异常，请先人工复核")
    run = github.successful_run(commit)
    if run is None:
        print("等待 main 验证完成", commit)
        return
    github.review(current["commit"], commit)
    info = inspect_jar(host.jar)
    invocation = check_local(host, current, info)
    with tempfile.TemporaryDirectory(dir=host.state, prefix="candidate-") as scratch, ExitStack() as cleanup:
        directory = Path(scratch)
        meta = github.download(commit, *run, directory)
        jar = directory / "blog.jar"
        require((meta["commit"], meta["run_id"], meta["run_attempt"]) == (commit, *run)
                and sha256(jar) == meta["jar_sha256"], "下载后产物标识或摘要不符")
        updated = dict(commit=commit, jar_sha256=meta["jar_sha256"], run_id=run[0],
                       run_attempt=run[1], fingerprint=current["fingerprint"])
        candidate = inspect_jar(jar)
        compatible(info, candidate)
        host.probe(info, current["jar_sha256"])
        same_jar = updated["jar_sha256"] == current["jar_sha256"]
        if apply and not same_jar:
            backup = host.backup(current, directory)
            new_file = host.stage(jar, updated["jar_sha256"])
            cleanup.callback(new_file.unlink, missing_ok=True)
            snapshot = host.backup_snapshot(backup)
            require(isinstance(snapshot, dict) and snapshot, "备份缺少数据摘要")
            require(sha256(backup / host.jar.relative_to("/")) == current["jar_sha256"],
                    "归档前旧包校验失败")
        # 慢操作（含备份校验）结束后才复查 GitHub，避免在使用旧结果时误停服。
        require(invocation == check_local(host, current, info), "准备期间运行进程变化")
        if apply and not same_jar:
            require(host.data_snapshot() == snapshot, "备份后数据已更新，保留运行中的旧版")
        check_latest(github, commit, run)
        check_state(host, current)
        require(host.service(current["jar_sha256"]) == invocation, "复核 main 期间运行进程变化")
        if not apply:
            print("预检通过，未备份或切换", commit, updated["jar_sha256"])
            return
        require(host.enabled(), "已取消本次发布")
        if same_jar:
            atomic_json(current_file, updated)
            print("JAR 内容相同，仅更新提交记录", commit)
            return
        backup = host.retain_backup(backup)
        switch(host, current, info, updated, candidate, backup, snapshot, new_file)


def poll_with_backoff(host, github, apply):
    """在部署锁内跨进程退避。只保存 UTC 秒和本地退避时长，不持锁等待。"""
    path = host.state / "github-retry.json"
    previous = 0
    try:
        path.lstat()
    except FileNotFoundError:
        pass
    else:
        saved = read_record(path)
        until, previous = saved.get("until"), saved.get("delay")
        require(type(until) is int and until > 0 and type(previous) is int and 60 <= previous <= 3600,
                "GitHub 退避记录异常，暂停轮询")
        if time.time() < until:
            require(apply, "GitHub 退避中，未执行预检")
            print("GitHub 退避中，跳过本轮")
            return
    try:
        poll(host, github, apply)
    except RetryLater as exc:
        # 上限只限制本地指数退避，绝不缩短 GitHub 指定的等待时间。
        delay = min(previous * 2, 3600) if previous else 60
        until = max(exc.retry_at, math.ceil(time.time()) + delay)
        atomic_json(path, dict(until=until, delay=delay))
        raise
    if previous:
        path.unlink()
        sync_dir(host.state)


def execute(host, github, *, apply=False, baseline=None):
    with host.lock():
        pending = host.state / "pending.json"
        try:
            pending.lstat()
        except FileNotFoundError:
            pass
        else:
            raise Pause("上次发布未结束，需先人工核实")
        if baseline:
            require(not host.enabled() and not apply, "登记版本前须暂停自动部署")
            record_current(host, *baseline)
        else:
            require(not apply or host.enabled(), "自动部署未启用")
            poll_with_backoff(host, github, apply)


def main():
    parser = argparse.ArgumentParser(description="Bocchi 部署检查，默认不发布")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true", help="只检查候选版本")
    mode.add_argument("--apply", action="store_true", help="在 enabled 存在时正式发布")
    mode.add_argument("--record-current", nargs=2, metavar=("COMMIT", "JAR_SHA256"),
                      help="人工审核后登记已运行的版本")
    args = parser.parse_args()
    os.umask(0o077)
    require(os.geteuid() == 0 and Path(__file__).resolve().parent.parent == INSTALL,
            "只能运行已审查并安装至固定位置的副本")
    trusted = (INSTALL, INSTALL / "deploy", INSTALL / ".github", INSTALL / ".github/workflows")
    require(all(not p.is_symlink() and p.stat().st_uid == 0 and not p.stat().st_mode & 0o022
                for p in trusted), "安装目录必须由 root 管理")
    require(STATE.is_dir() and not STATE.is_symlink() and STATE.stat().st_uid == 0
            and STATE.stat().st_mode & 0o077 == 0, "状态目录须由 root 独占")
    directory = Path(os.environ.get("CREDENTIALS_DIRECTORY", "/etc/blog-deploy"))
    github = GitHub(directory / CREDENTIAL)
    execute(Host(), github, apply=args.apply, baseline=args.record_current)


def interrupted(signum, frame):
    raise KeyboardInterrupt()


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupted)
    try:
        main()
    except Pause as exc:
        print("部署暂停", exc, file=sys.stderr)
        sys.exit(2)
    except DeploymentBusy:
        print("已有部署持锁，跳过")
    except (Exception, KeyboardInterrupt) as exc:
        # 不输出 URL、响应、异常原文、配置值或堆栈。
        print("部署异常，检查 pending 和服务状态", type(exc).__name__, file=sys.stderr)
        sys.exit(1)
