# Bocchi 单机自动部署

**默认关闭。** 仓库提供 GitHub Actions 工作流、Python 程序、systemd 单元和离线测试。提交这些文件不会向服务器分发部署程序、配置凭据或启用定时器。只有已获授权的运维人员才能执行下文的服务器变更步骤。首次启用前，应在独立的预发布主机演练成功发布、备份失败、健康检查失败后停服、人工恢复和中断处理。**切换失败可能导致持续停服，需要值班人员及时接管。**

## 边界与信任关系

- [工作流](../.github/workflows/blog-ci.yml) 在 GitHub 托管的 Ubuntu 上使用 JDK 21、Node.js 24，执行部署程序测试、`./mvnw -B -DreuseForks=false verify` 和前端测试。各 Java 测试类独立运行，集成测试在临时 PostgreSQL 16 或 H2 上运行。禁止向 CI 提供生产数据库连接、管理员凭据或服务器 SSH 密钥。
- 发往 `main` 的 PR 只运行验证。`Hitori404/blog` 的 `main` 收到 `push` 后，验证成功才上传 `blog-<40位提交号>-<运行尝试编号>`，保留 14 天。**直接推送也会触发构建和产物上传**。启用前必须保护 `main`，只允许经受信任人员审核且 `verify` 通过的 PR 合入，禁止强推、直接推送和管理员绕过。重点审核工作流、构建系统、依赖、权限、隐私与数据库改动。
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

## 验证真实 GitHub Actions 运行

1. 首次发布前复核 `origin` 唯一推送目标为 `https://github.com/Hitori404/blog.git`，以 `git ls-remote --heads origin` 确认 `main` 基线和拟新建的分支。仅推送没有关联开放 PR 的功能分支不会触发本工作流。待授权后，推送已审查的精确提交到同名功能分支，禁止直接推送到 `main`。
2. 开向 `main` 的 PR 后，在 Checks 中核对 PR 的源提交和目标分支，确认 `Bocchi / verify` 由 `pull_request` 事件触发。默认检出 [PR 的临时合并结果](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request)。核对部署测试、Node.js 测试、Maven 单测和集成测试的实际执行数，确认打包和上传两步均跳过。PR 验证不提供可部署的归档。
3. 合入后，重新读取远端 `main` 的 SHA。在 [Actions](https://github.com/Hitori404/blog/actions) 和[工作流运行 API](https://docs.github.com/en/rest/actions/workflow-runs#list-workflow-runs-for-a-workflow) 中筛选 `blog-ci.yml`、`event=push`、`branch=main`、`head_sha=<合入后的 SHA>`。核对最新运行的来源仓库及 ID、工作流路径、`completed`、`success`、运行 ID 和尝试编号。不要沿用 PR 的提交号或尝试编号。
4. 通过[产物 API](https://docs.github.com/en/rest/actions/artifacts#get-an-artifact) 核实唯一且未过期的 `blog-<main SHA>-<尝试编号>` 绑定上述运行和提交。使用已获授权的只读访问下载原始 ZIP。以下命令在已审查的本地仓库中执行，输入独立取得的运行信息和 API 返回的 `sha256:...` 摘要。它会校验 ZIP、内层 JAR、校验文件和发布清单，不执行 JAR。归档重新压缩会改变摘要。

```sh
python3 -B - "${ARTIFACT_ZIP:?}" "${ARCHIVE_DIGEST:?}" "${MAIN_SHA:?}" "${RUN_ID:?}" "${RUN_ATTEMPT:?}" <<'PY'
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from deploy.artifact import unpack

archive, digest, commit, run, attempt = sys.argv[1:]
with TemporaryDirectory() as work:
    meta = unpack(Path(archive), Path(work) / "blog.jar", digest, commit, int(run), int(attempt))
    print(meta["commit"], meta["jar_sha256"])
PY
```

## 先处理数据库和版本差异

[版本检查](../deploy/artifact.py) 比对运行 JAR、候选 JAR 中逐份 SQL 的文件名、版本、SHA-256、Flyway 校验值，以及生产库 `flyway_schema_history` 的完整记录。数据库结构、配置、权限或启动策略与已登记版本不匹配时，暂停人工核实。服务器也会检查两个提交之间的改动，对迁移、鉴权、构建、已识别的隐私变更和无法完整审核的差异暂停。重点关注 `AuthorServiceImpl.java`、`ReaderServiceImpl.java`、`AuthorMapper.xml` 和 `PublishedArticleMapper.xml` 等决定访问范围的文件。程序无法判断所有业务语义，合并前仍须人工审核。

### 人工升级至 V8

**保持定时器关闭，单独审批数据库变更、权限和应用切换。** 自动部署不执行跨版本迁移。V1–V7 脚本保持原样。部署器把 `beforeEachMigrate.sql` 的摘要纳入策略校验，回调不占 Flyway 版本号。先用合成数据和分离账号演练。

| 已确认的起点 | 迁移前的公开集合 | 升级结果 |
| --- | --- | --- |
| V6 | `published_article` 的全部 `article_id` | 仅原快照中因本级或任一上级分类而受限的行标记 `legacy_public` |
| 已提交的 V7 | `public_article` 的全部 `article_id` | 无例外，分类受限及单篇私密继续受限 |
| 空库 | 空集 | 无例外，新发布遵从分类和单篇设置 |

1. 确认定时器关闭，部署器已退出且无待处理的中断记录。按约定取得两把发布锁，隔离流量、停应用并停止其他写入。核实目标库、完整版本历史、脚本校验值、运行包与迁移包。按下文备份并验证可恢复性。锁不能替代停写。
2. 由授权人员按上表在只读事务中保存排序后的公开 ID 集合，受限保管，不写入日志或仓库。核对实际匿名访问规则，起点不明或规则与表不一致时停止。V6 以实际快照为准，不能按篇数、标题、分类开关或草稿推断。
3. 使用经校验的候选 JAR 和专用迁移身份，仅执行下方 `init`。通过受保护的环境注入 `BLOG_DB_URL`、`BLOG_DB_USERNAME` 和 `BLOG_DB_PASSWORD`，切勿使用应用的默认连接。迁移角色需拥有相关表和视图、读写 Flyway 历史、在目标 schema 创建对象、建临时表及锁表。离线入口固定分组，Spring 启动迁移也要求分组事务和校验。**不能先跑旧包、分两次执行 V7 和 V8 或禁用回调。** 一旦 V7 已单独提交，就无法安全还原 V6 的公开范围。
4. 核对退出码、V1–V8 完整历史及 JAR 校验值。用 `public_article` 逐 ID 双向比对原集合。核对 `legacy_public` 仅覆盖预期的 V6 旧快照，隐藏分类在 `public_category` 中不可见，公开视图不返回隐藏分类 ID。分离账号时，另行授权并核验应用角色对 `public_category`、`article_scope`、`public_article` 的 `SELECT` 和原有业务表所需权限。应用保持 `SPRING_FLYWAY_ENABLED=false`，无需读取迁移历史或建临时表。
5. 通过后才切换已审核的应用和匹配 V8 的部署器。恢复外部写入前，匿名只读检查原链接、首页、归档、搜索、站点地图及隐藏目录的 404，核对后台旧快照标识和原有私密访问限制。只在隔离测试中变更隐私和分类。验收通过后按下文重新登记实际版本和预检，启用定时器仍需另行授权。

```sh
java -Dloader.main=com.example.blog.migration.BlogMigration -cp "${REVIEWED_JAR:?}" \
  org.springframework.boot.loader.launch.PropertiesLauncher init
```

回调在取得三张业务表的排他锁后记录临时公开清单，锁冲突立即失败。V8 在同一事务内核对完整集合，清单缺失或集合不符会中止。提交或事务回滚都销毁清单。迁移失败或连接中断时保持停写，保留备份、候选包和现场。先查实际提交状态，确认仍在原版本且故障排除后才能按原步骤重试。已提交 V8 时重复 `init` 不会重建例外。若从 V6 升级却停在 V7、状态不明或验收不符，停止切换并人工复核，禁止批量开放、改写历史、手改部署基线或自动启动旧包。数据库事务回滚不代表应用已恢复，服务可能持续停机。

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
| 存储 | 状态盘可用空间不足 1 GiB 时会暂停，实际还须容纳完整备份和候选包。应用目录所在磁盘至少能再暂存一份 JAR。服务私有 `/tmp` 还需容纳一份完整恢复库及其 WAL。程序不自动删除历史备份，须监控容量并另行管理保留期限 |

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

#### 部署器的最小只读权限

获准后由凭据管理员选择有期限的 GitHub fine-grained PAT，资源所有者为 `Hitori404`，仅选择 `Hitori404/blog`。保留默认的 Metadata 只读权限，仅增加下面两项仓库读取权限。已按旧版只授予 Actions 读取权限的安装，升级前须重新核实授权。无需写权限、Workflows 权限或工作站的登录令牌。

| 权限 | 认证 GET 请求 | 完整一轮 |
| --- | --- | ---: |
| Contents · Read-only | [main 引用](https://docs.github.com/en/rest/git/refs#get-a-reference)两次、[提交差异](https://docs.github.com/en/rest/commits/commits#compare-two-commits)、[工作流源文件](https://docs.github.com/en/rest/repos/contents#get-repository-content) | 4 |
| Actions · Read-only | [工作流运行](https://docs.github.com/en/rest/actions/workflow-runs#list-workflow-runs-for-a-workflow)两次、[产物列表、详情和 ZIP 下载入口](https://docs.github.com/en/rest/actions/artifacts#download-an-artifact)各一次 | 5 |

通过受保护的渠道将单行授权交给 `/etc/blog-deploy/github-read`，父目录 `0700`，文件 `root:root`、`0600`，安排到期前轮换。定时单元通过 `LoadCredential` 读取，手工预检读取本机受限文件。凭据缺失、无效或请求失败会停止本轮，绝不降级为匿名访问。不要把令牌放入 Git、CI、命令行、聊天、日志、应用环境或产物。

部署器仅向 `https://api.github.com/repos/Hitori404/blog/` 下上述固定路径发送授权头。仅 ZIP 入口接收一次 302，随后新建独立 HTTPS 连接，访问 `*.blob.core.windows.net` 或 `*.githubusercontent.com` 的签名地址，不带认证信息。禁止二次跳转、输出签名地址及响应正文。只有存储连接可写下载文件，校验规则不变。

### 3. 登记基线并预检

先根据可信的发布记录，独立核实正在运行的 **40 位提交号** 和 **64 位 JAR SHA-256**。程序可以比对磁盘摘要，提交与 JAR 的对应关系由操作员核实。不要把待部署提交登记成当前版本。将核实的两个非敏感值分别赋给 `LIVE_COMMIT` 和 `LIVE_JAR_SHA256`，在固定安装目录执行。

```sh
cd /usr/local/lib/bocchi
sudo /usr/bin/python3 -E -s -B -m deploy.poll --record-current "${LIVE_COMMIT:?}" "${LIVE_JAR_SHA256:?}"
sudo /usr/bin/python3 -E -s -B -m deploy.poll --check
```

登记会检查当前服务、数据库和页面并写入 `/var/lib/blog-deploy/current.json`。`--check` 下载并检查匹配的候选包，退出后移除临时文件，不备份、不停服、不切换。已是当前版本、另有任务持锁、等待构建都可能正常退出，不能只凭返回码判断候选已通过。首次上线前应确认日志确实显示预期结果。候选与基线不兼容时保持暂停。

### 4. 启用和观察

启用标志与定时器都需要授权。[定时器](../deploy/systemd/blog-deploy.timer) 在开机一小时后首次触发（`OnBootSec=1h`）。根据 [systemd.timer 的时间规则](https://www.freedesktop.org/software/systemd/man/latest/systemd.timer.html)，机器已运行超过一小时时，启用可能立即触发。此后每次部署服务结束约一小时后再轮询（`OnUnitInactiveSec=1h`），调度精度为一秒，无随机延迟。两次启动之间还包含上一轮执行耗时。定时任务先取得 root 独占状态目录中的 `.deploy.lock`，再取两把既有人工发布锁。即使外部锁文件被替换，其他自动任务也不能同时切换。

```sh
sudo install -o root -g root -m 0600 /dev/null /etc/blog-deploy/enabled
sudo systemctl enable --now blog-deploy.timer
systemctl list-timers --all blog-deploy.timer
systemctl show blog-deploy.service -p ActiveState -p Result -p ExecMainStatus
sudo journalctl -u blog-deploy.service -n 60 --no-pager
```

定时服务是 `oneshot`，成功退出后可显示 `inactive`。核对 `current.json` 中的提交和 JAR 摘要与预期一致，再确认 `blog.service` 运行正常。监控部署失败、反复暂停、备份磁盘不足、凭据过期和遗留 `pending.json`。切换使用单实例停启，存在短暂中断。

#### 请求预算与退避

| 状态 | 每轮 GitHub API 调用 | 按每天 24 轮相同状态估算 |
| --- | ---: | ---: |
| 持锁冲突、存在中断记录、仍在退避 | 0 | 0 |
| main 未变或命中故障提交 | 1 | 24 |
| 有更新，构建尚未成功 | 2 | 48 |
| 完整候选预检或发布，含最后复核 | 9 | 216 |

表内只计 GitHub REST API。每次完整下载另有一次存储 GET。实际频率还取决于每轮耗时，提前中止只计已发出的请求。GitHub [主配额](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api)对匿名请求通常为每个出口 IP 每小时 60 次，使用个人令牌通常为每个用户每小时 5,000 次。同一用户的其他工具和手工预检也消耗配额，仍可能触发次级限流。

所有 GitHub 和存储请求均在停服前完成。401、403、429、配额归零或带 `Retry-After` 的错误响应都会暂停本轮。检查授权是否过期、被撤销或缺少权限，403 也可能表示限流。按 [GitHub 退避建议](https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api#handle-rate-limit-errors-appropriately)，部署器取 `Retry-After`、配额耗尽时的 `X-RateLimit-Reset` 和本地等待时间中最晚的期限。本地从 60 秒开始，连续失败翻倍，最长一小时。服务器要求更长等待时始终遵守。

退避在部署锁内记录到 `/var/lib/blog-deploy/github-retry.json`，仅含 UTC 秒数 `until` 和本地退避秒数 `delay`。等待期间每次定时触发立即跳过，手动 `--check` 返回非零，均不访问 GitHub 或执行备份、停服。退避不会加快每小时一次的自动轮询。到期后的下一次触发才重新检查最新 main，正常完成一轮后清除记录。记录损坏时保持暂停，先核实系统时钟和限流状态，不要删除记录强制重试。

## 备份、验收与恢复

1. 若新旧 JAR 字节相同，复验成功后仅更新版本记录。需要换包时，在受限的临时目录中准备备份，切换前复核通过才将备份归档到 `/var/lib/blog-deploy/backups/` 下带时间戳和提交前缀的目录。备份旧包、`data/`、应用环境文件、systemd 单元和附加配置、原版本记录及 `blog.dump`。按相对根目录的路径保存文件，另写 `sha256.json`。校验归档表清单、所有文件摘要及下述隔离恢复结果。备份含敏感数据，不得上传到 GitHub。备份副本仅供受限读取，人工恢复时须另行核对源文件属主、模式和 ACL。
2. 将候选 JAR 暂存到应用目录，复查运行实例、配置、数据库结构、备份数据摘要、最新提交和构建。此时发现数据变化，保留运行中的原服务。写入 `pending.json` 后才开始停服。停服后复查数据、配置和数据库结构，通过后同目录原子替换，启动前再次核对候选 JAR 摘要。正常部署不替换业务配置和数据目录。
3. 检查本机首页、服务和日志、仅监听 `127.0.0.1:8080`，用验证证书的 HTTPS 请求核对首页、图标、归档、规范网址、公开文章详情、站点地图、robots、后台登录及匿名限制、Google 验证文件。V6 以 `published_article` 为准，V7 和 V8 以 `public_article` 为准。无公开文章时跳过详情。当前仅支持单份站点地图。
4. 验收通过后记录新版本，再清除 `pending.json`。正常业务新增不影响成功发布。切换失败时保留中断记录。若已尝试启动候选且磁盘仍是本次候选包，尝试停下并确认状态。若原包停服超时、切换中断、候选无法确认已停或成功后的版本记录写入失败，立即人工核实进程和文件。**任何失败路径都不会自动换回或启动旧包，不会从备份覆盖 PostgreSQL、应用凭据或数据目录。**

### PostgreSQL 一致性与恢复边界

- `pg_dump -Fc` 导出单库一致快照。归档始终由管理员保管。发布器先验证目录，再在私有临时目录用低权限身份创建独立空集群，不开放 TCP，使用本地 peer 认证。恢复前验证数据目录和监听设置，`pg_restore` 仅通过该实例的专用 Unix 套接字，以单事务、遇错退出方式读取归档。程序没有针对生产库的恢复入口。
- 从恢复实例和在线只读查询分别计算全部 7 张表的行数和逐行内容摘要，并核对 3 个标识序列的值和调用状态。同步比对 `data/` 全部文件内容。停服前后复查。快照相同仅说明取样时内容一致。发布锁只协调遵守锁协议的部署任务，无法排除已经开始的事务随后提交、其他数据库会话写入或独立进程修改文件。重复取样也无法覆盖核查到旧版启动的整个时段，因此部署器不提供自动回退开关。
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
| `pending.json` | 阻止部署器执行预检、部署和重新登记。保留现场，核对两个版本、阶段、备份路径及初始数据摘要。阶段只表示最近记录的动作，须另查实际运行进程和磁盘文件。此标志不能阻止系统开机自启或他人直接启动 `blog.service`，勿盲目重启主机或删除标志 |
| `failed.json` | 候选启动或验收失败且确认停服后额外记录故障提交。人工处理完中断记录后仍阻止同一提交重试。优先通过新提交修复。缺少此文件也不能推断候选未启动或可安全恢复 |

### 人工回退

1. 暂停定时器，确认部署器已退出，再按既有顺序持有两把发布锁。先核实当前服务是否仍然正常，尤其是停服超时或验收成功后写状态失败的情况。保留中断记录和全部新写入。
2. 如需恢复旧版，由获授权的运维人员先隔离流量，停应用并暂停所有其他 PostgreSQL 和 `data/` 写入方，包括后台任务和独立脚本。核实在途事务已结束，确保从检查、换包到启动和验收的整个期间，只有指定的恢复操作和受控启动的应用可写。**无法持续排除其他写入或兼容性不明时，保持暂停，禁止启动旧版。**
3. 核对备份 `sha256.json`、`current.json` 和旧包摘要。用当前数据核实结构、配置、权限、私密文章可见性及所有新增内容能否由旧版安全处理。需要时在隔离副本做验证，优先修复并发布向前兼容的版本。只有明确兼容且获准时，才暂存已校验的旧包，恢复 `ubuntu:ubuntu 0600`，同目录原子改名，启动并复验后再恢复流量和其他写入。禁止覆盖在线数据库和数据目录。

确认应用、数据库和配置一致后，归档经过调查的中断记录，释放人工持锁，重新登记实际运行版本。若故障提交仍是 `main` 最新版本，保持禁用直至修复。最后重跑预检并按授权恢复定时器。
