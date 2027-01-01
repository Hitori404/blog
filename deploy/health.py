"""只读探测。HTTPS 默认校验证书，不跟随重定向，不记录正文或会话。"""
import http.client
import re
import ssl
import struct
import time
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path
from urllib.parse import urljoin

from .artifact import require

DOMAIN = "bocchi404.duckdns.org"
SITE = "https://" + DOMAIN
VERIFICATION_DIR = Path("/srv/bocchi-search-console")
NS = "{http://www.sitemaps.org/schemas/sitemap/0.9}"


def verification_file():
    # 从 Caddy 已托管的目录获取当前文件名，仓库无需保存站点验证标识。
    files = [p for p in VERIFICATION_DIR.glob("google*.html")
             if re.fullmatch(r"google[a-f0-9]{16}\.html", p.name)]
    require(len(files) == 1 and not files[0].is_symlink() and files[0].is_file()
            and 0 < files[0].stat().st_size <= 4096, "无法确认唯一 Google 验证文件")
    return files[0]


def get(path, *, local=False):
    if local:
        connection = http.client.HTTPConnection("127.0.0.1", 8080, timeout=3)
    else:
        connection = http.client.HTTPSConnection(DOMAIN, timeout=8, context=ssl.create_default_context())
    try:
        connection.request("GET", path, headers={"Host": DOMAIN, "Cache-Control": "no-cache",
                                                "User-Agent": "Bocchi-Release-Check/1"})
        response = connection.getresponse()
        body = response.read(12 * 1024 * 1024 + 1)
        require(len(body) <= 12 * 1024 * 1024, "健康检查响应过大")
        return response.status, response.headers.get_content_type(), response.getheader("Location"), body
    finally:
        connection.close()


def ready(timeout=55):
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        try:
            status, mime, _, body = get("/", local=True)
            if status == 200 and mime == "text/html" and b"<main" in body:
                return
        except (OSError, http.client.HTTPException):
            pass
        time.sleep(1)
    require(False, "本机首页就绪超时")


def check_icon(icon):
    # 仅检查尺寸会放过传输中截断的图片。逐块验证长度、CRC 和末尾标记。
    require(icon.startswith(b"\x89PNG\r\n\x1a\n"), "图标签名异常")
    offset, pixels = 8, False
    while offset + 12 <= len(icon):
        size, tag = struct.unpack_from(">I4s", icon, offset)
        end = offset + 8 + size
        require(end + 4 <= len(icon)
                and zlib.crc32(icon[offset + 4:end]) == struct.unpack_from(">I", icon, end)[0],
                "图标块不完整")
        if offset == 8:
            require(tag == b"IHDR" and size == 13
                    and struct.unpack_from(">II", icon, offset + 8) == (96, 96), "图标尺寸异常")
        if tag == b"IDAT" and size:
            pixels = True
        if tag == b"IEND":
            require(pixels and size == 0 and end + 4 == len(icon), "图标内容异常")
            return
        offset = end + 4
    require(False, "图标截断")


def public_checks(public_ids):
    def fetch(path, expected="text/html"):
        status, mime, _, data = get(path)
        require(status == 200 and mime == expected and data, "HTTPS 状态或类型异常 " + path)
        return data

    def page(path):
        html = fetch(path).decode()
        require("<main" in html and "</html>" in html and
                f'rel="canonical" href="{SITE}{path}"' in html, "规范网址或正文异常 " + path)
        return html

    home = page("/")
    require("最新文章" in home and 'href="/favicon.png"' in home, "首页异常")
    require("文章归档" in page("/archive"), "归档异常")
    check_icon(fetch("/favicon.png", "image/png"))
    require(f"Sitemap: {SITE}/sitemap.xml" in fetch("/robots.txt", "text/plain").decode().splitlines(),
            "robots 指向异常")
    sitemap = ET.fromstring(fetch("/sitemap.xml", "application/xml"))
    require(all(entry.tag == NS + "url" and len(entry.findall(NS + "loc")) == 1
                for entry in sitemap), "站点地图条目异常")
    urls = [entry.findtext(NS + "loc") for entry in sitemap]
    expected = {SITE + "/", SITE + "/archive"} | {SITE + "/articles/" + str(i) for i in public_ids}
    require(sitemap.tag == NS + "urlset" and len(sitemap) == len(urls) == len(expected)
            and set(urls) == expected, "站点地图与数据库公开范围不一致")
    if public_ids:
        article = 70 if 70 in public_ids else min(public_ids)
        html = page(f"/articles/{article}")
        require(f'data-article-id="{article}"' in html and 'data-private="true"' not in html
                and 'class="article-title"' in html and '<article' in html and '</article>' in html,
                "公开文章页异常")
    login = fetch("/admin/login")
    require(b'action="/admin/login"' in login and b'method="post"' in login.lower()
            and b'type="password"' in login and b'name="password"' in login and b'name="username"' in login
            and b'name="_csrf"' in login and b'name="code"' not in login, "登录页异常")
    for path in ("/admin", "/admin/reviews"):
        code, _, location, _ = get(path)
        require(code in (302, 303) and urljoin(SITE, location or "") == SITE + "/admin/login",
                "匿名访问后台未跳转到本站登录页")
    verification = verification_file()
    require(fetch("/" + verification.name) == verification.read_bytes(), "Google 验证文件异常")
