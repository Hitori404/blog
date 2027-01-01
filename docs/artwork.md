# 博客配图

## 首页像素夜景

首页使用本地绘制的月夜、列车和城市天际线。桌面和手机分别使用 `src/main/resources/static/images/night-city.png` 和 `night-city-mobile.png`。GitHub 主页与仓库链接由 HTML 提供，展示横幅时无需访问 GitHub。

## 关于页动图

关于页使用站主提供的 `src/main/resources/static/images/bocchiwww.gif`，保留原始动画和透明背景。页面标注的是角色出处。下方动画官网的链接仅对应登录页的静态头像。

## 云端图片与缓存

[Caddy 配置片段](../deploy/caddy/blog-assets.caddy)和 [WebP 副本](../deploy/caddy/webp/)由服务器单独维护。现有自动部署只更新博客 JAR，合并后不会覆盖 Caddy 配置或图片。直接运行博客时仍提供原始 GIF 和 PNG。

首页两张夜景图和关于页动图沿用原网址。请求明确接受 WebP 且副本存在时，Caddy 返回无损 WebP，并通过 `Vary: Accept` 区分格式。其他请求回到博客获取原图。图片缓存 7 天，CSS、JavaScript 和 SVG 缓存 10 分钟。公开缓存只用于清单中类型匹配、没有 `Set-Cookie` 的成功响应。

更换图片时，请同步维护以下文件。

1. 将新副本放在 `deploy/caddy/webp/images/`，文件名为原名加上 `.webp`，例如 `bocchiwww.gif.webp`。核对尺寸、透明度和像素。动图还要核对逐帧时长和循环次数。
2. 更新 `deploy/caddy/webp/sources.sha256` 中相应原图的摘要。在仓库根目录运行下列命令检查原图与清单是否匹配。

   ```sh
   (cd src/main/resources/static && sha256sum -c ../../../../deploy/caddy/webp/sources.sha256)
   ```

3. 将 `deploy/caddy/webp/` 内的文件按相同目录结构同步到服务器的 `/srv/blog-webp/`。如果新副本尚未就绪，先移走旧副本，让请求回退到原图。同名图片在浏览器中最多可保留 7 天。

服务器的 Caddyfile 只需定义一次 `(blog_assets)`，在站点内用 `import blog_assets` 引用。更新规则时保留原有站点和反向代理配置，先备份并用 `caddy validate` 校验，再平滑重载。分别使用 `Accept: image/webp` 和 `Accept: image/gif` 请求 `/images/bocchiwww.gif`，检查响应类型、缓存时间和 `Vary`。

## 登录页头像

管理员登录页使用《孤独摇滚！》官方提供的后藤一里头像。图片保留原文件和画面中的版权信息。

- [动画官网头像与壁纸发放页](https://bocchi.rocks/special/icon_present/)
- [后藤一里头像原图](https://bocchi.rocks/_teaser/assets/img/special/icon_present/files/dc_icon_1.png)
- 本地路径为 `src/main/resources/static/images/hitori.png`。
- 原文件 SHA-256 为 `b18f6b9990c777afb8fd57116681d59683c06d3c2b9687c24bebadf99b533f3f`。

©はまじあき／芳文社・アニプレックス

本项目为个人本机使用。该图片的权利归原权利人。公开部署、分发或商用前，请另行确认图片使用范围，或更换为自己拥有相应授权的素材。
