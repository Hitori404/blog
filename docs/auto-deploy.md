# Bocchi 单机自动部署

**默认关闭。** 仓库提供 GitHub Actions 工作流、Python 程序、systemd 单元和离线测试。提交这些文件不会向服务器分发部署程序、配置凭据或启用定时器。只有已获授权的运维人员才能执行下文的服务器变更步骤。首次启用前，应在独立的预发布主机演练成功发布、备份失败、健康检查失败回退和中断恢复。

## 边界与信任关系

- [工作流](../.github/workflows/blog-ci.yml) 在 GitHub 托管的 Ubuntu 上使用 JDK 21、Node.js 24，执行部署程序测试、`./mvnw -B -DreuseForks=false verify` 和前端测试。各 Java 测试类独立运行，集成测试在临时 PostgreSQL 16 或 H2 上运行。禁止向 CI 提供生产数据库连接、管理员凭据或服务器 SSH 密钥。
- 发往 `main` 的 PR 只运行验证。`QXR0/blog` 的 `main` 收到 `push` 后，验证成功才上传 `blog-<40位提交号>-<运行尝试编号>`，保留 14 天。**直接推送也会触发构建和产物上传**。启用前必须保护 `main`，只允许经受信任人员审核且 `verify` 通过的 PR 合入，禁止强推、直接推送和管理员绕过。重点审核工作流、构建系统、依赖、权限、隐私与数据库改动。
- 服务器主动查询 GitHub，仅选择当前 `main` 提交的指定工作流和成功的 `push` 运行。核对仓库名称与固定 ID、分支、工作流路径、提交、运行编号、尝试编号、工作流正文及归档 SHA-256。部署前再次核对 main 和成功运行，拒收较旧提交、过期产物和重跑前的旧包。每次只取当前 main，连续合并可能跳过中间版本。归档必须只包含 `blog.jar`、`blog.jar.sha256`、`release.json`。逐项重算 JAR 摘要和迁移清单。摘要用于完整性校验，仍须信任经审核合入的代码和 GitHub 构建环境。
- 发布机只使用本机安装的部署程序。更新 `deploy/`、systemd 单元或工作流时，先暂停定时器，单独审核并更新安装副本。工作流副本按字节比对，改动换行也会暂停。服务器不执行归档中的运维脚本，不开放 Webhook 端口。
- 程序不运行生产迁移，不覆盖生产数据库，不改 Caddy、证书、SSH 或防火墙。业务应用以 `ubuntu` 身份运行。部署器需要 root 权限检查进程、保护备份、切换文件和控制 `blog.service`。现有应用账号 `ubuntu` 具有 sudo 权限，自动上线意味着新代码也能以该账号运行。启用前必须人工评估其权限和供应链风险，优先规划迁至无特权账号并同步调整部署检查。未经授权不得改变现有权限。

## 仓库内审查与离线测试

从仓库根目录用普通用户执行。Python 需 3.11 或以上，仅使用标准库。默认测试用临时文件和模拟对象替代 GitHub、PostgreSQL、systemd 和 HTTPS。不要在生产主机上用 `--apply` 做测试。

```sh
python3 -B -m unittest discover -s deploy/tests -v
python3 -B -m deploy.poll --help
systemd-analyze verify deploy/systemd/blog-deploy.service deploy/systemd/blog-deploy.timer
```

已具备 PostgreSQL 16 工具时，可选跑一次真实的隔离恢复测试。以下命令只需要普通用户。测试创建两个临时实例，使用私有 Unix 套接字和合成表，验证恢复一致性、等行数修改、序列变化和损坏归档。测试显式禁用生产数据库调用接口，不执行项目迁移。临时路径应简短，不含空格。

```sh
mkdir -p .local/pg-test
TMPDIR="$PWD/.local/pg-test" BOCCHI_TEST_PG16=1 python3 -B -m unittest deploy.tests.test_poll.DatabaseToolsTests -v
```

完整 Maven 集成测试会初始化临时数据库并执行测试库迁移。若当前审查范围禁止执行任何迁移或生成凭据，请勿在本机运行 `verify` 或涉及管理员初始化的测试。获准使用隔离 CI 后，复核完整报告和产物。服务器 `--check` 需要真实运行环境和 GitHub 访问条件，不属于离线测试。

## 先处理数据库和版本差异

[版本检查](../deploy/artifact.py) 比对运行 JAR、候选 JAR 中逐份 SQL 的文件名、版本、SHA-256、Flyway 校验值，以及生产库 `flyway_schema_history` 的完整记录。数据库结构、配置、权限或启动策略与已登记版本不匹配时，暂停人工核实。服务器也会检查两个提交之间的改动，对迁移、鉴权、构建、已识别的隐私变更和无法完整审核的差异暂停。重点关注 `AuthorServiceImpl.java`、`ReaderServiceImpl.java`、`AuthorMapper.xml` 和 `PublishedArticleMapper.xml` 等决定访问范围的文件。程序无法判断所有业务语义，合并前仍须人工审核。

**从 V6 升至 V7 时，保持定时器关闭。** V7 新增私密文章标志和三张视图。原来只隐藏分类名的分支，升级后会同时限制所属文章。先确认分类继承关系和公开文章清单，在隔离副本上核实可见性、运行账号的视图查询权限和恢复预案。另行审批备份、数据库变更和应用切换。验收后重新登记实际运行的提交和 JAR。禁止只改 `current.json`、跳过迁移检查或直接退回不理解私密标记的旧 JAR。

## 未来获准后的首次安装

以下命令仅供**已获授权的管理员**在目标主机执行，需逐段核对。操作前确保没有部署或手工维护正在进行，且 `/etc/blog-deploy/enabled` 不存在。已有安装先按下文暂停并备份原有部署器、单元和状态。不要从未审查的 PR 目录启动 root 程序。

### 1. 核对主机

| 项目 | 预期状态 |
| --- | --- |
| 应用 | `blog.service` 正常运行，`ubuntu:ubuntu`，工作目录 `/home/ubuntu/blog`，`blog.jar` 为常规文件、权限 `0600` |
| 数据库 | PostgreSQL 16，库名 `blog`，`/run/postgresql` 的 5432 端口允许系统账号 `postgres` 通过 peer 只读查询和 `pg_dump`，工具在 `/usr/lib/postgresql/16/bin/`，包括 `initdb`、`pg_ctl`、`psql`、`pg_dump` 和 `pg_restore`，本机可用 `pg_trgm` |
| 配置 | `/etc/blog-db/blog.env`、`/etc/systemd/system/blog.service` 和同名 `.d` 目录，`SPRING_FLYWAY_ENABLED=false`，无未纳管的外部应用配置 |
| 运行条件 | `/usr/bin/python3`、`runuser`、`setpriv`、系统低权限账号 `nobody`、`ss`、`systemctl`、`journalctl`，有效 CA 证书，`/srv/bocchi-search-console/` 下有且仅有一个名称符合 `google<16位小写十六进制>.html` 的常规验证文件，可通过 HTTPS 访问 GitHub API、产物存储和本站 |
| 发布互斥 | 已有 `/home/ubuntu/.blog-release.lock` 和 `/home/ubuntu/blog/.release.lock` 两个普通文件，手工发布也必须按此顺序取得排他锁 |
| 存储 | 状态盘可用空间不足 1 GiB 时会暂停，实际还须容纳完整备份和候选包。应用目录所在磁盘至少能再暂存新旧两份 JAR。服务私有 `/tmp` 还需容纳一份完整恢复库及其 WAL。程序不自动删除历史备份，须监控容量并另行管理保留期限 |

### 2. 安装已审查的文件

在已核实的源码根目录操作。安装目录及其上级必须由 root 管理，禁止应用用户写入。为避免 Python 加载未审核代码，升级时检查并移除不再使用的旧模块，勿直接将服务器安装目录指向 Git 工作树。

```sh
set -eu
base=/usr/local/lib/bocchi
sudo install -d -o root -g root -m 0755 "$base" "$base/deploy" "$base/.github" "$base/.github/workflows"
sudo install -o root -g root -m 0644 deploy/*.py "$base/deploy/"
sudo install -o root -g root -m 0644 .github/workflows/blog-ci.yml "$base/.github/workflows/"
sudo install -d -o root -g root -m 0700 /etc/blog-deploy /var/lib/blog-deploy
sudo install -o root -g root -m 0644 deploy/systemd/blog-deploy.service deploy/systemd/blog-deploy.timer /etc/systemd/system/
sudo systemd-analyze verify /etc/systemd/system/blog-deploy.service /etc/systemd/system/blog-deploy.timer
sudo systemctl daemon-reload
```

由凭据管理员通过受保护的渠道将只限 `QXR0/blog` 的 GitHub Actions 只读授权放在 `/etc/blog-deploy/github-read`，单行，`root:root`、`0600`。工作流无需该凭据。单元通过 `LoadCredential` 读取，手工预检使用本机受限文件。只向 GitHub API 的 `/actions/` 路径发送授权头。分支、差异和工作流内容使用无授权的公开 API，不将授权头转发给产物存储服务。不要将凭据放入 Git、命令行、日志、聊天或应用环境文件。不要打印 GitHub 签名下载地址。

### 3. 登记基线并预检

先根据可信的发布记录，独立核实正在运行的 **40 位提交号** 和 **64 位 JAR SHA-256**。程序可以比对磁盘摘要，提交与 JAR 的对应关系由操作员核实。不要把待部署提交登记成当前版本。将核实的两个非敏感值分别赋给 `LIVE_COMMIT` 和 `LIVE_JAR_SHA256`，在固定安装目录执行。

```sh
cd /usr/local/lib/bocchi
sudo /usr/bin/python3 -E -s -B -m deploy.poll --record-current "${LIVE_COMMIT:?}" "${LIVE_JAR_SHA256:?}"
sudo /usr/bin/python3 -E -s -B -m deploy.poll --check
```

登记会检查当前服务、数据库和页面并写入 `/var/lib/blog-deploy/current.json`。`--check` 下载并检查匹配的候选包，退出后移除临时文件，不备份、不停服、不切换。已是当前版本、另有任务持锁、等待构建都可能正常退出，不能只凭返回码判断候选已通过。首次上线前应确认日志确实显示预期结果。候选与基线不兼容时保持暂停。

### 4. 启用和观察

启用标志与定时器都需要授权。启动定时器后第一次轮询可能立即发生。常规间隔约三分钟，另有少量随机延迟。定时任务先取得 root 独占状态目录中的 `.deploy.lock`，再取两把既有人工发布锁。即使外部锁文件被替换，其他自动任务也不能同时切换。

```sh
sudo install -o root -g root -m 0600 /dev/null /etc/blog-deploy/enabled
sudo systemctl enable --now blog-deploy.timer
systemctl list-timers --all blog-deploy.timer
systemctl show blog-deploy.service -p ActiveState -p Result -p ExecMainStatus
sudo journalctl -u blog-deploy.service -n 60 --no-pager
```

定时服务是 `oneshot`，成功退出后可显示 `inactive`。核对 `current.json` 中的提交和 JAR 摘要与预期一致，再确认 `blog.service` 运行正常。监控部署失败、反复暂停、备份磁盘不足、凭据过期和遗留 `pending.json`。切换使用单实例停启，存在短暂中断。

## 备份、验收与恢复

1. 若新旧 JAR 字节相同，复验成功后仅更新版本记录。需要换包时，在受限的临时目录中准备备份，切换前复核通过才将备份归档到 `/var/lib/blog-deploy/backups/` 下带时间戳和提交前缀的目录。备份旧包、`data/`、应用环境文件、systemd 单元和附加配置、原版本记录及 `blog.dump`。按相对根目录的路径保存文件，另写 `sha256.json`。校验归档表清单、所有文件摘要及下述隔离恢复结果。备份含敏感数据，不得上传到 GitHub。备份副本仅供受限读取，人工恢复时须另行核对源文件属主、模式和 ACL。
2. 将新旧 JAR 暂存到应用目录，复查当前运行实例、配置、数据库结构、最新提交和构建。写入 `pending.json` 后才停止应用。停服后复查数据、配置和数据库结构。备份后有新写入时取消切换，只在原配置与结构仍兼容且尚未尝试启动候选时恢复原服务。检查通过才同目录原子替换并启动。正常部署不替换业务配置和数据目录。
3. 检查本机首页、服务和日志、仅监听 `127.0.0.1:8080`，用验证证书的 HTTPS 请求核对首页、图标、归档、规范网址、公开文章详情、站点地图、robots、后台登录及匿名限制、Google 验证文件。V6 以 `published_article` 为准，V7 以 `public_article` 为准。无公开文章时跳过详情。当前仅支持单份站点地图。
4. 验收通过后记录新版本，正常业务新增不影响成功发布。若切换失败且已尝试启动候选，先停候选，再核对数据快照、结构、配置和旧包。仅在数据未变且兼容性确认后恢复旧 JAR 并重复验收。**不自动还原 PostgreSQL、应用凭据或数据目录**。若无法确认兼容，可能保持停服，须立刻人工处理。

### PostgreSQL 一致性与恢复边界

- `pg_dump -Fc` 导出单库一致快照。归档始终由管理员保管。发布器先验证目录，再在私有临时目录用低权限身份创建独立空集群，不开放 TCP，使用本地 peer 认证。恢复前验证数据目录和监听设置，`pg_restore` 仅通过该实例的专用 Unix 套接字，以单事务、遇错退出方式读取归档。程序没有针对生产库的恢复入口。
- 从恢复实例和在线只读查询分别计算全部 7 张表的行数和逐行内容摘要，并核对 3 个标识序列的值和调用状态。同步比对 `data/` 全部文件内容。停服后复查，避免在线备份期间写入的内容被忽略。数据库、序列和文件系统之间没有跨系统事务，应用以外的写入方须在维护期间暂停。检测到新对象、差异或状态未知时禁止跨版本自动回退。
- 演练跳过所有者和对象授权，不恢复系统角色，不能替代正式环境权限演练。迁移后尤其要验证旧版本不会重新暴露受限文章。详见 [PostgreSQL 16 备份](https://www.postgresql.org/docs/16/app-pgdump.html)和[恢复](https://www.postgresql.org/docs/16/app-pgrestore.html)的范围说明。

### 暂停和故障分流

```sh
sudo systemctl disable --now blog-deploy.timer
sudo rm -f /etc/blog-deploy/enabled
systemctl show blog-deploy.service -p ActiveState -p SubState -p Result
```

停止计时器不会终止已开始的切换。等待单次服务彻底结束后再维护，避免强杀进程、并发换包或删除锁文件。

| 现场 | 处理 |
| --- | --- |
| 无新提交、构建未结束或任务持锁 | 等待下一轮。若产物过期，在 GitHub 核实并重新运行可信工作流 |
| 来源、摘要、工作流副本、迁移、服务或配置检查未通过 | 暂停并核对变动，检查 GitHub API 配额、凭据有效期、权限及日志。不要关闭校验或随意重写基线 |
| `failed.json` | 已回退并阻止同一提交反复发布。优先通过新提交修复。确需重试原提交时，先查明原因、重新授权并在暂停状态下归档故障记录，再预检 |
| `pending.json` | 可能中断或回滚失败。保留现场，核实磁盘及运行中的 JAR、备份、数据库结构、权限和服务状态。后续任务会被阻止。不得只删标志重试 |

### 人工回退

暂停定时器，确认服务已退出发布流程，再按既有顺序持有两把锁。选择对应备份，核对 `sha256.json`、备份 `current.json`、原 `home/ubuntu/blog/blog.jar` 摘要和生产数据库兼容性。若存在权限语义或结构差异，保持暂停并制定专门恢复方案。仅当兼容且获准时，在应用目录暂存校验通过的旧包，恢复 `ubuntu:ubuntu 0600`，停 `blog.service` 后同目录原子改名，再启动和复验。不要把备份目录直接覆盖到运行目录。

确认应用、数据库和配置一致后，归档经过调查的中断记录，释放人工持锁，重新登记实际运行版本。若故障提交仍是 `main` 最新版本，保持禁用直至修复或确认阻断记录有效，以免再次部署。最后重跑预检并按授权恢复定时器。
