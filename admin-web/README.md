# Web 管理台

本目录是 React、Vite、Tailwind CSS 和 shadcn/ui 实现的独立管理台。
用户操作见[使用指南](../docs/README.md)，本文只说明开发和部署边界。

## 功能与认证

- 查看当前账户的库存、出入库记录、同步审计、设备和 BOM 预设。
- 管理员管理普通账户、部署配置、日志和 MQTT；普通账户的数据独立。
- 库存写入默认关闭，管理员可在 `/setup` 或管理台设置中启用。启用后可编辑、出入库、删除库存及应用库存资料检查结果。现有部署也可继续通过 `WEB_INVENTORY_ENABLED` 指定。
- 登录通过 `/auth/session` 换取后端 HttpOnly 会话；浏览器不持久保存账户密钥，写请求携带 CSRF Token。
- 「设置 → 关于服务端」可以检查新版本。希望从页面重建 API 和 Web 时，再为 Compose 项目启用 [Updater](../docs/server-web-update.md)。独立容器可按[群晖更新步骤](../docs/docker-manual.md#5-手动更新或切换渠道)更新。

## 本地开发

在仓库根目录执行：

```powershell
cd admin-web
cmd /c npm ci
cmd /c npm run dev
```

默认页面 `http://localhost:5173`，默认 API `http://localhost:8787`。
登录时可以修改 API 地址。API 必须允许页面的实际 origin；会话要求同站点的主机名和协议。

```powershell
cmd /c npm run build
```

产物在 `dist/`，发布附件为 `component-vault-admin-web.zip`。
Vite 构建参数只影响源码构建，不会在已构建的 Hub 镜像中随运行时环境变量重新打包。

## 部署与接口

当前正式版和开发版默认使用单容器布局。`app` 容器内同时运行 API 和 Nginx Web：容器端口分别为 `8787` 和 `80`，Compose 将它们映射到宿主机 `8787` 和 `8081`。`web-*` 兼容标签仍可供历史拆分部署使用，但新部署不再创建独立 Web 容器。

「关于服务端」显示 Web 构建版本和 API 构建版本，分别来自镜像中的 Web 构建产物与 API `/health`。单容器默认命令为 `all`，由进程监管器同时启动 API 和 Nginx；任意一个必要进程异常退出，容器都会退出并交由 Docker 重启。可选 `updater` 仍通过独立命令运行，但它只承担更新任务。

从仓库根目录运行 `docker build -t component-vault:local .`，默认构建目标就是单容器 `app`。维护历史 Web 兼容标签时使用 `--target legacy-web`，该目标只启动 Web。

普通部署只需 `docker-compose.hub.yml` 中的 `app` 服务；需要网页触发容器更新时，使用包含 `app` 和辅助 `updater` 的模板。见[快速部署](../docs/docker-quickstart.md)。
接口契约以[集成指南](../docs/integration-guide.md)为准，不以本页维护一份不完整的端点清单。
