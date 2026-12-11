# UMM OA 服务器部署说明（MySQL 目标环境）

本文说明如何从 Windows 本地构建并部署代码。本地 H2 和附件按测试数据处理，不上传数据库文件；首次上线使用独立的 MySQL 数据库。

## 目录与数据边界

- 网站目录：`/www/wwwroot/oa.ummtec.com`
- 前端发布目录：`/www/wwwroot/oa.ummtec.com/src/dist`。本地 `npm run build` 先生成项目根目录 `dist`，发布时将其内容放入服务器的 `src/dist`。
- 后端程序：网站目录中的 `back/umm-oa-back.jar`
- 生产配置：`/etc/umm-oa/back.env`（仅服务器保存，权限设为 `600`，不要提交 Git；systemd 通过 `EnvironmentFile` 读取）
- MySQL、上传附件、私有简历和 Offer 文件应放在 Nginx 静态根目录之外；例如 `/www/server/umm-oa-data/`。后端通过 `UPLOAD_DIR` 和 `app.recruit-private-dir` 配置访问。简历、Offer、入职凭证必须继续经过后端认证下载。

## 本地构建

在项目根目录的 PowerShell 执行：

```powershell
npm ci
npm run audit:source
npm run build
Push-Location back
.\mvnw.cmd -q clean package
Pop-Location
```

检查产物：

```powershell
Get-Item dist
Get-ChildItem back\target\umm-oa-back-*.jar | Where-Object { $_.Name -notlike '*.original' }
```

本地构建只产生前后端程序。不要把 `back/data`、`.env`、数据库密码、JWT 密钥或附件目录放入发布包。

## 本地发布

在开发机安装 Node.js/npm 和 Python 3.8+（需带 pip）。项目不要求预先安装 Java、Paramiko 或配置 `JAVA_HOME`：首次发布时脚本会将 Paramiko 安装到当前用户缓存目录，并下载经过 SHA-256 校验的 Java 17 JDK；后续发布复用缓存。JDK 路径只传给本次构建子进程，不修改系统或用户环境变量。然后在项目根目录运行：

```powershell
npm run deploy:production
```

命令会重新构建前端和后端，连接 `8.138.221.191`，并按 `back/.env.database` 的 `DB_TARGET` 将线上后端切换到对应的 `umm_oa_dev` 或 `umm_oa_prod`。切换和迁移前会备份原服务器数据库配置，并用 `mysqldump` 将目标库备份到 `/www/server/umm-oa-backups/`；新后端启动时只应用未执行的版本化 SQL 迁移。业务数据不会在两个库之间复制。脚本优先使用 `UMM_OA_SSH_KEY` 指定的私钥、本机 `~/.ssh/umm-oa-deploy`、SSH Agent 或默认 SSH 密钥；密钥认证失败时才提示输入密码。健康检查失败会恢复上一版应用文件和原数据库连接配置，已执行的兼容性增量迁移保留，备份文件可用于人工恢复。该发布不改上传附件和 Nginx 配置。

需要只发布一个部分时，可以运行：

```powershell
npm run deploy:production:frontend # 只构建并发布前端，备份旧静态文件，不重启后端
npm run deploy:production:backend  # 只构建并发布后端，按 DB_TARGET 切换线上数据库、备份和迁移后重启
```

原来的 `deploy:production` 仍然是前后端一起构建和发布。`package.json` 的 `scriptDescriptions` 字段集中列出所有 npm 命令的中文用途；JSON 格式不支持在 `scripts` 字段中直接写行尾注释。

发布数据库目标由本机 `back/.env.database` 的 `DB_TARGET` 决定。`dev` 发布后线上后端连接 `umm_oa_dev`；`prod` 发布后连接 `umm_oa_prod`。切换只改变数据库连接和执行缺失迁移，不会复制任一库的业务记录。每次后端发布生成数据库逻辑备份，自动保留 30 天；生产服务切库前请确认当前目标值。

本项目当前复用 `back/.env.database` 中的 `root2` 作为本地及线上唯一 MySQL 账号。该账号拥有全局管理员和授权权限，线上应用进程也会使用这一高权限账号；切换目标只会改变服务器 `back.env` 中的连接地址与账号密码，不会新建或授权 MySQL 用户。

“系统 → 特殊功能 → 数据库备份与恢复”页面的数据库切换入口仅对固定超级管理员开放，数据库候选项固定为 `umm_oa_dev` 和 `umm_oa_prod`。切换前会把当前库及目标库各备份到独立 `.sql.gz` 文件，然后切换服务连接、重启并验证；失败会恢复原连接。备份文件仍只列在恢复列表中，恢复会覆盖当前选中的业务库，不会改变当前库选择。部署会安装限权 systemd helper 与 sudoers 规则；切换 helper 只接受 `dev` 或 `prod`，不允许任意数据库名称或命令。原有 `spring_oa_umm` unit 与新服务指向同一 JAR 和端口，已停用旧 unit，由 `oa-umm-back` 独占运行。

服务器地址、SSH 用户和端口可分别通过 `UMM_OA_SSH_HOST`、`UMM_OA_SSH_USER`、`UMM_OA_SSH_PORT` 环境变量覆盖。新电脑需要单独生成 SSH 密钥，并将对应公钥追加到服务器部署账号的 `~/.ssh/authorized_keys`；不要把私钥提交到 Git。

## 首次部署前准备

1. 在宝塔为 `oa.ummtec.com` 单独创建站点和 HTTPS 证书，Nginx 静态目录指向 `/www/wwwroot/oa.ummtec.com/src/dist`。该目录和站点配置只属于此新站点。
2. 安装并确认 Java 17、MySQL 8、Nginx 可用。创建独立业务数据库 `umm_oa_dev`、`umm_oa_prod`，并配置 `back/.env.database` 中使用的数据库账号。
3. 创建非公开数据目录、`/etc/umm-oa/back.env` 和 systemd 服务。生产环境至少设置 `SPRING_PROFILES_ACTIVE=mysql`、`SERVER_PORT=18080`、`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`JWT_SECRET`、`CAPTCHA_VALIDATE=true`、`CAPTCHA_INCLUDE_CODE=false`、`UPLOAD_DIR`、`APP_RECRUIT_PRIVATE_DIR`。`DB_BOOTSTRAP_ENABLED` 保持关闭。后端部署时读取忽略文件 `back/.env.database` 并覆盖服务器 DB 连接；当前复用 `root2`，会给线上应用全局 MySQL 管理权限。
4. 本地 H2 和附件不迁移。首次安装前确认目标 MySQL 库是新建的空库，再初始化该库。
5. 配置 Nginx 将 `/api-qs/`、`/flow-api/` 和 `/profile/` 按项目实际接口转发到后端 `127.0.0.1:18080`。不要把上传或私有附件目录设为静态站点目录。H5 如需单独发布，按项目实际构建产物另设站点或路径。

## 后续自动发布

目标流程是开发者从任意电脑将变更推送到 GitHub 的指定分支，由 GitHub Actions 构建并发布。服务器私钥只保存在 GitHub Actions Secret，不放在开发电脑或仓库；部署账号仅能写入本项目目录。发布流程应备份当前前后端版本、替换 `/www/wwwroot/oa.ummtec.com/src/dist` 和项目专属后端程序、重启专属服务并检查健康状态，失败时恢复上一版程序。日常发布不重新导入业务数据。

仓库工作流位于 `.github/workflows/deploy.yml`，发布脚本模板位于 `back/deploy/umm-oa-release.sh`，服务名使用独立的 `oa-umm-back`。启用前需要完成一次服务器管理员初始化：在宝塔为此域名建独立站点和 HTTPS，Nginx root 指向 `/www/wwwroot/oa.ummtec.com/src/dist`；准备 Java 17、独立 MySQL 新库 `umm_oa_prod`、非公开附件目录和 `/etc/umm-oa/back.env`；安装 `back/deploy/oa-umm-back.service` 和发布脚本；仅授予 `ummdeploy` 运行该发布脚本的 sudo 权限。

GitHub 仓库的 `production` Environment 需要设置以下 Secrets：`UMM_OA_DEPLOY_HOST`、`UMM_OA_DEPLOY_USER`、`UMM_OA_DEPLOY_PORT`、`UMM_OA_DEPLOY_KEY`（CI 专用私钥）、`UMM_OA_KNOWN_HOSTS`（已核验的服务器主机公钥）。不要复用开发电脑私钥，也不要把这些值写进仓库。

本次只读服务器检查确认目标目录不存在，部署账号没有 sudo 权限；服务器有 Nginx/MySQL 进程，但 Java 17 尚未就绪（常见安装目录中仅发现 Java 8）。因此当前工作流会在构建/测试成功且服务器一次性初始化完成后才能自动发布。

现有 `back/tools/deploy_remote.py` 固定使用另一组服务器路径、H2 数据目录和 H2 升级 SQL，不适用于本项目的新目录和 MySQL 环境。

## 数据迁移状态

当前项目提供 MySQL 初始化结构和若干存量升级 SQL。本次本地 H2 数据按测试数据处理，不迁入生产库；首次上线使用新建的独立 MySQL 库。之后增量结构升级需单独审查，每次代码发布不得执行全量数据导入。当前本地完整 Maven 测试有 6 项失败，工作流保留测试门槛，这些测试修复前不会自动部署。
