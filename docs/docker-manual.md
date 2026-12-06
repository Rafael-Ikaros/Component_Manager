# 群晖 Container Manager 单容器部署

若映像详情中的默认命令为 `api`，请使用[群晖双容器图文教程](https://github.com/Rafael-Ikaros/Component_Manager/blob/v0.7.9/docs/docker-manual.md)。以下端口设置适用于默认命令为 `all`、布局为 `single` 的镜像。

其他环境见 [1Panel 面板部署](1panel-deployment.md)或[普通 Docker 容器部署](docker-standalone.md)。使用 Compose 见 [Compose 教程](docker-quickstart.md)。

单容器镜像将 API 和 Web 管理台合并在**一个应用容器**中。容器内部 API 监听 `8787`，Nginx Web 监听 `80`；默认宿主机映射为 `8787 → 8787` 与 `8081 → 80`。只需创建一个应用容器及一个 `/data` 数据挂载，不再创建单独的 Web 容器。

## 1. 下载镜像

在 Container Manager 的「映像」搜索：

```text
rafaelikaros/component_manager
```

选择开发渠道 `dev` 或固定标签 `0.8.0-dev.8`，它们当前使用同一个单容器镜像。正式渠道 `latest` 当前为 `0.7.9`，请按本页开头的双容器教程部署。`web-*` 标签为旧版拆分部署保留兼容。

## 2. 创建应用容器

1. 在 File Station 创建数据目录，例如 `/volume1/docker/component-vault/data`。升级用户应记录并沿用旧 API 原来挂载到 `/data` 的相同宿主目录。
2. 在「映像」选择下载的 `component_manager` 镜像，点击「运行」。容器名称可设为 `component-vault`，开启自动重新启动。
3. 在「高级设置 → 端口设置」添加两条 TCP 映射：

   | 本地端口 | 容器端口 |
   | --- | --- |
   | `8787` | `8787` |
   | `8081` | `80` |

   本地端口可根据 NAS 实际空闲端口调整，容器端口保持固定。
4. 在「存储空间设置」添加数据目录，装载路径填写 `/data`，权限设置为读取/写入。
5. 网络使用 bridge 即可。Entrypoint 保留镜像默认值，「命令」留空。镜像默认命令 `all` 会同时启动 API 和 Web。
6. 完成向导并启动容器。

启动后检查：

- `http://NAS地址:8787/health` 应返回健康状态。
- `http://NAS地址:8081/` 应显示 Component Vault Web 登录页。
- `/data` 挂载必须保持可写。

## 3. 初始化服务端

访问 `http://NAS地址:8787/setup`，设置管理员用户名、密码并生成 API Token。启用 Web 管理台时，管理台地址和允许来源填写浏览器实际访问的地址，例如：

```text
http://NAS地址:8081/
http://NAS地址:8081
```

随后访问 `http://NAS地址:8081/`，使用账号密码登录。Android 仍填写 `http://NAS地址:8787` 作为服务器地址。

## 4. 从旧版两个容器迁移

1. 在映像详情确认目标默认命令为 `all`。记录旧 API 的数据挂载、两个端口和镜像版本。
2. 暂停更新及客户端写入，停止旧 API 与 Web 容器。用 File Station 把旧 API 的完整数据目录复制到独立的备份目录，核对数据库、配置、用户目录和照片文件。使用 Docker 命名卷的项目见[停机归档与回退](docker-quickstart.md#6-从旧版-apiweb-双容器迁移到单容器)。
3. 删除旧 API 与 Web 容器本体。删除操作中不要选择删除数据卷或宿主数据目录。
4. 按第 2 节创建一个新容器，挂载旧 API 容器原先使用的同一个 `/data` 目录，并映射两个端口。
5. 启动后验证 `/health`、Web 登录、账户列表、库存数量、BOM 预设和 Android 同步。

不要把旧 Web 容器的数据目录当作新的 `/data`。所有持久化业务数据均沿用旧 API 的数据挂载。

## 5. 更新单容器

在「映像」拉取目标标签，然后停止当前 `component-vault` 容器，用新映像重新创建同名容器。保留：

- 原宿主机端口映射；
- 原 `/data` 宿主目录或卷；
- 原有网络和必要环境变量；
- 默认 Entrypoint，默认命令留空。

启动后访问 `/health` 核对 `version` 与 `revision`，再验证 Web 页面和 Android 同步。不要仅重启旧容器来应用新镜像。

## 6. 排障

| 现象 | 检查 |
| --- | --- |
| 容器启动后退出 | 查看容器日志；确认 API 与 Nginx 两个进程均成功启动。任意一个服务异常退出时，容器会退出以便被 Docker 重启。 |
| 8787 可访问但 8081 不通 | 检查第二条端口映射是否为本地 `8081` 到容器 `80`，并检查 NAS 防火墙。 |
| Web 可打开但 API 登录失败 | 检查 `/health`、`ADMIN_WEB_ORIGINS` 和首次设置页中的 Web 来源。默认 Web 来源应包含实际浏览器地址及端口。 |
| 更新后显示空库存 | 停止写入，确认新容器挂载了旧 API 的原 `/data` 路径。 |
| 端口冲突 | 只更改本地端口，容器端口保持 API `8787`、Web `80`。 |

截图或日志反馈前请遮盖 API Token、密码、Cookie 及账户信息。
