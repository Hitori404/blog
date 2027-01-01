"""GitHub 构建和服务器校验共用的产物格式。只读取归档，绝不执行其中的脚本。"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import tempfile
from zipfile import ZipFile
import zlib

REPO = "Hitori404/blog"
REPO_ID = 1514885758
WORKFLOW = ".github/workflows/blog-ci.yml"
MAX_ARCHIVE = 96 * 1024 * 1024
SHA = re.compile(r"[0-9a-f]{40}")
DIGEST = re.compile(r"[0-9a-f]{64}")
CLASSES = "BOOT-INF/classes/"
SQL = CLASSES + "db/migration/"
PUBLICATION_CALLBACK = SQL + "beforeEachMigrate.sql"


class Pause(Exception):
    """需要人工核实的前置条件，只允许固定消息进入日志。"""


def require(condition, reason):
    if not condition:
        raise Pause(reason)


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def migration(name, data):
    m = re.fullmatch(r"V([1-9][0-9]*)__[\w-]+\.sql", name, re.ASCII)
    require(m, "未知 Flyway 迁移类型")
    # 本仓库使用 UTF-8 版本化 SQL。与 Flyway 一样忽略 BOM 和行尾，再计算有符号 CRC。
    raw = data.decode("utf-8-sig").replace("\r", "").replace("\n", "").encode()
    crc = zlib.crc32(raw)
    return dict(version=int(m[1]), script=name, checksum=crc if crc < 2**31 else crc - 2**32,
                sha256=digest(data))


def check_entry(entry):
    # ZIP 可能不含 POSIX 类型位。允许普通文件和目录，拒绝链接和歧义路径。
    expected = stat.S_IFDIR if entry.is_dir() else stat.S_IFREG
    name = entry.filename
    require(entry.orig_filename == name and "\\" not in name and not entry.flag_bits & 1
            and not set(name.removesuffix("/").split("/")).intersection(("", ".", ".."))
            and stat.S_IFMT(entry.external_attr >> 16) in (0, expected), "归档条目异常")


def inspect_jar(path):
    """比较两个版本的迁移、启动配置和访问控制代码。任何变化都要单独审核。"""
    with ZipFile(path) as jar:
        files = jar.infolist()
        names = set(jar.namelist())
        require(len(names) == len(files) and len(files) < 10000
                and sum(e.file_size for e in files) < 256 * 1024 * 1024, "JAR 结构异常")
        for entry in files:
            check_entry(entry)
        require(jar.testzip() is None, "JAR 损坏")
        manifest = jar.read("META-INF/MANIFEST.MF").decode().splitlines()
        require({"Build-Jdk-Spec: 21", "Start-Class: com.example.blog.BlogApplication",
                 "Main-Class: org.springframework.boot.loader.launch.JarLauncher"}.issubset(manifest)
                and CLASSES + "com/example/blog/BlogApplication.class" in names, "启动类或 JDK 不匹配")
        settings = jar.read(CLASSES + "application.yml")
        require(b"mode: never" in settings and b"clean-disabled: true" in settings, "SQL 初始化配置需审核")
        versions, policy = [], {}
        for entry in files:
            name = entry.filename
            if entry.is_dir():
                continue
            if name == PUBLICATION_CALLBACK:
                policy[name] = digest(jar.read(entry))
            elif name.startswith(SQL):
                versions.append(migration(name[len(SQL):], jar.read(entry)))
            elif name.startswith(("BOOT-INF/lib/flyway-", CLASSES + "application",
                                  CLASSES + "com/example/blog/config/",
                                  CLASSES + "com/example/blog/migration/")):
                policy[name] = digest(jar.read(entry))
        versions.sort(key=lambda row: row["version"])
        require(versions and [m["version"] for m in versions] == list(range(1, len(versions) + 1)),
                "迁移不连续或版本重复")
        # 回调不写 Flyway 历史，仍须校验存在性并用 policy 阻止自动替换。
        require((len(versions) >= 8) == (PUBLICATION_CALLBACK in policy), "V8 公开清单回调与版本不匹配")
        return {"migrations": versions, "policy": policy}


def check_history(info, history):
    """history 为 postgres 只读查询的完整结果，含失败记录，不能仅比较最大版本。"""
    expected = [[m["version"], str(m["version"]), "SQL", m["script"], m["checksum"], True]
                for m in info["migrations"]]
    require(expected == history, "数据库 Flyway 历史与运行包不一致")


def compatible(current, candidate):
    require(current["migrations"] == candidate["migrations"], "迁移新增、删除或改写，须人工审核")
    require(current["policy"] == candidate["policy"], "启动、鉴权或迁移配置有变化，须人工审核")


def metadata(jar, commit, run, attempt):
    require(SHA.fullmatch(commit) and type(run) is int and run > 0
            and type(attempt) is int and attempt > 0, "构建标识无效")
    return dict(format=1, repository=REPO, ref="refs/heads/main", commit=commit,
                run_id=run, run_attempt=attempt, jar_sha256=sha256(jar),
                migrations=inspect_jar(jar)["migrations"])


def checksum(meta):
    return (meta["jar_sha256"] + "  blog.jar\n").encode("ascii")


def manifest_bytes(meta):
    return (json.dumps(meta, sort_keys=True) + "\n").encode("utf-8")


def package(source, output, commit, run, attempt):
    output.mkdir(mode=0o700)
    jar = output / "blog.jar"
    shutil.copyfile(source, jar)
    meta = metadata(jar, commit, run, attempt)
    (output / "blog.jar.sha256").write_bytes(checksum(meta))
    (output / "release.json").write_bytes(manifest_bytes(meta))


def unpack(archive, destination, expected_digest, commit, run, attempt):
    """校验 GitHub 提供的外层摘要，再单独核验 JAR 和发布信息。"""
    require(archive.stat().st_size <= MAX_ARCHIVE and
            expected_digest == "sha256:" + sha256(archive), "GitHub 产物摘要不符")
    limits = {"blog.jar": MAX_ARCHIVE, "blog.jar.sha256": 128, "release.json": 65536}
    with ZipFile(archive) as payload:
        require(sorted(payload.namelist()) == sorted(limits), "产物文件列表不匹配")
        for member in payload.infolist():
            check_entry(member)
            require(0 < member.file_size <= limits[member.filename], "产物条目大小异常")
        # 只有完全验证过的 JAR 才能出现在目标路径。硬链接不会覆盖已存在的文件。
        with tempfile.TemporaryDirectory(dir=destination.parent) as work:
            pending = Path(work) / "candidate.jar"
            with payload.open("blog.jar") as source, pending.open("xb") as jar:
                shutil.copyfileobj(source, jar)
            meta = metadata(pending, commit, run, attempt)
            require(payload.read("blog.jar.sha256") == checksum(meta), "JAR 摘要不匹配")
            require(payload.read("release.json") == manifest_bytes(meta), "提交号、运行编号或迁移清单不匹配")
            os.link(pending, destination)
            return meta


if __name__ == "__main__":
    env = os.environ
    require(env["GITHUB_REPOSITORY"] == REPO and env["GITHUB_REF"] == "refs/heads/main"
            and env["GITHUB_EVENT_NAME"] == "push", "禁止从其他事件发布")
    package(Path("target/blog.jar"), Path("target/release"), env["GITHUB_SHA"],
            int(env["GITHUB_RUN_ID"]), int(env["GITHUB_RUN_ATTEMPT"]))
