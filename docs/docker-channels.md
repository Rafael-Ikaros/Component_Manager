# Docker 正式版与开发版切换

当前 `latest` 与 `dev` 镜像都以单容器方式部署：一个 `app` 服务同时运行 API 和 Web。`web-latest`、`web-dev` 及固定版本的 `web-*` 标签只为旧版双容器项目提供兼容，不用于新部署。

## 选择渠道

`.env` 中设置：

```dotenv
COMPONENT_VAULT_DOCKER_CHANNEL=latest
```

开发版设置为 `dev`。固定到指定版本时使用：

```dotenv
COMPONENT_VAULT_IMAGE=rafaelikaros/component_manager:0.7.11
```

固定镜像优先于渠道。新部署与更新都只需拉取、重建 `app`：

```sh
docker compose -f docker-compose.hub.yml pull app
docker compose -f docker-compose.hub.yml up -d app
```

## 部署切换助手

配置了网页更新器的 Compose 项目，可以通过管理台更新。也可以在部署主机使用 `tools/deployment/switch-channel.sh`。新单容器项目应包含 Compose 服务 `app`，并使用官方镜像与 `COMPONENT_VAULT_IMAGE` 变量。助手保留项目名、Compose 文件、端口和 `/data` 卷。

```sh
sh tools/deployment/switch-channel.sh --project-name component-vault --channel dev --dry-run
sh tools/deployment/switch-channel.sh --project-name component-vault --channel dev
```

助手也保留旧项目 `api` + `admin-web` 的迁移兼容，但新建项目请使用单容器模板。渠道切换前备份整个 `/data`。切换镜像不会自动回退数据库格式。

## 从旧版拆分部署迁移

备份数据，保留原 Compose 项目名及数据卷。先以不删除卷的方式停止旧项目：

```sh
docker compose -f 原模板.yml down
```

然后使用新 `docker-compose.hub.yml` 启动单一 `app` 服务。不要执行 `down -v`。验证 Web 登录、API `/health`、原库存与 Android 同步后，再清理旧容器对象。
