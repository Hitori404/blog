"""仅认证固定仓库的 GitHub REST 请求。存储下载独立连接，不继承授权。"""
import base64
from email.utils import parsedate_to_datetime
import http.client
import json
import math
import os
from pathlib import Path
import re
import ssl
import stat
import time
from urllib.parse import unquote, urlsplit

from .artifact import DIGEST, MAX_ARCHIVE, REPO, REPO_ID, SHA, WORKFLOW, Pause, require, unpack

ROOT = f"/repos/{REPO}"
API_HOST = "api.github.com"
API_LIMIT = 8 * 1024 * 1024
API_PATH = re.compile(re.escape(ROOT) + r"/(?:"
                      r"git/ref/heads/main"
                      rf"|compare/{SHA.pattern}\.\.\.{SHA.pattern}"
                      rf"|contents/{re.escape(WORKFLOW)}\?ref={SHA.pattern}"
                      rf"|actions/workflows/blog-ci\.yml/runs\?branch=main&event=push&head_sha={SHA.pattern}&per_page=1"
                      rf"|actions/runs/[1-9][0-9]*/artifacts\?name=blog-{SHA.pattern}-[1-9][0-9]*"
                      r"|actions/artifacts/[1-9][0-9]*(?:/zip)?)")
STORAGE_HOST = re.compile(r"(?:[a-z0-9][a-z0-9-]*\.)+(?:blob\.core\.windows\.net|githubusercontent\.com)")


class RetryLater(Pause):
    """只传递固定错误和最早允许重试的 UTC 时间，不保存响应信息。"""

    def __init__(self, message, retry_at):
        super().__init__(message)
        self.retry_at = retry_at


def check_limit(response):
    remaining = response.getheader("X-RateLimit-Remaining")
    retry = response.getheader("Retry-After")
    status = response.status
    if status not in (401, 403, 429) and remaining != "0" and not (status >= 400 and retry):
        return
    deadline = 0
    if retry and re.fullmatch(r"[0-9]{1,12}", retry):
        deadline = math.ceil(time.time()) + int(retry)
    elif retry:
        try:
            when = parsedate_to_datetime(retry)
            if when.tzinfo is not None:
                deadline = math.ceil(when.timestamp())
        except (ValueError, TypeError, OverflowError, OSError):
            pass  # 无效提示仍须服从本地指数退避。
    reset = response.getheader("X-RateLimit-Reset")
    if remaining in ("0", None) and reset and re.fullmatch(r"[0-9]{1,12}", reset):
        deadline = max(deadline, int(reset))
    message = {401: "GitHub 认证失败，请检查只读授权",
               403: "GitHub 拒绝访问，请检查权限或限流"}.get(status, "请求受限或服务暂不可用")
    raise RetryLater(message, deadline)


def request(host, path, headers, limit, output=None):
    # 在发送点再次限制凭据的接收方。存储请求只允许独立 GET，禁止带入任何 API 头。
    if host == API_HOST:
        require(API_PATH.fullmatch(path) and path.endswith("/zip") == (output is not None)
                and headers.get("Authorization", "").startswith("Bearer "), "拒绝未授权或非预期 API 请求")
    else:
        require(not headers and STORAGE_HOST.fullmatch(host) and output is not None, "拒绝非预期存储请求")
    conn = http.client.HTTPSConnection(host, timeout=20, context=ssl.create_default_context())
    try:
        conn.set_debuglevel(0)
        conn.request("GET", path, headers={"User-Agent": "bocchi-pull/1", **headers})
        response = conn.getresponse()
        check_limit(response)
        if host == API_HOST and output is not None:
            # GitHub ZIP 接口只接受一次 302，认证响应正文永不写入产物。
            require(response.status == 302, "GitHub 产物下载响应异常")
            location = response.getheader("Location")
            require(location and headers["Authorization"][7:] not in unquote(location), "产物下载地址异常")
            return location
        require(response.status == 200, "GitHub 请求失败，检查权限、产物有效期或配额")
        if output is None:
            data = response.read(limit + 1)
            require(len(data) <= limit, "API 响应过大")
            return json.loads(data)
        with output.open("xb") as archive:
            while block := response.read(1024 * 256):
                limit -= len(block)
                require(limit >= 0, "产物超过大小限制")
                archive.write(block)
        return None
    except (OSError, http.client.HTTPException, ValueError):
        raise Pause("GitHub 或存储连接失败，或响应格式异常") from None
    finally:
        conn.close()


def storage_url(url):
    require(url.isascii() and url.isprintable() and " " not in url and "\\" not in url,
            "产物存储地址格式不符")
    try:
        parts = urlsplit(url)
        require(parts.scheme == "https" and parts.hostname and STORAGE_HOST.fullmatch(parts.hostname)
                and parts.username is None and parts.password is None and not parts.fragment
                and parts.port in (None, 443) and parts.path.startswith("/") and not parts.path.startswith("//"),
                "非预期产物存储地址")
    except ValueError:
        raise Pause("产物存储地址格式不符") from None
    return parts.hostname, parts.path + ("?" + parts.query if parts.query else "")


def check_repo(repo):
    require(repo["full_name"] == REPO and repo["id"] == REPO_ID, "来源仓库不符")


class GitHub:
    def __init__(self, credential):
        self.credential = credential

    def headers(self):
        try:
            fd = os.open(self.credential, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, "rb") as stream:
                attr = os.fstat(stream.fileno())
                require(stat.S_ISREG(attr.st_mode) and attr.st_uid == 0 and not attr.st_mode & 0o077
                        and 0 < attr.st_size <= 8192, "授权文件权限或大小不符")
                raw = stream.read(8193)
        except OSError:
            raise Pause("无法读取 GitHub 只读授权") from None
        require(len(raw) == attr.st_size and re.fullmatch(rb"[A-Za-z0-9._~+/-]+=*(?:\r?\n)?", raw),
                "无有效只读授权")
        token = raw.rstrip().decode("ascii")
        return {"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json"}

    def api(self, path):
        return request(API_HOST, ROOT + path, self.headers(), API_LIMIT)

    def head(self):
        ref = self.api("/git/ref/heads/main")
        commit = ref["object"]["sha"]
        require(ref["ref"] == "refs/heads/main" and ref["object"]["type"] == "commit"
                and SHA.fullmatch(commit), "无法确认 main 版本")
        return commit

    def successful_run(self, commit):
        require(SHA.fullmatch(commit), "非法提交号")
        runs = self.api("/actions/workflows/blog-ci.yml/runs"
                        f"?branch=main&event=push&head_sha={commit}&per_page=1")["workflow_runs"]
        if not runs:
            return None
        require(len(runs) == 1, "无法确定最新工作流运行")
        run = runs[0]
        check_repo(run["repository"])
        check_repo(run["head_repository"])
        require(run["path"] == WORKFLOW and run["head_branch"] == "main" and run["event"] == "push"
                and run["head_sha"] == commit, "工作流来源或提交不匹配")
        if run["status"] != "completed":
            return None
        require(run["conclusion"] == "success", "最新构建未通过")
        for key in ("id", "run_attempt"):
            require(type(run[key]) is int and run[key] > 0, "工作流编号无效")
        return run["id"], run["run_attempt"]

    def review(self, base, commit):
        # 对比上次成功发布的版本，连续合并时也检查中间所有文件的最终差异。
        require(SHA.fullmatch(base) and SHA.fullmatch(commit), "非法版本标识")
        diff = self.api(f"/compare/{base}...{commit}")
        require(diff["status"] == "ahead" and diff["merge_base_commit"]["sha"] == base
                and len(diff["files"]) < 300, "历史分叉、回退或差异过大")
        for change in diff["files"]:
            for name in (change["filename"], change.get("previous_filename", "")):
                guarded = name.startswith(("src/main/resources/db/", "src/main/java/com/example/blog/config/",
                                           "src/main/java/com/example/blog/migration/", ".mvn/"))
                if name.startswith("src/main/"):
                    guarded |= ("privacy" in name.lower() or name.endswith((
                        "/AuthorServiceImpl.java", "/ReaderServiceImpl.java",
                        "/AuthorMapper.xml", "/PublishedArticleMapper.xml")))
                require(not guarded and name not in {"pom.xml", "mvnw"}, "迁移、构建或权限文件更改，等待人工审核")
        workflow = self.api(f"/contents/{WORKFLOW}?ref={commit}")
        approved = Path(__file__).resolve().parent.parent / WORKFLOW
        require(workflow["type"] == "file" and workflow["encoding"] == "base64"
                and base64.b64decode(workflow["content"]) == approved.read_bytes(),
                "工作流尚未获服务器认可")

    def download(self, commit, run, attempt, directory):
        require(SHA.fullmatch(commit) and type(run) is int and run > 0
                and type(attempt) is int and attempt > 0, "构建标识无效")
        name = f"blog-{commit}-{attempt}"
        result = self.api(f"/actions/runs/{run}/artifacts?name={name}")
        require(result["total_count"] == 1 and len(result["artifacts"]) == 1, "缺少唯一构建产物")
        listing = result["artifacts"][0]
        artifact_id = listing["id"]
        require(type(artifact_id) is int and artifact_id > 0 and listing["name"] == name
                and listing.get("expired", False) is False, "构建产物编号无效或已过期")
        # 列表响应并不保证包含 workflow_run，按 ID 取详情后再次绑定 run 与摘要。
        item = self.api(f"/actions/artifacts/{artifact_id}")
        digest = item.get("digest")
        require(type(item["id"]) is int and item["id"] == artifact_id
                and isinstance(digest, str) and digest.startswith("sha256:")
                and DIGEST.fullmatch(digest[7:]) and listing.get("digest") in (None, digest),
                "构建产物详情或摘要不符")
        require(item["name"] == name and item["expired"] is False
                and type(item["size_in_bytes"]) is int and 0 < item["size_in_bytes"] <= MAX_ARCHIVE,
                "产物已过期、大小或名称异常")
        expected = dict(id=run, repository_id=REPO_ID, head_repository_id=REPO_ID,
                        head_branch="main", head_sha=commit)
        parent = item.get("workflow_run")
        listed = listing.get("workflow_run")
        require(isinstance(parent, dict) and all(parent.get(k) == v for k, v in expected.items()),
                "构建产物来源不符")
        if listed is not None:
            require(isinstance(listed, dict) and all(listed.get(k) == v for k, v in expected.items()),
                    "产物列表与详情来源不一致")
        archive = directory / "artifact.zip"
        path = ROOT + f"/actions/artifacts/{item['id']}/zip"
        location = request(API_HOST, path, self.headers(), MAX_ARCHIVE, archive)
        host, path = storage_url(location)
        request(host, path, {}, MAX_ARCHIVE, archive)
        return unpack(archive, directory / "blog.jar", digest, commit, run, attempt)
