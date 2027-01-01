"""只从固定公开仓库读取。授权头只发给 GitHub Actions API。"""
import base64
import http.client
import json
from pathlib import Path
import ssl
import stat
from urllib.parse import urlsplit

from .artifact import DIGEST, MAX_ARCHIVE, REPO, REPO_ID, SHA, WORKFLOW, require, unpack

ROOT = f"/repos/{REPO}"
API_HOST = "api.github.com"
API_LIMIT = 8 * 1024 * 1024


def request(host, path, headers, limit, output=None):
    # 禁用自动重定向。产物下载的短期签名 URL 同样不可输出。
    conn = http.client.HTTPSConnection(host, timeout=20, context=ssl.create_default_context())
    try:
        conn.request("GET", path, headers={"User-Agent": "bocchi-pull/1", **headers})
        response = conn.getresponse()
        if response.status == 302 and output is not None and host == API_HOST:
            location = response.getheader("Location")
            require(location, "缺少产物下载地址")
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
    finally:
        conn.close()


def storage_url(url):
    parts = urlsplit(url)
    require(parts.scheme == "https" and parts.hostname
            and parts.hostname.endswith((".blob.core.windows.net", ".githubusercontent.com"))
            and parts.username is None and parts.password is None and not parts.fragment
            and parts.port in (None, 443), "非预期产物存储地址")
    return parts.hostname, parts.path + ("?" + parts.query if parts.query else "")


def check_repo(repo):
    require(repo["full_name"] == REPO and repo["id"] == REPO_ID, "来源仓库不符")


class GitHub:
    def __init__(self, credential):
        self.credential = credential

    def headers(self):
        attr = self.credential.lstat()
        require(stat.S_ISREG(attr.st_mode) and attr.st_uid == 0 and not attr.st_mode & 0o077
                and 0 < attr.st_size <= 8192, "授权文件权限或大小不符")
        token = self.credential.read_text(encoding="ascii").strip()
        require(token and token.isprintable() and " " not in token, "无有效只读授权")
        return {"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json"}

    def api(self, path):
        headers = self.headers() if path.startswith("/actions/") else {}
        return request(API_HOST, ROOT + path, headers, API_LIMIT)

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
        if location:
            host, path = storage_url(location)
            request(host, path, {}, MAX_ARCHIVE, archive)
        return unpack(archive, directory / "blog.jar", digest, commit, run, attempt)
