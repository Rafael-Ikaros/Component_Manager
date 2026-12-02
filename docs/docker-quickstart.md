# Docker 单容器部署

按环境选择：[1Panel 面板部署](1panel-deployment.md) · [普通 Docker 容器 / docker run](docker-standalone.md) · [群晖 Container Manager](docker-manual.md)。本篇侧重 Docker Compose。

API 使用 `8787`，Web 管理台使用 `80`，默认宿主机端口分别为 `8787` 和 `8081`。两个服务放在一个还是两个容器里，取决于实际拉取的镜像。

可选的网页更新器 `updater` 仍可使用独立辅助容器。它只负责通过 Docker Compose 更新 `app`，不承载 API 或 Web，也不是正常库存运行所必需的。

## 选择部署方式

先拉取计划使用的镜像，再查看布局标签和默认命令。开发渠道把下列两处 `latest` 换成 `dev`。

```sh
docker pull rafaelikaros/component_manager:latest
docker image inspect --format '{{index .Config.Labels "io.componentvault.image-layout"}} {{json .Config.Cmd}}' rafaelikaros/component_manager:latest
```

| 检查结果 | 部署方法 |
| --- | --- |
| `unified ["api"]` | 使用下方双容器模板。API 容器映射 `8787:8787` 并挂载 `/data`，Web 容器使用同一镜像、命令 `web`、映射 `8081:80`。 |
| `single ["all"]` | 使用本文第 1 节的单容器模板。 |
| 其他结果 | 查阅对应固定版本的部署说明。 |

Docker Hub 的正式渠道 `latest` 当前为 `0.7.9`（`unified ["api"]`），开发渠道 `dev` 当前为 `0.8.0-dev.8`（`single ["all"]`）。两个渠道均提供 linux/amd64 和 linux/arm64。Android 单端预发布不会推进服务端镜像渠道。

**已发布双容器镜像的新安装**可在空项目目录运行以下命令。现有部署沿用原项目目录、项目名、模板和数据挂载。

```sh
curl -fL 'https://raw.githubusercontent.com/Rafael-Ikaros/Component_Manager/v0.7.9/docker-compose.hub.yml' -o docker-compose.hub.yml
docker compose -f docker-compose.hub.yml --profile web up -d
```

需要网页更新的双容器部署使用[对应版本的 Updater 教程](https://github.com/Rafael-Ikaros/Component_Manager/blob/v0.7.9/docs/server-web-update.md)。群晖界面可使用[双容器图文教程](https://github.com/Rafael-Ikaros/Component_Manager/blob/v0.7.9/docs/docker-manual.md)。

## 1. 布局为 single 的 Docker Hub Compose 部署

下载本仓库的 `docker-compose.hub.yml`。在同一目录的 `.env` 中选择单容器开发版：

```dotenv
COMPONENT_VAULT_DOCKER_CHANNEL=dev
```

也可以固定版本：

```dotenv
# 固定到单容器开发版
COMPONENT_VAULT_IMAGE=rafaelikaros/component_manager:0.8.0-dev.8
```

`COMPONENT_VAULT_IMAGE` 优先于渠道变量。单容器模板只有 `app` 一个应用服务，不再设置 `api`、`admin-web` 服务，也不需要 `--profile web`。

```sh
docker compose -f docker-compose.hub.yml pull
docker compose -f docker-compose.hub.yml up -d
docker compose -f docker-compose.hub.yml ps
```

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
COMPONENT_VAULT_DOCKER_CHANNEL=dev
```

使用 `docker-compose.hub-web-update.yml` 启动。此模板包含 `app` 和可选的 `updater` 两个容器。Updater 需要挂载 Docker socket、部署目录和任务状态卷，因此只有接受 Docker 管理权限时才启用。普通部署无需安装它。

## 6. 从旧版 API/Web 双容器迁移到单容器

适用于 0.7.8 的 API/Web 两个镜像，也适用于 0.7.9 用同一镜像运行 API 和 Web 的项目。仓库数据在原 **API** 的 `/data`。有 Updater 的项目还要保留项目目录、项目名和 Updater 状态卷。网页里的渠道切换只负责更新现有部署；首次从两个业务容器改为一个，需要更换一次 Compose 模板或在群晖重新创建应用容器。

1. **先选目标。** 下载目标固定版本镜像，按[选择部署方式](#选择部署方式)确认是 `single ["all"]`。如果目标还是 `unified ["api"]`，请沿用双容器模板分别更新 API 和 Web。仅想试用本仓库源码的单容器时，可在单独目录按第 2 节验证。
2. **记录和备份。** 保留原 Compose 文件、`.env`、项目名、原镜像版本及摘要、网络、端口和挂载。先暂停自动更新和客户端写入，停止旧 API、Web 以及已安装的 Updater。把 API 的完整 `/data` 备份到数据目录以外，包含 `config.json`、SQLite、`users/` 和照片。群晖绑定目录可停机后用 File Station 复制，命名卷可按下例归档。将 `old_api` 设为实际的旧 API 容器名。容器此时应处于已停止状态。

   ```sh
   old_api=component-vault-api
   docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Type}} {{.Source}} {{.Name}}{{end}}{{end}}' "$old_api"
   backup_dir="$(mktemp -d "$PWD/cv-backup-XXXXXXXX")"
   old_image="$(docker inspect --format '{{.Image}}' "$old_api")"
   docker run --rm --volumes-from "$old_api:ro" -v "$backup_dir:/backup" \
     --entrypoint tar "$old_image" -C /data -czf /backup/data.tar.gz .
   tar -tzf "$backup_dir/data.tar.gz" > /dev/null
   ```

3. **在同一原项目配置新模板。** 普通项目用 `docker-compose.hub.yml`，需要网页更新的项目用 `docker-compose.hub-web-update.yml`。将 `COMPONENT_VAULT_IMAGE` 指向已核对的目标镜像。把原 API 的读写挂载给 `app:/data`，保留对外 Web/API 端口和生效的环境配置。命名卷要核对实际卷名，必要时在模板的顶层 `volumes.component_vault_data.name` 指定原名。使用 Updater 时，其 `/data` 也指向同一数据源并只读，同时保留原 `/state`、部署目录、项目名及 Docker socket 挂载。
4. **启动。** 在原项目目录中运行下列命令。将 `manifest` 改为上一步选用的文件，沿用原项目名。核对服务列表和数据卷，再启动。群晖 Container Manager 的「项目」请按下方[群晖项目构建步骤](#群晖项目构建)操作。独立容器用户见[群晖操作步骤](docker-manual.md#4-从旧版两个容器迁移)。

   ```sh
   manifest=docker-compose.hub.yml
   docker compose -f "$manifest" config --services
   docker compose -f "$manifest" config --volumes
   docker compose -f "$manifest" up -d --remove-orphans
   docker compose -f "$manifest" ps
   ```

5. **验收再恢复写入。** 用原端口打开 `/health` 和 Web 首页，核对 API 的版本与 revision。用原账号登录，抽查同一元件的总量、各库位、流水和照片。启用 Updater 的项目还应在「关于服务端」核对更新状态。若出现首次设置页、空库存或另一账号的数据，保持停写并核对 `/data` 挂载。
6. **需要回退时**，停下新应用，把停机备份解压到一个新的空目录或空卷，用原 Compose、原版本镜像和原端口启动，把旧 API 的 `/data` 映射到恢复副本。旧程序只读取与它匹配的备份。核对原账号、数量、库位和流水后再恢复客户端写入。迁移后的数据卷保留作排查；恢复备份会回到备份时点。

### 群晖项目构建

1. 在原项目目录替换 YAML。若通过 File Station 等方式从项目外部写入文件，在 Container Manager 的「项目」关闭并重新打开原项目，核对新 YAML 后再点「构建」。启用网页更新的项目应只定义 `app` 和 `updater`。
2. 如果 NAS 无法访问 Docker Hub，先核对固定标签镜像的 Registry 摘要、架构和归档校验值，再通过 Container Manager 的「映像 → 操作 → 导入 → 从文件添加 → 从本地设备」选择 TAR 归档。也可在 NAS 上执行 `docker load -i 镜像归档.tar`。让 YAML 或 `.env` 引用归档内的同一个固定标签，例如 `rafaelikaros/component_manager:0.8.0-dev.8`，再构建。后续网页在线更新仍需要 NAS 的 Docker daemon 能访问镜像仓库。
3. 若构建返回失败，但日志显示 `app` 和 `updater` 已启动，且旧 `api` 争用 8787，先核对旧 API 的完整 `/data` 备份。确认新 `app` 在原端口健康且库存正确，或确认旧服务已停止且停机备份已验证。在 Container Manager 的「容器」中按完整名称仅删除旧 `api`、`admin-web` 容器。保留宿主机绑定目录和数据卷。回到「项目」，确认仅剩 `app` 和已启用的 `updater`，再按第 5 步验收。

## 7. 更新单容器

先核对目标镜像布局为 `single`，再重建服务。

```sh
docker compose -f docker-compose.hub.yml pull
docker compose -f docker-compose.hub.yml up -d
```

若固定版本，只需调整 `.env` 中的 `COMPONENT_VAULT_IMAGE`。更新前建议备份完整 `/data`，更新后核对 `/health` 中的版本和提交号，并验证 Web 登录与客户端同步。
