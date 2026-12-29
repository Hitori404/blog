# 将旧版 H2 博客迁移到 PostgreSQL 16

新安装的博客使用 PostgreSQL。已有 H2 文章的站点先完成离线迁移，再启动新版。迁移工具只在显式调用时运行，不启动 HTTP 服务、创建管理员或导入示例文章。正常启动不会自动搬运旧数据。

## 切换前准备

1. 用测试数据演练下方流程。正式切换时暂停所有写入，停止旧应用，确认进程退出。保留旧 JAR、脚本、配置和完整的 `data` 目录备份。管理员文件仍在原目录，数据库迁移不替代这份备份。
2. 另取一份停机后的 `blog.mv.db` 副本，放在仅维护者可读、项目目录以外的位置。指定副本的绝对路径，保留 `.mv.db` 后缀，路径不能含分号。不要复制正在运行的 H2 文件。工具会拒绝直接使用当前工作目录的 `data/blog.mv.db`。
3. 准备独立的空 PostgreSQL 16 数据库，使用 UTF-8 编码，确保服务器提供 `pg_trgm`。迁移账号应具备在目标库建表、创建索引、读取序列及调整自增列的权限。若账号无法创建扩展，请先由数据库管理员在目标库启用 `pg_trgm`。检查目标主机、端口、数据库名和账号。全程保持应用停机。
4. 在源码目录用 JDK 21 执行 `.\mvnw.cmd verify`，确认集成测试通过。下例使用生成的 `target/blog.jar`。若使用发行包，按实际位置替换 JAR 路径。

## 执行迁移

| 环境变量 | 用途 |
| --- | --- |
| `BLOG_MIGRATION_SOURCE` | `import` 和 `verify` 需要的 H2 副本绝对路径 |
| `BLOG_DB_URL` | 默认 `jdbc:postgresql://127.0.0.1:5432/blog`。不要在 URL 里写凭据 |
| `BLOG_DB_USERNAME` | 默认 `blog` |
| `BLOG_DB_PASSWORD` | 由受保护的运行环境注入，必填。不要把密码写入仓库、命令行参数或日志 |

迁移工具单独运行，只读环境变量，不读取应用的本地密码文件。请在 PowerShell 中确认上述变量已指向目标库，将下方示例路径替换为实际备份副本。每个命令都必须成功才能继续。

```powershell
$env:BLOG_MIGRATION_SOURCE = 'D:\blog-backup\copy.mv.db'
$launcher = @(
    '-Dloader.main=com.example.blog.migration.BlogMigration'
    '-cp'
    'target/blog.jar'
    'org.springframework.boot.loader.launch.PropertiesLauncher'
)
java @launcher init
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL 初始化失败' }
java @launcher import
if ($LASTEXITCODE -ne 0) { throw '导入中止，请先检查目标库状态' }
java @launcher verify
if ($LASTEXITCODE -ne 0) { throw '独立校验未通过，保持停写' }
```

Linux 使用相同环境变量和命令，三个阶段依次运行。例如在发行目录执行以下命令。

```sh
for operation in init import verify
do
    java -Dloader.main=com.example.blog.migration.BlogMigration \
        -cp blog.jar org.springframework.boot.loader.launch.PropertiesLauncher "$operation" || exit 1
done
```

## 核对迁移结果

- `init` 使用应用同一套 Flyway 脚本维护目标结构。建表独立于业务导入，导入回滚后仍保留已初始化的空表。
- `import` 以只读模式打开现有 H2 备份，要求使用旧版默认 H2 账号配置。支持完整的旧版文章和快照双表，也支持带分类、星标的三表。旧版文章迁移后归入未分类且无星标。遇到缺表、未知列或部分升级的备份时，先核实源版本。
- 工具获取三张目标表的排他锁，拒绝覆盖非空业务表。先导入父分类和子分类，再导入草稿及其独立的公开快照。它按主键逐列比对两端全部记录，包括正文、换行、时间、版本、分类和星标。自增编号兼顾现有最大 ID 和 H2 下一个编号，保留已删除文章占用过的编号。业务数据与序列在同一事务内提交。
- `verify` 以只读方式重新核对提交后的三表内容和自增序列。日志中的三组行数须符合预期，且最后一个命令须以状态码 0 结束。恢复写入后数据会继续变化，旧备份不能再作为实时校验依据。
- 启动新版时沿用已核对的 PostgreSQL 连接信息和管理员文件，先限制外部写入。核对首页、归档、旧文章链接、未发布修改与公开快照、后台分类及星标。不要在真实站点用删除或撤回来测试。

## 失败和回退

若命令失败，保持停写并保留备份。约束冲突、正文差异或序列校验失败会导致导入事务回滚。连接在提交期间中断时，先用 `verify` 和目标库行数判断提交结果。目标库非空时禁止直接重试覆盖，先查明原因，必要时换全新空库重新演练。

在 PostgreSQL 尚未接受新写入时，可以停止新版，恢复原应用、原配置和原 H2 目录，再核查旧链接和管理员登录。恢复写入后若需回退，先停写、备份 PostgreSQL，并逐项核对这段时间新增、修改、撤回和删除的数据。工具不提供反向同步，直接切回旧 H2 会丢失切换后的变更。

后续日常备份需同时保留 PostgreSQL 数据库备份和管理员文件，并定期在隔离环境验证可恢复性。
