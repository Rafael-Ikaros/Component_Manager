# Docker 单容器部署

按环境选择：[1Panel 面板部署](1panel-deployment.md) · [普通 Docker 容器 / docker run](docker-standalone.md) · [群晖 Container Manager](docker-manual.md)。本篇侧重 Docker Compose。

当前推荐部署方式为 **一个 `app` 容器同时运行 API 与 Web 管理台**。同一容器监听两个端口：`8787` 提供 Android/Windows 客户端及 API 访问，`80` 提供浏览器管理台。宿主机默认映射为 `8787:8787` 和 `8081:80`。

可选的网页更新器 `updater` 仍可使用独立辅助容器。它只负责通过 Docker Compose 更新 `app`，不承载 API 或 Web，也不是正常库存运行所必需的。

## 1. Docker Hub Compose 部署

下载本仓库的 `docker-compose.hub.yml`，与 `.env` 放在同一目录。最简单的正式版部署：

```sh
docker compose -f docker-compose.hub.yml pull
docker compose -f docker-compose.hub.yml up -d
docker compose -f docker-compose.hub.yml ps
```

开发版在 `.env` 中设置：

```dotenv
COMPONENT_VAULT_DOCKER_CHANNEL=dev
```

也可以固定版本：

```dotenv
COMPONENT_VAULT_IMAGE=rafaelikaros/component_manager:0.7.11
```

`COMPONENT_VAULT_IMAGE` 优先于渠道变量。单容器模板只有 `app` 一个应用服务，不再设置 `api`、`admin-web` 服务，也不需要 `--profile web`。

首次启动后：

- Web 管理台：`http://NAS地址:8081/`
- API 健康检查：`http://NAS地址:8787/health`
- 服务器首次设置：`http://NAS地址:8787/setup`

首次设置管理员用户名、密码和 API Token。Web 配置中的管理台来源填写浏览器实际打开的地址，例如 `http://NAS地址:8081`。Android 继续使用 `http://NAS地址:8787` 作为服务器地址。

## 2. 从源码构建

在项目根目录执行：

```sh
docker compose up -d --build
docker compose ps
```

本地模板也只创建一个 `app` 服务。数据库、账户数据、照片、配置和日志保存在 `component_vault_data` 命名卷的 `/data` 中。

如需映射到宿主机目录，修改 `docker-compose.yml`：

```yaml
services:
  app:
    volumes:
      - ./data:/data
```

确保宿主机目录对容器进程可写。首次运行前可以先创建目录。

## 3. 端口及环境变量

| 宿主机端口 | 容器端口 | 用途 |
| --- | --- | --- |
| `8787` | `8787` | API、Android 同步、客户端登录 |
| `8081` | `80` | Web 管理台 |

宿主机端口可以更改，容器端口保持不变。两个端口由同一个容器发布。

常见环境变量：

| 变量 | 用途 |
| --- | --- |
| `API_TOKEN` | 可选管理员 API Token 覆盖；新安装建议在 `/setup` 初始化 |
| `ADMIN_WEB_URL` | Web 管理台公开地址 |
| `ADMIN_WEB_ORIGINS` | 允许访问 API 的浏览器来源 |
| `WEB_INVENTORY_ENABLED` | 是否允许 Web 执行库存写入 |
| `CONFIG_PATH` | 部署配置文件路径覆盖 |
| `LOG_DIR` | 服务日志目录覆盖 |

新安装建议通过 `/setup` 配置。不要将密钥提交到版本库或公开反馈中。

## 4. Watchtower 自动拉取

可选覆盖模板只需针对 `app` 标记更新标签：

```sh
docker compose -f docker-compose.hub.yml -f docker-compose.watchtower.yml up -d
```

Watchtower 默认每天检查一次。启用后它会更新单一 `app` 容器，无需分别更新 API 和 Web。

## 5. 可选网页更新器

如需在 Web「设置 → 关于服务端」触发 Compose 更新，使用：

```dotenv
COMPOSE_PROJECT_NAME=component-vault
COMPONENT_VAULT_DEPLOY_DIR=/绝对路径/component-vault
COMPONENT_VAULT_DOCKER_CHANNEL=latest
```

使用 `docker-compose.hub-web-update.yml` 启动。此模板包含 `app` 和可选的 `updater` 两个容器。Updater 需要挂载 Docker socket、部署目录和任务状态卷，因此只有接受 Docker 管理权限时才启用。普通部署无需安装它。

## 6. 从旧版 API/Web 双容器迁移到单容器

迁移前先安排维护窗口并备份完整 `/data`，包括数据库、`config.json`、`users/`、照片目录和 SQLite 辅助文件。记录原 Compose 项目名、`.env`、宿主机数据卷/目录及自定义端口。

**Compose 部署：**

1. 停止旧项目并移除旧容器，但不要删除命名卷：
   ```sh
   docker compose -f 原docker-compose.yml down
   ```
   不要添加 `-v` 或 `--volumes`。
2. 将原项目目录中的 Compose 文件替换为新版 `docker-compose.hub.yml`，保留原项目名和 `/data` 数据来源。若使用宿主机目录挂载，保持原路径不变。
3. 将 `.env` 中镜像配置改为单一 `COMPONENT_VAULT_IMAGE`。旧的 `COMPONENT_VAULT_WEB_IMAGE` 不再需要。
4. 检查解析结果并启动：
   ```sh
   docker compose -f docker-compose.hub.yml config
docker compose -f docker-compose.hub.yml pull
docker compose -f docker-compose.hub.yml up -d --remove-orphans
   ```
5. 确认 Compose 只显示一个应用服务 `app`，检查 `/health`、Web 登录、Android 同步和库存记录。旧版只有 Token 时，按[密码迁移步骤](accounts.md#从只有-api-token-的版本升级)设置密码。

保持原 Compose 项目名可复用原有项目命名卷。若改了项目名或卷名，必须显式映射旧数据卷，不能让应用启动在新建空卷上。

**群晖独立容器部署：**停止并删除旧 API 与 Web 容器本体，保留 `/data` 的宿主目录或 Docker 卷。用同一个新镜像创建一个容器，映射 `8787 → 8787` 和 `8081 → 80`，并将原有数据目录以读写方式挂载到 `/data`。Entrypoint 保持镜像默认值，命令留空，默认会同时启动 API 和 Web。

迁移前后的容器数变化不会影响数据库结构。若首次设置页面重新出现或库存为空，应立即停止写入并检查 `/data` 是否指向原数据目录。

## 7. 更新单容器

```sh
docker compose -f docker-compose.hub.yml pull
docker compose -f docker-compose.hub.yml up -d
```

若固定版本，只需调整 `.env` 中的 `COMPONENT_VAULT_IMAGE`。更新前建议备份完整 `/data`，更新后核对 `/health` 中的版本和提交号，并验证 Web 登录与客户端同步。
