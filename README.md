# Bocchi

一个为单人写作设计的 Java 博客。访客可以免登录阅读已发布的文章，公开页面对访客隐藏写作和管理入口。唯一的管理员 `admin` 可直接访问 `/admin` 登录，登录后可从导航栏进入「管理文章」。没有注册、邀请或在线重置密码的入口。

## Windows 本机使用

1. 安装 JDK 21。双击 `start-blog.cmd`，在浏览器打开 [首页](http://127.0.0.1:8080/)。运行目录包含 `target/blog.jar` 时会直接启动，源码目录首次缺少 JAR 时会先用 Maven Wrapper 构建。
2. 进入 [管理后台](http://127.0.0.1:8080/admin)。首次使用时打开项目内的 `data/setup-code.txt`，复制初始化码，在页面上设置密码。密码至少 10 个字符，UTF-8 编码后不超过 72 字节。初始化码仅使用一次。
3. 使用账号 `admin` 和刚设置的密码登录。点击「写文章」开始写作。
4. 双击 `stop-blog.cmd` 停止这份目录里的博客。也可以在运行窗口按 Ctrl+C。备份或升级前，请等进程退出。

脚本在首次创建数据库时附带三篇本机示例文章，可在后台编辑、撤回或删除。已有数据库不会重新导入示例。想从空站开始，可首次直接运行 `java -jar target/blog.jar`，此时用 Ctrl+C 停止。

应用只监听 `127.0.0.1`。在本机无痕窗口验证访客视角。互联网和局域网里的其他设备无法直接访问此地址。

## 写作与发布

- 点击「保存草稿」或按 Ctrl+S。草稿允许留空正文，标题必填。离开编辑器前请保存。
- 「分栏」和「预览」使用与文章阅读页相同的 Markdown 渲染器。支持表格、链接、引用和带语法高亮的代码块。内嵌 HTML 会转义。
- 「发布」把当前内容复制为公开版本。之后保存草稿不会影响访客正在阅读的文章。点击「更新发布」才会替换公开版本。
- 文章管理页的「撤回」保留草稿。「删除」同时删除草稿和公开版本，无法撤销。
- 在两个窗口修改同一篇文章时，如果版本冲突，先复制当前修改再刷新。系统会拒绝以旧版本覆盖新版本。
- 首页支持按标题搜索、列表和卡片视图、深浅主题。文章只显示日期、标题和摘要，不设置封面。正文仍可用 Markdown 插图。

## Codex

请使用启动博客的同一系统账号安装 Codex CLI 并执行 `codex login`。可用 `codex login status` 查看登录状态。本机验证的版本为 0.180.0。Windows 优先自动发现 npm 包中的原生可执行文件，也可配置绝对路径。

生成标题、生成摘要、润色全文会将正文交给 Codex。润色选段仅提交选中的文字。在线模型会处理这些内容并可能使用账号额度。未经确认的建议不会写入草稿。采纳后需要另行保存。AI 不可用时仍可编辑和发布。

每次最多提交 32,000 个 UTF-16 代码单元，同时只运行一个任务。服务使用独立临时目录、固定命令参数、标准输入和 JSON Schema，关闭命令执行、插件和搜索等工具。CLI 以当前系统账号运行，隔离工作目录不能替代操作系统级别的权限隔离。

## 可选环境变量

更改后重启应用。不要把凭据写入源码或发送给他人。

| 变量 | 用途 |
| --- | --- |
| `BLOG_PORT` | 端口，默认 8080 |
| `BLOG_NAME`、`BLOG_DESCRIPTION` | 站点名称和首页简介。默认名称 Bocchi 显示粉色手写签名，改名后显示自定义文字 |
| `BLOG_ADMIN_HASH` | 受信任的外部 BCrypt 哈希，优先于本地密码文件 |
| `BLOG_CODEX_EXECUTABLE` | Codex 原生程序的绝对路径，Windows 仅接受 .exe |
| `BLOG_CODEX_TIMEOUT` | 每次等待上限，默认 90s，最长 10m |

## 数据与备份

关闭应用后将整个 `data` 文件夹备份到受保护的位置。文章保存在 `data/blog.mv.db`，管理员的 BCrypt 哈希保存在 `data/admin.bcrypt`。运行包不含这些文件。未初始化的目录可能还有一次性初始化码，请勿分享数据目录。恢复时关闭应用并还原同一份完整备份。

若忘记本机密码且没有配置外部哈希，请先停机并备份，再将 `data/admin.bcrypt` 移到安全位置。下次启动会重新生成初始化码，文章保留。

## 构建与测试

源码工程使用 Java 21、Spring Boot、Thymeleaf、Spring Security、MyBatis-Plus、MapStruct、H2、commonmark-java 和原生 JavaScript、CSS。代码高亮使用附带许可的 highlight.js 11.11.1。运行和构建均无需 Node.js。

```powershell
.\mvnw.cmd test
.\mvnw.cmd verify
java -jar target/blog.jar
```

`verify` 包含 JUnit 5 单元测试和 Failsafe 集成测试，使用隔离 H2 数据库、临时目录、CLI 测试进程与模拟模型。报告在 `target/surefire-reports` 和 `target/failsafe-reports`。修改源码后重新执行 `verify` 再用脚本启动。

- `article` 包处理草稿、版本校验、发布快照、Markdown 和页面。
- `codex` 包只生成写作建议。提示词及响应结构在 `src/main/resources/prompts`。
- `config` 包处理管理员、访问控制、本机启停和可选示例导入。
- 页面和样式位于 `src/main/resources/templates` 与 `src/main/resources/static`。后藤一里头像的官方出处和权利标注见 [artwork.md](docs/artwork.md)。
