<p align="center">
  <img src="docs/design/branding/component-vault-logo-ikaros.png" width="180" alt="Ikaros 元件仓库徽章" />
</p>

<h1 align="center">Component Vault</h1>
<p align="center"><strong>元件有处可放，项目有料可用。</strong></p>
<p align="center">面向电子爱好者的元器件库存管理 · Android · 离线可用 · 可选自托管 Web 与同步</p>

<p align="center">
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/releases/latest"><img src="https://img.shields.io/github/v/release/Rafael-Ikaros/Component_Manager?label=Stable&amp;color=0d9488&amp;labelColor=102d3b" alt="最新正式版" /></a>
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/releases"><img src="https://img.shields.io/github/v/release/Rafael-Ikaros/Component_Manager?include_prereleases&amp;label=Dev&amp;color=3b82f6&amp;labelColor=102d3b" alt="最新版本，含预发布" /></a>
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/actions/workflows/ci.yml"><img src="https://github.com/Rafael-Ikaros/Component_Manager/actions/workflows/ci.yml/badge.svg?branch=master" alt="客户端与服务端 CI 状态" /></a>
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/actions/workflows/docker-ci.yml"><img src="https://github.com/Rafael-Ikaros/Component_Manager/actions/workflows/docker-ci.yml/badge.svg?branch=master" alt="Docker 构建检查状态" /></a>
  <a href="LICENSE.txt"><img src="https://img.shields.io/github/license/Rafael-Ikaros/Component_Manager?color=64748b&amp;labelColor=102d3b" alt="GPL-3.0 许可证" /></a>
</p>

<p align="center">
  <a href="#开始使用">开始使用</a> ·
  <a href="#能做什么">功能介绍</a> ·
  <a href="docs/README.md">使用文档</a> ·
  <a href="docs/CHANGELOG.md">更新日志</a> ·
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/issues">问题反馈</a>
</p>

<p align="center">
  <a href="https://github.com/Rafael-Ikaros/Component_Manager/releases/latest/download/component-vault-android-release.apk"><img src="docs/design/readme/download-android.svg" width="250" height="84" alt="下载 Android 正式版 APK" /></a>
  <a href="docs/docker-manual.md"><img src="docs/design/readme/deploy-docker.svg" width="250" height="84" alt="查看群晖界面部署图文教程" /></a>
</p>

---

Component Vault 把包装袋里的元件整理成可查找的库存：扫描入库、记录存放位置，
需要组装时导入 BOM 或逐项选料，复核后再出库。
Android 将数据保存在本机 SQLite，**不用部署服务器，也可以完整管理本地库存**。
需要多设备使用时，再连接自己的服务端。

> [!NOTE]
> 上方下载按钮提供 Android 正式版。正式版范围与升级须知见[发布说明](docs/CHANGELOG.md#079---2026-11-27)，开发版见 [GitHub Releases](https://github.com/Rafael-Ikaros/Component_Manager/releases)。
> 部分开发版仅提供 Android APK。
>
> **Windows 独立客户端已停止维护。** 自 2026-11-25 起不再构建、更新或发布 Windows 安装包，版本工具也不再改写其版本号。源码和[历史版本附件](https://github.com/Rafael-Ikaros/Component_Manager/releases)保留，后续 Windows 功能计划集成到贴片机上位机项目。

## 能做什么

| 扫描与整理 | 查找与使用 |
| --- | --- |
| **嘉立创扫码入库**：扫描包装、输入 C 料号或关键词查询；支持连续采集和订单 Excel 批量入库。 | **型号与参数检索**：组合搜索品牌、型号片段、阻值、容量、封装等信息。 |
| **多库位与分类树**：一个元件可存放在多个库位，支持入库、出库、部分及批量转移；按立创导向分类和封装自动分组，支持自定义分类与人工修正。 | **项目用料**：Android 保留原有 BOM 流程；Web 支持导入、匹配、缺料预览、保存预设和确认出库。 |
| **三类库存**：电子元器件、3D 打印耗材（品牌、材料、颜色、克数）和零散物品（自定义区域树），均支持库存流水和跨设备同步。 | **标签与备份**：Android 保留 Excel 备份和旧 Excel 导入，新增账户级 PACK 备份、合并导入和完整恢复；Web 同样支持 PACK。 |

### 扫描入库，保留你熟悉的型号

中文查询使用**国内嘉立创 EDA**，英文使用国际来源，不要求 Cookie，不自动跨区回退。
Android 可在「添加元件」拍摄或选择料盘标签照片。应用在本机读取型号，
再按完整型号查询目录。标签与目录的品牌、封装或参数有差异时，需核对差异后确认回填。
入库前请填写实际数量和库位。
名称保留品牌和型号，阻值、容量、电感量、精度、耐压等放在独立参数信息中，并参与搜索。
参考价格会注明币种、采购数量档和查询时间，不代表实际购入成本。

Android `0.8.0-dev` 开发版的库存列表用紧凑行突出数量和低库存，「全部、低库存、分类、库位、封装、排序」可在同一行横向滑动。
手机上从列表底部的「添加 / 导入」进入原有导入菜单。详情集中展示照片、数量与规格，可直接打开入库、出库或调拨表单；实际库存成本与商城参考价分开显示。
设置首页显示本地元件数、连接配置及更新通道。「外观」分设主题与强调色选择页，修改后立即生效。
Android 底栏提供概览、库存、记录和设置。库存页内可切换元件、耗材与零件。元件的「添加 / 导入」提供扫码或查询、批量入库和手工录入。项目用料可从概览或库存右上角的菜单打开，备份恢复在设置中。元件详情显示各库位实存数量，可直接出入库、转移、编辑照片和预览标签。出入库与转移先复核库位和变动前后的数量，确认后才提交。
批量入库可按待处理状态补录，核对页显示已选数量和采购金额。项目用料先显示可出库、缺料、未匹配和跳过数，确认前可核对每个库位的扣减量。Excel 恢复会先展示新增与跳过的记录。
「标签与打印」提供带示例的标签模板、库位二维码、打印机选择和打印队列。常用元件标签可从详情页直接进入打印确认。
「仓库与数据」保留服务端连接、库位和备份入口，也可打开原有标签与打印工具。

Web 管理台在手机上使用底部导航。新增「多类型库存」页面管理分类树、3D 耗材、零散物品、分类迁移和 PACK；「BOM 配料」页面支持网页导入与出库。库存列表优先显示名称、料号、库位和数量，点整行查看详情。「多选」可批量删除当前页选中的元件，
删除会同步到同账户设备并保留历史流水。「库存工具」下的[库存资料检查](docs/parameter-enrichment.md)
可扫描当前账户、复核目录差异并跨页全选可更新资料。应用前可以逐字段取消，厂商型号匹配须单独确认。数量、库位、名称和用户备注保持原值。

### 项目用料，确认后才扣库存

**导入 BOM／手动选料 → 匹配库存 → 核对数量与库位 → 确认出库。**

同一清单可以混合导入行和手动选料，也可保存为预设供下次使用。
导入、预览、保存和同步预设均不会扣库存；只有明确确认出库才提交。
操作步骤与替代候选条件见[项目用料指南](docs/bom-and-migration.md)。

实际购买价格与商城参考价分别记录。入库可填写单价或商品总金额，项目用料按当前库存加权平均价
估算单套与整批材料成本；历史无价库存明确显示未知，不当作零成本。首版使用人民币商品金额，
不含运费、PCB 和加工费，详见[购买价格与材料成本](docs/inventory-cost.md)。

### 离线使用，按需连接自己的服务端

每台原生客户端先保存本地修改，再按需同步。含仓库互通功能的版本默认让各账号共用仓库，管理员可关闭互通以启用独立存储，
可管理用户、设备、同步审计和冲突记录；Web 库存写入由管理员决定是否开启。
MQTT 可把管理员库存状态发布给 Home Assistant 或看板。
跨设备离线库存变更不会无条件自动合并。支持订单来源协议的 Android、Windows 和服务端可按同账户的立创订单号与源料号防重；历史无来源流水无法自动识别。详见[同步边界](docs/architecture.md)。
Android 遇到两条不同元件记录共用同一 SKU 时会提示核对，保留本地库存和同步进度。
同一元件在两端同时发生出入库时，Android 可在「设置 → 服务器连接 → 复核同步冲突」查看服务端库存。核对数量和库位并确认后，才会重新应用所列出入库。

## 开始使用

### 只在本机管理库存

1. 下载上方 Android APK 并安装。
2. 从库存的“导入与扫码”添加元件，选择已有库位或创建库位。
3. 按需使用项目用料、标签和备份。同步可以暂不配置。

正式版适合日常使用；希望提前体验新功能，可选择[开发版](https://github.com/Rafael-Ikaros/Component_Manager/releases)。
Android 客户端在「设置 → 关于与更新 → 应用更新」选择更新渠道（旧版为「关于」）。安装和保留数据更新见[应用更新指南](docs/app-updates.md)。

### 让手机与网页共用库存

可按使用环境选择 [1Panel 面板编排](docs/1panel-deployment.md)、[普通 Docker 容器](docs/docker-standalone.md)、[Docker Compose](docs/docker-quickstart.md)，或使用[群晖 Container Manager](docs/docker-manual.md)。普通应用容器无需 Docker socket 或特权模式。
管理员账号、密码和 API Token 在 `/setup` 初始化，MQTT 在管理台设置。
镜像的 `io.componentvault.image-layout` 标签决定部署方式。`unified` 使用同一镜像分别启动 `api` 和 `web` 两个容器，`single` 才能在一个容器中同时提供两个端口。Android 连接 API 的 8787 端口，浏览器访问 Web 的 8081 端口。[按镜像选择模板](docs/docker-quickstart.md#选择部署方式)
首次访问 `http://服务器IP:8787/setup` 完成管理员初始化，再从 Web 管理台创建普通账户。含仓库互通功能的版本默认使用独立仓库，管理员可在账户管理中开启共享；切换保留原数据，详见[账号仓库互通](docs/accounts.md#账号仓库互通)。尚未发布的源码功能不会自动出现在渠道镜像中，部署当前工作区可按[源码构建步骤](docs/docker-standalone.md#从当前源码构建)操作。

Android 已绑定的仓库切换后，先复核再传输。PACK 合并按元件身份和版本处理库位分配，分类整理保留实物位置。详情见[库存推送与拉取](docs/INVENTORY_DIRECTIONAL_SYNC.md)和[库存升级与恢复](docs/typed-inventory-upgrade.md)。

> [!NOTE]
> **网页一键更新是可选项。** 更新时沿用原 API 的 `/data` 映射。由旧项目迁移见[升级与回退步骤](docs/docker-quickstart.md#6-从旧版-apiweb-双容器迁移到单容器)。需要在网页触发更新时，再按[群晖 Compose 与 Updater 图文教程](docs/server-web-update.md)增加独立的辅助 Updater 容器；Updater 不承载 API 或 Web，并需要 Docker 管理权限。

若更新后仍显示旧版本，可直连 API 的 `/health`，再核对管理台的 API 地址和运行中容器的映像 ID。[版本核对与排障](docs/docker-manual.md#6-排障)

普通部署默认不会自动安装新镜像。可选的网页 Updater 由管理员确认后执行；
定时跟随当前渠道可选 [Watchtower](docs/docker-quickstart.md#4-watchtower-自动拉取)，它同样需要 Docker 管理访问。同一服务只使用一种更新方式。

## 找到你需要的指南

| 任务 | 文档 |
| --- | --- |
| 在 1Panel 创建编排、配置域名与 HTTPS | [1Panel 部署](docs/1panel-deployment.md) |
| 在普通 Linux 服务器直接运行 Docker 容器 | [Docker 单容器部署](docs/docker-standalone.md) |
| 连续扫码、C 编码清单、立创商城订单导入 | [批量入库](docs/batch-jlc-inbound.md) |
| BOM、预设与配料 | [项目用料](docs/bom-and-migration.md) |
| 采购金额、库存均价与 PCBA 材料成本 | [购买价格与材料成本](docs/inventory-cost.md) |
| 库位、转移、Excel 备份和标签 Excel | [库存与备份](docs/storage-and-backup.md) |
| 三类库存、分类树、PACK 备份恢复和迁移 | [多类型库存升级说明](docs/typed-inventory-upgrade.md) |
| 元件快捷打印、标签编辑、纸张预设与设备校准 | [标签打印](docs/m1-printing-feature-matrix.md) |
| 打印机支持范围、蓝牙协议与实测结果 | [打印机兼容性](docs/printer-compatibility.md) |
| 照片、账户和服务端接入 | [完整文档导航](docs/README.md) |

## 开发与参与

| 模块 | 技术 |
| --- | --- |
| [Android](android-client/) | Kotlin · Jetpack Compose · Material 3 |
| [Windows 历史源码](windows-client/) | C# · WinUI 3 · SQLite；停止维护，不再参与 CI 或发布 |
| [管理 Web](admin-web/) | React · Vite · shadcn/ui |
| [服务端](server/) | Python · FastAPI · 按账户隔离的 SQLite |

[架构说明](docs/architecture.md) · [接口契约](docs/integration-guide.md) · [构建与发布](docs/runbook.md) · [验证记录](docs/history/verification.md)

Docker 开发镜像可独立于 Android 发布。CI 复用已验证的固定版本，通过 Compose 网页更新验证后再推进对应渠道。[镜像发布指南](docs/dockerhub.md)

反馈问题请提供应用／容器版本、复现步骤和实际报错。应用内反馈可选择附加诊断摘要；
不要提交账户密钥或完整私人数据库。开发中的功能先发布 dev，验证后再决定正式发布。

本项目使用 [GPL-3.0 许可证](LICENSE.txt)。

<p align="center">由 <a href="https://github.com/Rafael-Ikaros">Rafael-Ikaros</a> 维护 · Ikaros 与你的元件仓库</p>
