# 普通 Docker 容器部署

适用于已安装 Docker Engine 的 Linux 服务器，不要求安装 1Panel 或使用 Compose。先根据镜像布局选择容器数量。使用面板的管理员可参阅 [1Panel 部署](1panel-deployment.md)，使用 Compose 的管理员可参阅 [Compose 部署](docker-quickstart.md)。

本文命令在服务器的 Linux shell 中执行，需要当前用户有 Docker 操作权限；按本机配置使用 `sudo`。Docker 安装方法见 [Docker 官方文档](https://docs.docker.com/engine/install/)。

## 已发布双容器镜像

先[核对镜像布局](docker-quickstart.md#选择部署方式)。对 `unified` 镜像，首次安装可在 Linux 主机执行以下命令。开发渠道可把变量改为 `rafaelikaros/component_manager:dev`。

```sh
image=rafaelikaros/component_manager:latest
docker pull "$image"
sudo mkdir -p /opt/component-vault/data /opt/component-vault/backups
docker run -d --name component-vault-api --restart unless-stopped \
  -p 8787:8787 --mount type=bind,source=/opt/component-vault/data,target=/data "$image" api
docker run -d --name component-vault-web --restart unless-stopped \
  -p 8081:80 "$image" web
curl -fsS http://127.0.0.1:8787/health
curl -I http://127.0.0.1:8081/
```

按第 4 节配置账号和 Web 登录。升级这种部署时使用同一目标版本分别重建两个容器，保留 API 的数据挂载。以下单容器示例适用于检查结果为 `single` 的镜像。

## 1. 单容器镜像和访问地址

| 项目 | 本文示例 | 用途 |
| --- | --- | --- |
| 容器名称 | `component-vault` | 同时运行 API 与 Web |
| 数据目录 | `/opt/component-vault/data` | 挂载到容器 `/data`，必须可写 |
| API 端口 | `8787:8787` | 首次配置、账号登录、Android 同步 |
| Web 端口 | `8081:80` | 浏览器管理台 |

镜像 `rafaelikaros/component_manager:latest` 为上游正式渠道，`:dev` 为上游开发渠道；也可使用已经发布的固定版本标签。镜像提供 `linux/amd64` 和 `linux/arm64`，由 Docker 按宿主架构选择。旧 `web-*` 标签用于历史拆分部署，新安装只使用一个应用镜像。

**尚未发布的修复不会自动出现在渠道镜像中。** 如需验证当前源码中的仓库互通、照片等改动，请先按下方“从当前源码构建”生成镜像，或使用包含这些改动的已发布镜像；不要仅凭 `latest` 名称判断是否包含功能。

准备服务器 IP，例如 `192.168.1.10`。以下文档中的“服务器IP”均需替换为手机与电脑能够访问的地址。远程手机不能用 `127.0.0.1` 连接服务器。

## 2. 创建目录并启动

首次安装创建目录：

```sh
sudo mkdir -p /opt/component-vault/data /opt/component-vault/backups
```

拉取并启动正式渠道：

```sh
docker pull rafaelikaros/component_manager:latest
docker run -d \
  --name component-vault \
  --restart unless-stopped \
  -p 8787:8787 \
  -p 8081:80 \
  --mount type=bind,source=/opt/component-vault/data,target=/data \
  rafaelikaros/component_manager:latest
```

命令保留默认 Entrypoint 和默认 `all` 启动模式，不需要添加 `api` 或 `web` 参数。此部署不需要特权模式、host 网络或 Docker socket 挂载。

如果端口被占用，例如将 API 改成宿主机 `18787`、Web 改成宿主机 `18081`：

```text
-p 18787:8787
-p 18081:80
```

随后所有访问地址、首次配置和防火墙规则都使用新的宿主机端口。容器内部端口保持 `8787` 与 `80`。

首次安装不必设置环境变量，管理员账号和 Web 配置通过 `/setup` 保存到数据目录。已有部署如使用环境变量，重建时须保留；非空 `API_TOKEN`、`ADMIN_WEB_ORIGINS`、`ADMIN_WEB_URL`、`WEB_INVENTORY_ENABLED` 等覆盖对应的页面设置。不要将 `API_TOKEN` 填成 Docker Hub Token。

### 从当前源码构建

尚未检出源码时，在存放项目的目录执行：

```sh
git clone https://github.com/Rafael-Ikaros/Component_Manager.git
cd Component_Manager
docker build -t component-vault:local .
```

要构建本机尚未提交的修改，应在有这些修改的工作区构建；重新克隆只能得到已推送源码。将上面的 `docker run` 最后一行镜像替换为 `component-vault:local`，跳过 `docker pull`。后续更新本地镜像使用 `docker build`，而非拉取同名本地标签。

## 3. 检查容器

```sh
docker ps --filter name=component-vault
docker logs --tail 100 component-vault
docker inspect --format '{{.State.Health.Status}}' component-vault
curl -fsS http://127.0.0.1:8787/health
curl -I http://127.0.0.1:8081/
```

启动初期健康状态可能为 `starting`，就绪后应为 `healthy`。`/health` 返回版本及提交信息，Web 应返回页面。容器内 API 或 Web 进程异常退出时，应用容器会退出并按重启策略重新启动。

在宿主机防火墙和云服务器安全组中允许需要的客户端访问所选端口。首次设置先在可信网络中完成；对外提供服务时使用 HTTPS。不要开放整个数据目录。

## 4. 首次配置与网页登录

1. 浏览器访问 `http://服务器IP:8787/setup`。
2. 设置管理员用户名、至少 10 个字符的密码，使用页面按钮生成管理员 API Token 并保存。
3. Web 管理台实际地址填 `http://服务器IP:8081/`。
4. 允许的 Web 来源填 `http://服务器IP:8081`，不带路径或末尾斜杠。若同时通过 IP、主机名或域名访问，分别添加实际使用的来源；协议和端口也必须一致。
5. 需要在网页入库、出库、编辑或恢复备份时，开启 Web 库存写入。
6. 打开 `http://服务器IP:8081/`。登录页的 API 地址填写 `http://服务器IP:8787`，使用刚设置的管理员账号密码登录。

如果更改了宿主机 API 端口，登录页自动建议的 `8787` 也需手动修改。API 地址填写可访问的 API 根地址，不附加 `/setup`、`/sync` 或 `/inventory`。

## 5. 创建账号与连接 Android

管理员在“设置 → 账户与权限管理”创建普通账号，按实际需要分配查看、写入、删除、备份等权限。Android 使用该账号用户名和密码登录，获取本设备独立令牌。

Android 服务器地址为 `http://服务器IP:8787`，**不能填网页端口 `8081`**。填到 Web 端口可能出现 `405 Not Allowed` 或 HTML 响应。

包含仓库互通功能的版本默认关闭“账号仓库互通”，旧版首次升级也保持独立。管理员主动开启后，所有账号访问管理员的同一仓库，权限仍分别生效。模式切换保留原数据，不自动合并，详见[账号仓库互通](accounts.md#账号仓库互通)。

新服务端只有分类预设，三类库存和流水均为空。新 Android 的“推送库存”将本机库存发送到当前服务器仓库，“拉取库存”读取服务器库存；目标已有数据时选择合并、覆盖或取消。共享模式下覆盖会影响所有账号看到的库存，操作前核对目标。详见[库存推送与拉取](INVENTORY_DIRECTIONAL_SYNC.md)。

## 6. 备份与恢复

PACK 适合导出当前可访问的库存及被引用照片，不包含所有账号凭据和部署设置。迁移服务器或更新前应额外备份整个 `/data`，其中包含主数据库、`users/`、照片目录、`config.json` 和日志。

以下命令使用本文的目录。先暂停客户端写入，再停下拥有 `/data` 的容器。双容器部署使用 `component-vault-api`，单容器部署把下面变量改为 `component-vault`。

```sh
data_container=component-vault-api
docker stop "$data_container" && sudo tar -C /opt/component-vault \
  -czf "/opt/component-vault/backups/data-$(date +%Y%m%d-%H%M%S).tar.gz" data
docker start "$data_container"
```

备份失败时先检查错误，再决定是否继续更新。妥善保存归档，里面包含账号和服务凭据；同时记录当前镜像 ID、挂载和端口：

```sh
docker inspect --format '{{.Image}}' "$data_container"
docker inspect --format '{{json .Mounts}}' "$data_container"
docker port "$data_container"
```

恢复归档时，先停止应用容器，将归档解压到一个新的空目录，检查内容后，将容器的 `/data` 指向恢复出的 `data`，按原来的双容器或单容器步骤重新创建容器。例如：

```sh
sudo mkdir -p /opt/component-vault/restore-check
sudo tar -xzf /opt/component-vault/backups/替换为实际备份文件.tar.gz \
  -C /opt/component-vault/restore-check
```

此时数据路径为 `/opt/component-vault/restore-check/data`。保留原数据目录直到账号、库存、照片和同步均核对完成。不要将归档直接覆盖到运行中的数据库目录。

## 7. 更新与回退

先完成第 6 节的停机备份，记录更新前镜像 ID及原配置，再拉取目标镜像。双容器部署先拉取目标镜像并[核对布局](docker-quickstart.md#选择部署方式)。目标仍为 `unified` 时，按原配置停掉并移除 API、Web 两个容器，再用本页开头的两条 `docker run` 命令重建；原 API 的数据路径、端口和自定义设置要沿用。

下面的命令适用于已有的单容器部署，固定版本部署需替换为目标标签。

```sh
docker pull rafaelikaros/component_manager:latest
# 确认目标镜像支持双服务，再停止原容器
test "$(docker image inspect --format '{{index .Config.Labels "io.componentvault.image-layout"}}' rafaelikaros/component_manager:latest)" = single || exit 1
docker stop component-vault
docker rm component-vault
docker run -d \
  --name component-vault \
  --restart unless-stopped \
  -p 8787:8787 \
  -p 8081:80 \
  --mount type=bind,source=/opt/component-vault/data,target=/data \
  rafaelikaros/component_manager:latest
```

`docker rm` 此处只移除已停止的应用容器，宿主机数据目录保留。已有端口、网络和环境变量与示例不同时，须按原配置重建。仅拉取镜像或重启旧容器不会切换到新镜像。

更新后重复第 3 节检查，确认 `/health` 版本、Web 登录、账号、照片和 Android 同步正常。若出现首次设置页或空库存，先停止写入，检查是否挂错数据目录。

回退代码时使用已记录的旧镜像 ID或旧固定标签重建容器；若升级迁移了数据库结构，还需停止容器并恢复升级前的完整数据备份。只切换旧镜像不保证旧程序能读取新结构。

## 8. 常见问题

| 现象 | 处理 |
| --- | --- |
| Android 显示 405、返回 HTML 或不能同步 | 确认连接 API 的宿主机端口 `8787`，不是 Web 端口 `8081`。 |
| 手机连接 `127.0.0.1` 失败 | 换成服务器局域网 IP 或可达域名；手机的回环地址指向手机自身。 |
| 网页可打开但登录失败 | 从客户端检查 API `/health`；核对登录页 API 地址、CORS 来源、协议和防火墙。 |
| HTTPS 网页连接 HTTP API 被拦截 | 同时为 API 配置 HTTPS；参阅 [1Panel 的 HTTPS 配置](1panel-deployment.md#5-可选配置域名与-https)。 |
| Web 提示禁止写入或 403 | 检查 Web 库存写入开关及当前账号权限，二者均需允许对应操作。 |
| 网页设置保存后未生效 | 检查非空环境变量是否覆盖该字段，修改容器配置后重建。 |
| 照片在备份中缺失 | 从仍保留原图的 Android 设备重新推送，再导出 PACK；已经漏图的旧备份无法凭空恢复原图。 |
| 容器反复重启或不健康 | 查看 `docker logs`，检查 `/data` 可写、磁盘空间和镜像架构；不要用清空数据目录排障。 |

普通容器部署采用手动更新即可。网页一键更新、Watchtower 都是另行配置的可选功能，需 Docker 管理权限；参阅 [Compose 部署](docker-quickstart.md)和[网页更新](server-web-update.md)。
