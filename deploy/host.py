"""本机适配层。只管理 blog.service 和单个 JAR。PostgreSQL 工具均走本机 peer。"""
from contextlib import contextmanager, ExitStack
from datetime import datetime, timezone
import fcntl
import json
import os
from pathlib import Path
import pwd
import re
import shutil
import stat
import subprocess
import tempfile

from . import health
from .artifact import Pause, check_history, digest, require, sha256

APP = Path("/home/ubuntu/blog")
STATE = Path("/var/lib/blog-deploy")
CONFIG = (Path("/etc/blog-db/blog.env"), Path("/etc/systemd/system/blog.service"),
          Path("/etc/systemd/system/blog.service.d"))
PG = "/usr/lib/postgresql/16/bin/"
ENV = {"PATH": "/usr/sbin:/usr/bin:/sbin:/bin", "LANG": "C.UTF-8",
       "PGOPTIONS": "-c default_transaction_read_only=on -c lock_timeout=5000 -c statement_timeout=90000"}
TABLES = {"article", "published_article", "article_revision", "article_category",
          "blog_author", "submission", "flyway_schema_history"}


def command(*args, data=None, output=subprocess.PIPE, timeout=30, env=ENV, stdin=None):
    # 不继承发布进程环境，禁止把子进程原始消息发送到 journal。
    return subprocess.run(args, cwd="/", env=env, stdin=stdin, input=data, check=True, timeout=timeout,
                          stdout=output, stderr=subprocess.DEVNULL).stdout


def pg(tool, *args, data=None, output=subprocess.PIPE):
    return command("/usr/sbin/runuser", "-u", "postgres", "--", PG + tool,
                   "-w", "-h", "/run/postgresql", "-p", "5432", "-d", "blog", *args,
                   data=data, output=output, timeout=120)


def query(sql):
    raw = pg("psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
             data=("BEGIN READ ONLY;\n" + sql + ";\nCOMMIT;\n").encode())
    return json.loads(raw)


def schema(info):
    history = query("""SELECT json_agg(json_build_array(installed_rank, version, type, script,
                        checksum, success) ORDER BY installed_rank) FROM public.flyway_schema_history""")
    check_history(info, history)
    # PostgreSQL 的 dump 每次生成不同的 psql restrict key。保留 DDL、所有者和权限。
    dump = pg("pg_dump", "--schema-only")
    stable = b"\n".join(line for line in dump.splitlines()
                        if not line.startswith((b"\\restrict ", b"\\unrestrict ")))
    require(b"CREATE TABLE public.article " in stable, "无法确认生产库结构")
    return digest(stable)


def public_ids(info):
    version = info["migrations"][-1]["version"]
    require(version in (6, 7, 8), "未知公开文章规则")
    table = "public.public_article" if version in (7, 8) else "public.published_article"
    ids = query(f"SELECT coalesce(json_agg(article_id), '[]') FROM {table}")
    require(isinstance(ids, list) and all(type(i) is int and i > 0 for i in ids)
            and len(ids) <= 49998, "公开文章集合异常或需支持站点地图分片")
    return ids


# 表内采用定长行摘要排序，不依赖数据库区域设置或物理行顺序。
SEQUENCES = {"article_id_seq", "article_category_id_seq", "submission_id_seq"}


def _snapshot_sql():
    tables = [
        f"""SELECT '{table}', count(*),
            encode(sha256(coalesce(string_agg(h, ''::bytea ORDER BY h), ''::bytea)), 'hex')
            FROM (SELECT sha256(convert_to(to_jsonb(t)::text, 'UTF8')) AS h FROM public.{table} t) rows"""
        for table in sorted(TABLES)
    ]
    sequences = [f"SELECT '{seq}', last_value, is_called::text FROM public.{seq}"
                 for seq in sorted(SEQUENCES)]
    return """BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
        SET LOCAL search_path = pg_catalog;
        SET LOCAL TIME ZONE 'UTC';
        SET LOCAL DateStyle = 'ISO, YMD';
        SELECT json_build_array(
          (SELECT json_agg(relname ORDER BY relname) FROM pg_class
             WHERE relnamespace = 'public'::regnamespace AND relkind IN ('r','S','f','m','p')),
          (SELECT json_agg(json_build_array(name, n, h) ORDER BY name)
           FROM (""" + " UNION ALL ".join(tables + sequences) + """) vals(name,n,h)));
        COMMIT;
    """


def database_digest(reader=None):
    data = _snapshot_sql().encode()
    raw = (reader(data) if reader else pg("psql", "-XqAt", "-v", "ON_ERROR_STOP=1", data=data))
    names, records = json.loads(raw)
    expected = TABLES | SEQUENCES
    require(set(names) == expected and len(names) == len(records) == len(expected)
            and {r[0] for r in records} == expected, "数据库对象与支持的表和序列不符")
    for name, n, value in records:
        require(type(n) is int and n >= 0 and
                (value in ("true", "false") if name in SEQUENCES else re.fullmatch("[a-f0-9]{64}", value)),
                "数据摘要异常")
    return digest(json.dumps(sorted(records)).encode())


@contextmanager
def isolated_postgres():
    """只用于验证恢复，空集群、独立目录和 Unix socket。无 TCP，无口令，不借用在线 postgres 身份。"""
    root = os.geteuid() == 0
    user = pwd.getpwnam("nobody") if root else pwd.getpwuid(os.geteuid())
    require(user.pw_uid != 0 and user.pw_name != "postgres", "隔离恢复身份异常")
    prefix = ("/usr/bin/setpriv", f"--reuid={user.pw_uid}", f"--regid={user.pw_gid}",
              "--clear-groups", "--no-new-privs", "--") if root else ()
    # systemd 的 PrivateTmp 隔离此目录；离线测试使用工作区内的 TMPDIR。
    with tempfile.TemporaryDirectory(prefix="blog-verify-", dir="/tmp" if root else None) as tmp:
        work = Path(tmp).resolve()
        require(re.fullmatch(r"/[A-Za-z0-9_./-]+", str(work)) and len(bytes(work)) < 85,
                "隔离恢复目录不适用")
        if root:
            os.chown(work, user.pw_uid, user.pw_gid)
        env = {"PATH": ENV["PATH"], "LANG": "C.UTF-8", "HOME": str(work), "TMPDIR": str(work)}
        cluster = work / "pg"
        connect = ("-w", "-h", str(work), "-p", "25432", "-U", user.pw_name, "-d", "postgres")

        def run(program, *args, **kwargs):
            return command(*prefix, PG + program, *args, env=env, timeout=120, **kwargs)

        run("initdb", "-D", cluster, "-U", user.pw_name, "-E", "UTF8", "--locale=C.UTF-8",
            "--auth-local=peer", "--auth-host=reject", "--no-sync")
        options = f"-p 25432 -k {work} -c listen_addresses='' -c shared_buffers=16MB -c max_connections=10"
        try:
            run("pg_ctl", "-D", cluster, "-w", "-l", work / "pg.log", "-o", options, "start")
            check = run("psql", *connect, "-XqAt", "-v", "ON_ERROR_STOP=1",
                        "-c", "SELECT current_setting('data_directory'), current_setting('listen_addresses')")
            require(check.strip() == bytes(cluster) + b"|", "拒绝向未知数据库恢复")
            yield run, connect
        finally:
            if (cluster / "postmaster.pid").exists():
                run("pg_ctl", "-D", cluster, "-w", "-m", "fast", "stop")


def restore_digest(path):
    # 只允许将归档经标准输入送入刚刚校验过的临时集群。函数不接受目标库参数。
    with isolated_postgres() as (run, connect), path.open("rb") as archive:
        run("pg_restore", *connect, "--exit-on-error", "--single-transaction",
            "--no-owner", "--no-privileges", stdin=archive)
        return database_digest(lambda sql: run("psql", *connect, "-XqAt", "-v", "ON_ERROR_STOP=1", data=sql))


def dump_database(path):
    with path.open("xb") as stream:
        pg("pg_dump", "-Fc", output=stream)
        stream.flush()
        os.fsync(stream.fileno())
    toc = command(PG + "pg_restore", "--list", path).decode()
    found = re.findall(r" TABLE DATA public (\w+) ", toc)
    require(set(found) == TABLES and len(found) == len(TABLES), "数据库备份表清单不符")
    return restore_digest(path)


def data_files(path):
    files = {str(p.relative_to(path)): sha256(p) for p in regular_files(path)}
    require("admin.bcrypt" in files, "缺少已初始化的管理员配置")
    return digest(json.dumps(files, sort_keys=True).encode())


def sync_dir(path):
    fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def atomic_json(path, record):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as stream:
        temp = Path(stream.name)
        try:
            stream.write((json.dumps(record, sort_keys=True) + "\n").encode())
            stream.flush()
            os.fsync(stream.fileno())
            os.replace(temp, path)
            sync_dir(path.parent)
        finally:
            temp.unlink(missing_ok=True)


class DeploymentBusy(BlockingIOError):
    """仅发布锁冲突时可让定时任务正常跳过，其他 I/O 错误必须报告。"""


@contextmanager
def locked(paths):
    """与手动部署共用已有的两把锁，缺锁或占用时停止。"""
    with ExitStack() as stack:
        for path in paths:
            stream = stack.enter_context(os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW), "rb"))
            require(stat.S_ISREG(os.fstat(stream.fileno()).st_mode), "发布锁类型异常")
            try:
                fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                raise DeploymentBusy() from None
        yield


def regular_files(root):
    mode = root.lstat().st_mode
    if stat.S_ISDIR(mode):
        for entry in sorted(root.iterdir()):
            yield from regular_files(entry)
    else:
        require(stat.S_ISREG(mode) and root.stat().st_nlink == 1, "备份源包含链接或特殊文件")
        yield root


def copy_verified(source, dest):
    dest.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with source.open("rb") as src, dest.open("xb") as out:
        shutil.copyfileobj(src, out)
        out.flush()
        os.fsync(out.fileno())
    require(sha256(source) == sha256(dest), "备份文件校验不符")


def properties():
    keys = ("ActiveState,SubState,MainPID,NRestarts,WorkingDirectory,User,Group,NeedDaemonReload,"
            "FragmentPath,DropInPaths,EnvironmentFiles,InvocationID")
    lines = command("systemctl", "show", "blog.service", "-p", keys).decode().splitlines()
    return dict(line.split("=", 1) for line in lines)


def check_process(pid, app):
    proc = Path("/proc") / str(pid)
    args = (proc / "cmdline").read_bytes().rstrip(b"\0").split(b"\0")
    require(args == [b"/usr/bin/java", b"-jar", bytes(app / "blog.jar"), b"--server.address=127.0.0.1"],
            "实际启动参数有变化")
    env = dict(entry.split(b"=", 1) for entry in (proc / "environ").read_bytes().split(b"\0") if b"=" in entry)
    require(env.get(b"SPRING_FLYWAY_ENABLED") == b"false"
            and env.get(b"BLOG_DB_URL") == b"jdbc:postgresql://127.0.0.1:5432/blog"
            and env.get(b"BLOG_PUBLIC_URL", health.SITE.encode()).rstrip(b"/") == health.SITE.encode()
            and not any(key.startswith(b"SPRING_") and key != b"SPRING_FLYWAY_ENABLED" for key in env),
            "运行配置、数据库或自动迁移开关不符")
    require(any(fd.samefile(app / "blog.jar") for fd in (proc / "fd").glob("*") if fd.is_file()),
            "正在运行的 JAR 与磁盘不一致")
    marker = f"pid={pid},"
    listeners = [s.split() for s in command("ss", "-H", "-lntp").decode().splitlines()
                 if marker in s or s.split()[3].endswith(":8080")]
    require(len(listeners) == 1 and marker in " ".join(listeners[0])
            and listeners[0][3] in ("127.0.0.1:8080", "[::ffff:127.0.0.1]:8080"), "监听地址异常")


class Host:
    def __init__(self, app=APP, state=STATE, config=CONFIG):
        self.app, self.state, self.config = app, state, config
        self.jar = app / "blog.jar"

    def enabled(self):
        flag = Path("/etc/blog-deploy/enabled")
        if not flag.exists():
            return False
        mode = flag.lstat()
        require(stat.S_ISREG(mode.st_mode) and mode.st_uid == 0 and not mode.st_mode & 0o022,
                "启用标志须由 root 管理")
        return True

    def lock(self):
        owner_lock = self.state / ".deploy.lock"
        owner_lock.touch(mode=0o600, exist_ok=True)
        return locked((owner_lock, self.app.parent / ".blog-release.lock", self.app / ".release.lock"))

    def data_snapshot(self):
        return {"database": database_digest(), "files": data_files(self.app / "data")}

    def backup_snapshot(self, backup):
        sums = json.loads((backup / "sha256.json").read_bytes())
        files = {str(p.relative_to(backup)): sha256(p) for p in regular_files(backup)
                 if p != backup / "sha256.json"}
        require(sums == files and {"current.json", "blog.dump", "snapshot.json"} <= files.keys(),
                "备份文件不符")
        return json.loads((backup / "snapshot.json").read_bytes())

    def fingerprint(self, info):
        require(not any(self.app.glob("application*")) and not (self.app / "config").exists()
                and not (self.app / "config").is_symlink(), "发现未纳管的外部配置")
        files = [p for root in self.config for p in regular_files(root)]
        files.extend(regular_files(self.app / "data/admin.bcrypt"))
        settings = {str(p): [sha256(p), p.stat().st_mode, p.stat().st_uid, p.stat().st_gid] for p in files}
        return {"schema": schema(info), "settings": digest(json.dumps(settings, sort_keys=True).encode())}

    def service(self, expected, *, fresh=False):
        attrs = self.jar.lstat()
        user = pwd.getpwnam("ubuntu")
        require(stat.S_ISREG(attrs.st_mode) and attrs.st_nlink == 1 and attrs.st_uid == user.pw_uid
                and attrs.st_gid == user.pw_gid and stat.S_IMODE(attrs.st_mode) == 0o600
                and sha256(self.jar) == expected, "运行文件、属主或权限漂移")
        p = properties()
        require(p["ActiveState"] == "active" and p["SubState"] == "running" and p["NRestarts"] == "0"
                and p["User"] == p["Group"] == "ubuntu" and p["WorkingDirectory"] == str(self.app)
                and p["NeedDaemonReload"] == "no" and p["FragmentPath"] == str(self.config[1])
                and p["EnvironmentFiles"] == str(self.config[0]) + " (ignore_errors=no)"
                and set(p["DropInPaths"].split()) == {str(x) for x in self.config[2].glob("*.conf")},
                "blog.service 状态或配置异常")
        check_process(int(p["MainPID"]), self.app)
        if fresh:
            log = command("journalctl", "-q", "-o", "cat", "--no-pager", "-n", "250",
                          "_SYSTEMD_INVOCATION_ID=" + p["InvocationID"])
            require(b"Started BlogApplication" in log and not any(marker in log for marker in
                    (b" ERROR ", b" FATAL ", b"APPLICATION FAILED TO START", b"PSQLException:")),
                    "启动日志异常")
        return p["InvocationID"]

    def probe(self, info, expected, *, fresh=False):
        health.ready()
        invocation = self.service(expected, fresh=fresh)
        initial = public_ids(info)
        try:
            health.public_checks(initial)
        except Pause:
            latest = public_ids(info)
            if set(latest) == set(initial):
                raise
            health.public_checks(latest)
        require(self.service(expected, fresh=fresh) == invocation, "检查期间服务发生重启")

    def backup(self, current, scratch):
        require(min(shutil.disk_usage(self.state).free, shutil.disk_usage(self.app).free) > 1024**3,
                "备份空间不足")
        prefix = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ-") + current["commit"][:12] + "-"
        path = Path(tempfile.mkdtemp(dir=scratch, prefix=prefix))
        for root in (self.jar, self.app / "data", *self.config):
            for item in regular_files(root):
                copy_verified(item, path / item.relative_to("/"))
        require(sha256(path / self.jar.relative_to("/")) == current["jar_sha256"], "备份的旧包已变化")
        restored = {"database": dump_database(path / "blog.dump"),
                    "files": data_files(path / (self.app / "data").relative_to("/"))}
        require(self.data_snapshot() == restored, "恢复演练与现有数据不符，保持旧版")
        atomic_json(path / "snapshot.json", restored)
        atomic_json(path / "current.json", current)
        hashes = {str(p.relative_to(path)): sha256(p) for p in regular_files(path)}
        atomic_json(path / "sha256.json", hashes)
        sync_dir(path)
        return path

    def retain_backup(self, path):
        # 在最后一次版本核对之后才归档，避免预写失败或队列变化时反复占用磁盘。
        base = self.state / "backups"
        base.mkdir(mode=0o700, exist_ok=True)
        target = path.rename(base / path.name)
        sync_dir(base)
        return target

    def require_stopped(self):
        p = properties()
        require(p["ActiveState"] == "inactive" and p["MainPID"] == "0"
                and p["NeedDaemonReload"] == "no", "无法确认服务已完全停止")

    def stop(self):
        command("systemctl", "stop", "blog.service", timeout=105)
        p = properties()
        require(p["MainPID"] == "0" and p["ActiveState"] in {"inactive", "failed"}, "停服失败")
        if p["ActiveState"] == "failed":
            command("systemctl", "reset-failed", "blog.service")

    def start(self):
        command("systemctl", "start", "blog.service", timeout=40)

    def stage(self, source, expected):
        attrs = self.jar.lstat()
        # 在目标目录内预写，明确保留原有 UID、GID、权限。只有校验通过才能停服。
        with tempfile.NamedTemporaryFile(dir=self.app, prefix=".blog-", delete=False) as out:
            temp = Path(out.name)
            try:
                with source.open("rb") as src:
                    shutil.copyfileobj(src, out)
                out.flush()
                os.fchown(out.fileno(), attrs.st_uid, attrs.st_gid)
                os.fchmod(out.fileno(), stat.S_IMODE(attrs.st_mode))
                os.fsync(out.fileno())
                require(sha256(temp) == expected, "预写 JAR 校验失败")
                return temp
            except BaseException:
                temp.unlink(missing_ok=True)
                raise

    def replace(self, temp, expected):
        require(stat.S_ISREG(temp.lstat().st_mode) and sha256(temp) == expected, "待切换文件已变化")
        os.replace(temp, self.jar)
        sync_dir(self.app)
        require(sha256(self.jar) == expected, "原子替换校验失败")
