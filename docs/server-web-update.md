# 可选网页更新器

先[核对镜像布局](docker-quickstart.md#选择部署方式)。`unified` 使用[双容器项目的网页更新教程](https://github.com/Rafael-Ikaros/Component_Manager/blob/v0.7.9/docs/server-web-update.md)。以下步骤适用于 `single` 镜像。

开发渠道 `dev` 当前为 `0.8.0-dev.8`（`single`），正式渠道 `latest` 当前为 `0.7.9`（`unified`）。单容器主应用由**一个 `app` 容器**同时提供 API 和 Web。普通部署只需 `app`，可以通过 Docker Compose 手动更新或使用 Watchtower。网页触发更新属于可选功能，需要增加一个辅助 `updater` 容器。

Updater 不提供库存 API 或 Web 页面，只负责调用 Docker Compose 拉取镜像并重建 `app`。它需要 Docker socket，因此仅在确实需要网页一键更新且接受该权限时启用。

## 1. 准备部署文件

将 `docker-compose.hub-web-update.yml` 与 `.env` 放在同一目录。示例：

```dotenv
COMPOSE_PROJECT_NAME=component-vault
COMPONENT_VAULT_DEPLOY_DIR=/volume1/docker/component-vault
COMPONENT_VAULT_DOCKER_CHANNEL=dev
```

`COMPONENT_VAULT_DEPLOY_DIR` 必须是宿主机上的绝对路径，并与 Compose 文件所在目录一致。部署项目应使用固定且可复用的项目名。

## 2. 启动

```sh
docker compose -f docker-compose.hub-web-update.yml pull
docker compose -f docker-compose.hub-web-update.yml up -d
docker compose -f docker-compose.hub-web-update.yml ps
```

项目包含 `app` 与 `updater` 两个服务。`app` 映射 `8787:8787` 和 `8081:80`，数据卷挂载到 `/data`；`updater` 不发布宿主机端口，使用只读 `/data`、独立 `/state` 和 Docker socket。

## 3. 网页更新流程

管理员进入「设置 → 关于服务端」，检查更新并选择与现有布局匹配的目标版本。当前单容器项目请选择开发版。确认后 updater 会：

1. 检查 Compose 项目、配置文件和目标镜像；
2. 拉取单一应用镜像；
3. 验证镜像版本、提交号和网页更新能力；
4. 备份 `.env` 并更新镜像渠道；
5. 只重建 `app` 服务；
6. 检查 `app:8787/health` 与 `app:80/`，确认 API 和 Web 同时恢复。

Updater 自身会继续运行。需要更新 updater 程序时，在当前任务完成后重新拉取并重建 `updater` 服务。

## 4. 从旧版双容器项目迁移

先按[迁移与回退步骤](docker-quickstart.md#6-从旧版-apiweb-双容器迁移到单容器)核对目标布局和旧 API 挂载，停机备份 `/data`。在原 Compose 项目目录中，使用新的单容器模板替换旧模板，保留项目名、数据卷名称、宿主数据路径和环境变量。旧模板中的 `api` 与 `admin-web` 服务会由新模板中的 `app` 替代。执行：

```sh
docker compose -f 原模板.yml down
```

不要使用 `-v`。随后使用新模板：

```sh
docker compose -f docker-compose.hub-web-update.yml config
docker compose -f docker-compose.hub-web-update.yml pull
docker compose -f docker-compose.hub-web-update.yml up -d --remove-orphans
```

确认容器列表只有一个主应用 `app` 和一个辅助 `updater`。如果不需要网页更新功能，直接使用 `docker-compose.hub.yml`，不启动 updater。

保留原项目名是复用命名卷的关键。若项目名或卷名变化，需要显式将旧数据源挂载到新模板的 `component_vault_data`，切勿让服务自动创建空数据卷后直接开始写入。
