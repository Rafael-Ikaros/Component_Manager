# Architecture Notes

## 标签打印机 profile

Android 元件详情直接进入打印确认页，标签工具按模板进入画布编辑器。确认页、编辑器和纸张选择页共享草稿。首次选择设备时，
已识别的 M1 默认使用 `m1`，HM-A300E（含 `HM-A300-…` 蓝牙名称）默认使用 `cpcl-spp`。
Android dev 发行包和独立测试包可选 `supvan-t50-pro`，并为识别到的 T50 Pro 自动选择该协议。
其它设备在手动选择协议后才可发送。应用按蓝牙地址记住设备的协议、纸型和打印偏移。新设备的水平偏移为 −2.5 mm，垂直偏移为 0 mm。
队列v4保存 printerProfileId 和 mediaType（gap／continuous），v1–v3按M1解释；
有待处理项的队列锁定协议，恢复时继续使用原纸张、偏移和设计。全部处理完后，从元件详情提交新任务时原子替换队列。清除打印任务不修改库存。

共用纸张容器可容纳72 mm宽、300 mm高，机型边界单独验证：M1仍为20–48 mm、10–100 mm，
通用 CPCL 为 20–72 mm、10–300 mm。旧 HM 队列保留原 25–72 mm、10–300 mm 限制。用户在 Android 本机保存常用
纸张的名称、尺寸和纸型。队列保存实际使用的尺寸、旋转、偏移和设计快照。

公开 APK 通过经典蓝牙 RFCOMM 发送单张 CPCL `CG` 栅格，间隙纸作业包含 `FORM`。同一队列
核对期间保留连接，结束后关闭。完成发送或部分写入的 CPCL 作业由用户核对实物再继续。
旧 HM 队列在显式带汉印 SDK 的本地构建中可沿用原发送路径。机型支持和验收记录见[型号指南](hm-a300e.md)。

## 实际采购成本

采购成本与 description 中的商城参考价分开保存。三端组件新增 nullable TEXT
`inventory_unit_cost`，表示 CNY 当前库存加权平均单价；旧数据和未知成本为 null，
库存归零也清为 null。流水新增 `purchase_amount`（实际采购总额）与 `cost_amount`
（本次库存结转或估值金额），金额通过 JSON 字符串传输，不使用 SQLite REAL 或二进制浮点数。

每次库存操作在原短事务内同时更新数量、库位分配、成本、流水和同步队列。
均价按入库前数量乘均价加本次商品金额后除以新数量计算，内部最多16位小数、HALF_EVEN；
正常出库保持已存均价，转移不变。缺价采购使整体均价未知，显式0为赠品。
直接数量增加和正调整按现有均价估值，成本补录针对当前剩余库存，不改历史采购记录。
金额输入最多8位小数；仅展示时按所需位数格式化。详细统计范围见[成本说明](inventory-cost.md)。

同步仍使用 authoritative component snapshot 与 `base_updated_at` CAS，不重放到达的流水重算成本。
独立 `cost_protocol=1` 能力防止新客户端向旧服务端上传后被静默忽略。
旧客户端无成本字段的数量不变更新保留已有成本；对已有成本元件更改数量要求升级。
两端完整 Excel 备份导出 schemaVersion=2，兼容读取 v1 并将其成本设为未知。
BOM 成本来自本次只读预览的库存均价，不从参考报价或预设的旧价格回推。

## 可选网页更新服务

当前源码的单容器模板由一个 `app` 容器同时提供 API 与 Nginx 管理台，不再拆分 API/Web 业务容器。API 在容器内监听 `8787`，Web 在容器内监听 `80`；Compose 同时发布两个端口。浏览器仍使用配置的公开 API 地址，首次设置及业务数据保存在 `/data`。手动部署见[操作指南](docker-manual.md)。

当前默认镜像命令为 `all`，进程监管器同时启动 Uvicorn 与 Nginx，并在任一必要服务异常退出时停止容器，让 Docker 统一重启。`api`、`web` 角色仅保留给诊断和旧部署兼容；`web-*` 标签也只作为历史拆分部署的兼容入口。可选更新 worker 使用 `updater` 角色和独立辅助容器，不承载库存 API 或 Web 页面。

只有 updater 挂载 Docker socket、原部署目录和任务卷。更新时重建单一 `app`，保留 updater 运行以及应用 `/data`。升级部署结构见[部署教程](server-web-update.md#4-从旧版双容器项目迁移)。

网页更新是可选部署能力。首次启用时，将独立 updater 加入原 Compose 项目并共享原数据卷。完整模板从 Compose 取得项目名，管理员通过 `COMPONENT_VAULT_DEPLOY_DIR` 指定原项目目录。启用后由管理员选择渠道、确认并提交更新作业，版本检测仍是独立的只读操作。

没有配置 updater 时，管理台正常展示手动更新说明及教程，上方版本检查仍可使用；不要求用户授权 Docker 管理权限。旧 API 没有更新能力接口时采用相同的手动路径。Docker socket 的管理权限不限于指定 Compose 项目，程序只更新本项目是逻辑约束，不是宿主机权限隔离。

`docker-compose.hub-web-update.yml` 是网页更新的完整部署模板，包含单一 `app` 与辅助 `updater`。CI 检查它与普通 Hub 部署使用相同的 API/Web 端口和数据卷，并核对 updater 的独立任务卷和同路径目录挂载。已有项目迁移时沿用自定义端口、数据来源和网络。SQLite 路径由 API 镜像提供，MQTT 与目录的高级环境覆盖仅在需要时由部署显式传入。

- `server/app/admin/update_agent.py` 只为管理员代理固定 `UPDATER_URL` 的内部作业接口，沿用会话/CSRF；读取3秒、写入5秒超时。内部令牌自动原子创建，使用显式 `UPDATE_TOKEN_FILE` 或原数据库父目录，绝不返回浏览器，不修改账户密钥。
- 独立 `updater/app.py` 以单 worker 和 SQLite 持久化任务，按项目串行执行现有 Compose helper。`app` 重建不终止更新任务；updater 重启后将未完成作业重新排队。只保留最近100条终态记录，支持幂等请求和失败重试。
- 只有 updater 挂载 Docker socket，原部署目录以同绝对路径RW映射，API实际数据目录只读共享，任务另用持久卷。不克隆 HostConfig，不绕开原 Compose；仅替换 API 和已部署的 Web，不替换 updater 或其它应用。
- 在线任务固定要求 `app` 的 `io.componentvault.server-update=1` 能力标签，再检查版本/提交；拉取/校验失败发生在 `.env` 和容器变更前。开始重建后不承诺原子切换或数据库自动回滚；成功要求 API 目标健康与 Web 恢复。
- React 使用单一渠道选择，按作业轮询并在断线后重连；恢复和兼容边界见 [网页更新配置](server-web-update.md)。

## 服务端批量删除与 Docker 渠道

Docker 单独发布开发版时，手动工作流校验 `refs/tags/docker/vX.Y.Z-dev.N` 指向的源码，并将版本写入镜像。常规 `v*` 标签继续使用原发布链路。

- `POST /admin-api/components/bulk-delete` 使用认证账户的 SQLite、Web 写入开关和同一批次 request_id；每批 1–100 个唯一 ID 与版本。单个短事务复用单删墓碑、同步变更及 MQTT outbox，冲突/缺失全部回滚；数量、分配和历史流水保留，不硬删除业务行。
- 库存页通过显式多选模式进入当前页批量操作。窄屏使用底部导航、紧凑结果列表，以及独立的库存工具和详情对话框。详情关闭后回到原列表位置。概览、同步和 BOM 预设在窄屏展示列表，设置按功能分组。
- `POST /admin-api/about/check-update?channel=stable|dev` 默认 stable。stable 只接受正式版；dev 按语义版本比较有效正式/开发发布（不含草稿）。浏览器按 API 地址保存检测偏好，接口不拉镜像或操作宿主机。
- `docker-ci.yml` 按相关路径验证镜像与 Compose 单容器布局；`server-image.yml` 独立发布多架构镜像，接受 dev 和正式 tag。`release-from-changelog.yml` 在 sync/tag 后并行调用 Docker 与原生附件流程，不依赖机器人创建 tag 再触发工作流。Docker 凭据/失败不再阻断原生附件 job。
- Docker 发布按队列串行执行。先查询固定标签，并按摘要核对已有镜像的 `linux/amd64`、`linux/arm64` 和发布身份。只构建仓库明确返回缺失的固定标签，发布后回读完整镜像组合。启用渠道发布时，隔离 Compose 项目先验证 Web 更新及数据保留，再把对应的浮动标签指向已验证的镜像摘要。手动补发默认只补固定标签。
- 单容器 Hub Compose 默认以 `latest` 或 `COMPONENT_VAULT_DOCKER_CHANNEL=dev` 选择应用镜像，`COMPONENT_VAULT_IMAGE` 可固定镜像。新模板不再使用 `COMPONENT_VAULT_WEB_IMAGE`。部署助手通过 `app` 服务及 `io.componentvault.compose-layout=single` 标识选择单容器更新路径；历史 `api` + `admin-web` 模板仍使用兼容的 `web-*` 标签。部署助手复用原项目和 Compose 文件，保存 `.env` 后只重建 `app`。[部署指南](docker-quickstart.md)

应用品牌母版位于 `docs/design/branding/component-vault-logo-ikaros.png`。`tools/branding/generate_icons.py` 使用 Pillow 生成现有路径的派生资源；Android 使用应用自有 mipmap 与自适应前景/白色背景，Windows 的 EXE 与 `AppWindow` 共用多尺寸 `Assets/ComponentVault.ico`；Web 使用 `public` 下的 Logo 与 favicon。派生资源随客户端或 Web 构建发布，dev 不推动 Docker 正式标签。

> Android 的单元件标签与批量打印统一进入 `BluetoothLabelPrintScreen`。可编辑 `LabelDesign` 与元件 `ComponentLabelSeed` 分开保存，分别决定纸面布局和元件二维码身份。自由标签没有库存身份。预览、导出和打印共用纸面渲染器，M1 继续使用原有图像分帧和走纸协议。

## 客户端库存编辑与恢复

### 国内 EDA 资料与参考价格

- Android `EasyEdaCatalog` 与 Windows Catalog 模块按中文语言配置请求国内 `pro.lceda.cn/api/eda/product/search`；精确料号按国内返回的 `code` 字段匹配，关键词查询展示候选。英文才使用国际 LCSC 商品页及国际 EasyEDA 关键词查询，均不自动跨站回退或为中文缺价追加国际请求。不新增 Cookie、登录或浏览器会话依赖。
- 国内分类、型号、封装、图片、数据手册和明确参数来自真实公开响应；过滤设计内部属性。国内参考价取最小有效 `priceList.startNumber` 档对应的正 `price`，按国内官方前端人民币显示语义记录 CNY，保留适用数量、来源及本应用查询时间；接口没有报价更新时间，不声称实时或实际成本。
- 价格沿用元件 description 的五类可读行：`参考单价：`、`参考币种：`、`参考起订量：`、`价格来源：`、`价格查询时间：`。两端与服务端共用约定；更新替换旧价格行，缺价不清旧价。名称与 RCL 参数索引不拼入价格；数据库和同步 payload schema 不变。
- Web 库存资料检查复用 `EnrichmentJobs`。按账户扫描全部有效库存，中文查国内嘉立创 EDA，英文查国际 EasyEDA，按 C 料号或完整型号与品牌去重查询。型号回退要求唯一匹配，并核对可用的封装与电气参数，应用前单独确认。全选覆盖扫描任务的所有页面，应用时按 API 的每批 50 项上限提交，保留未完成条目的请求 ID 供重试。网络等待不持库存事务。
- 默认生成缺项差异，也可复查已有参数。支持按结果筛选，预览与应用每批最多 50 项。参数按选定字段合并，保留其他参数；价格缺值时保留原报价。写入沿用操作回执、版本检查与逐项短事务，保护名称、SKU、图片、备注、数量、库位、分配、实际成本和流水。普通账户仍不发 MQTT，账户删除取消任务。预览保存在服务进程内，重启后可重新扫描。

客户端按阶段拆分 Windows 库存导入/编辑/库位/保存链路，不更换 WinUI、SQLite 或服务端协议，也不宣称全部客户端已经完成模块化。

- `ViewModels/ComponentEditorViewModel.cs` 管理表单字段、库位选择、新建库位草稿、明确的商品来源及请求校验；准备或取消编辑不写数据库。
- `Views/Components/ComponentEditorDialog.cs` 管理表单控件和商城查询交互；`ComponentsView` 保留页面入口与确认操作。
- `Services/InventoryEditingService.cs` 判断保存/追加库存，SKU 查询来自数据库，不依赖筛选后的可见集合，也不解析说明文字判断导入来源。
- `Services/InventoryStore.cs` 保留原有调用接口，作为数据库、读写及同步持久化的门面，库存写入委托给 `Services/InventoryWrites/`：`InventoryComponentWriter` 管理元件保存和软删除；`InventoryLocationWriter` 管理库位；`InventoryStockWriter` 管理出入库和调拨；`InventoryBatchWriter` 管理批量入库和商城追加；`InventoryBomImportWriter` 管理 BOM 扣料和 Component Hub 导入。共享 SQL 辅助只负责时间戳、分配、库位引用和同步队列写入。
- 各写入操作保留原事务边界：编辑器新建库位与元件保存或追加库存、流水、同步队列处于同一事务；失败回滚，保持总库存及多库位分配语义。独立管理库位仍可独立保存。
- `ViewModels/InventoryViewModel.cs` 管理库存读取、搜索、分类/库位筛选、排序、选中项及详情摘要；`DashboardViewModel` 管理概览统计和低库存/最近流水；`MovementsViewModel` 管理流水、选择、相关记录和出入库提交。刷新前保存选择 ID，忽略控件重建列表时的临时空选择。`MainViewModel` 保留页面绑定入口和跨模块刷新，不再处理同步调度或直接生成各页面统计。
- `Services/SyncCoordinator.cs` 管理连接测试/手动同步的串行门控、自动同步防抖和界面状态。`InventorySyncService` 保留单次网络交换与账户校验顺序；`Services/SyncPersistence/` 分别管理设置/账户绑定、上传快照和结果事务。关闭窗口取消等待中的自动同步；新编辑只替换尚未开始的计划，不打断已开始的同步。
- `Views/Movements/MovementEntryDialog.cs` 只收集出入库/调拨草稿，库位显示名称、提交稳定 ID；页面调用 ViewModel 提交。原库存校验、事务和同步队列继续由库存写入层负责。
- `Services/InventoryDatabase.cs` 负责连接、原有 schema 初始化、迁移和迁移前备份；`Services/InventoryQueries.cs` 负责只读查询和实体映射，事务内部读取继续复用写入连接。未更改数据库路径、表结构、同步协议，也不维护第二套库存数据库。
- Windows `StorageLocationDisplay` 在读取后补充显示名称，Android 界面从共享库位列表解析名称；筛选、保存和同步仍使用稳定 ID。缺失历史名称时回退原值，不修改用户已有标识。同名 Windows 库位筛选项附带 ID 区分。
- Windows 删除库位只检查活动元件的正库存分配；已删除元件的历史分配、流水与同步删除标记继续保留。同步已删除元件的历史分配不会重新激活已删除库位。
- Windows 核心链路拆分已在 dev.14 收尾；功能页面与业务规则继续沿用现有实现，不代表全部客户端已重写。

### Android 功能模块边界

- `InventoryViewModel` 保留 UI 入口、协程生命周期、状态发布和保存后刷新顺序。`InventoryStateProjector` 负责筛选/列表/详情/概览投影；`MovementBatchCoordinator` 负责扫码队列、库存重载后的复核及数量/库位校验。同步和本地操作共用同一个状态重载入口。
- `ComponentSaveCoordinator` 负责导入查重、追加确认和失败重试，应用壳只处理页面与标签入口。`BomImportOperations` 负责文件解析与只读匹配预览，`InventoryBackupOperations` 负责文档 URI 读写；业务提交继续经 Repository。
- `InventoryRepository` 保留配置、读取和预览入口；`InventoryWriteService` 管理元件、库位、出入库、批量入库和转移事务，`InventoryImportCatalog` 管理识别、官方查询、学习映射与查询缓存。学习映射写入复用元件保存的同一个 SQLite 事务。
- `InventorySyncService` 管理网络交换、账户绑定、上传快照、拉取和队列确认；与保存同步配置共用配置锁。账户检查仍在上传前，拉取及队列确认同事务提交，随后保存游标。`InventoryPreferenceKeys` 集中共享键值，不改变已有设置文件或键名。
- Android 拉取按元件 ID 写入。相同 SKU 仍被另一条本地记录占用时回滚拉取，保留本地数据、待同步记录和游标。编辑器保存时核对打开表单时的版本，避免覆盖表单打开后发生的库存变动。
- Android 收到库存版本冲突后，在设置的同步页提供复核入口。预览读取服务端库存和库位，确认时再次核对服务端版本、本地待同步流水和库位。复核按元件处理，沿用库存事务和成本规则。原本地快照归档后，已核对的流水基于服务端库存重新计算，按原流水 ID 单独上传。正常同步继续使用原游标和服务端版本校验。
- 流水的来源/目标库位区分 JSON 空值与文本。同步事务仅修正不存在对应真实库位的历史 `null` 字符串引用，保留流水、库存和原时间；不新增 schema 迁移。
- Android 设置和库存内容消费外层安全区域后处理 IME inset；主导航切换清除输入焦点。库存的全部、低库存、分类、库位、排序共用单行横向滚动栏，直接下拉立即生效；不再提供重复的综合筛选按钮与面板。手机由主 Scaffold 管理紧凑底部导航和库存添加按钮，IME 实际遮住底部时隐藏两者，库存外部底边距同时归零，页面继续负责 imePadding；不改变 MainActivity 的全局窗口策略，侧边 rail 不受影响。
- Android 的「添加 / 导入」以半屏选择器覆盖库存列表，关闭后保留原列表状态。扫码或查询、批量入库和手工录入各有独立入口，项目用料和备份恢复也可从此进入。详情在首段显示总量、最低库存和各库位实存。出入库复核显示库位数量和总量变化，调拨同时列出来源和目标库位；入库复核区分零金额和未知成本。确认后由库存事务重新校验并写入。
- Android 的 BOM 批量出库和 Excel 恢复使用独立复核页。BOM 结果先显示待处理物料与成本摘要，返回设置保留文件和匹配草稿，出库回执显示在结果页顶部。概览和记录列表共用流水详情，调拨数量取实际移动量，净变化单独说明。标签工具提供模板、库位码、打印机和打印队列入口。发现未完成的队列时，模板入口提示先核对现有任务。
- Android 界面使用本地 VectorDrawable 呈现原型使用的 Lucide 线性图标。许可保存在 `android-client/app/src/main/res/raw/lucide_icon_license.txt`。
- 主 Tab 与设置分组内容使用 180ms 原生 Animatable 淡入，只组合当前页面；独立 SecondaryPageScaffold 额外上移 8dp，不在普通重组或 IME 变化时重播。原生时长缩放响应系统设置，不改系统配置。SaveableStateHolder 保留草稿和滚动状态。
- Android 添加菜单共用“添加元件”入口，扫码/商城查询表单提供手动填写操作，复用完整元件编辑器；不再暴露独立手动录入与 Component Hub 迁移菜单。旧迁移解析、已有文件和 Windows 路径未改动。
- 库存筛选、结果操作、多选区与元件行共用一个LazyColumn；键盘展开或短窗口时可把头部滚出以完整查看元件，不固定占满列表高度。搜索值仍来自原ViewModel，滚回顶部可继续调整筛选，不增加库存提交入口。
- 平板库存行和详情呈现独立在 `InventoryTabletParts.kt`，复用原左滑动作和业务回调；Expanded 窗口在扣除导航、页边距后的净宽达到836dp时显示420dp列表与详情，否则沿同一 Adaptive navigator 单窗格切换，Medium走独立详情路线。主界面及各主导航目的地使用 SaveableStateHolder 保留列表/设置上下文。设置净宽达到700dp时采用240dp分组导航及最大640dp表单，较窄时逐页进入；输入草稿与分组滚动使用 Compose 保存状态，不自动保存业务配置或触发同步。
- 编辑/出入库/立创导入共用 `AdaptiveFormSurface`：大屏 Dialog 在自身窗口消费系统栏与 IME inset，最大宽度760dp，顶部操作固定在可见区域，字段列表使用剩余高度；紧凑布局消费 Scaffold inset 后处理 IME。项目用料/迁移预览的说明、行和末尾操作共用一个 LazyColumn，标签纸张面板的确认按钮避让键盘。通用二级 Scaffold 不重复增加全局 IME padding。
- `InventoryWorkbookService` 管理备份预览、恢复和恢复失败时的图片清理；`BomReleaseCommitter` 和 `ComponentHubImporter` 管理各自提交。`InventorySqlOps` 使用调用方的事务。Android schema v7 新增本地 `inventory_replay_history`，记录复核前的元件和待同步流水快照。它随应用数据库保留，Excel 备份和服务端同步不传输这张表。

Android 导入页创建库位统一调用主 ViewModel，完成后刷新共享库存状态。完整编辑器在应用根节点使用同一组合位置，紧凑全屏与宽屏对话框切换不另建草稿状态。完整编辑器的文字、数量、库位以及导入来源使用 Compose 保存状态；待提交扫码批次通过 `SavedStateHandle` 保存用户输入，重建时重新读取当前库存，恢复到复核状态，不自动执行库存写入。取消或成功后清理草稿，提交失败保留供修正。已采纳的本地图片随编辑会话恢复；明确取消（包括系统返回）才删除会话新建图片，保存成功保留采用的图片。系统保存状态恢复不等同于长期草稿备份，不保证强制停止或设备重启恢复；提交期间中断应先核对记录，避免手动重复入库/出库。

自动化测试使用隔离数据库。实际界面验证只创建带测试标记的合成元件。编译、定向测试、CI 结果及对应验证范围见[历史验证记录](history/verification.md)。

## Topology

- `android-client/` is the Android Jetpack Compose client.
- `windows-client/` retains the discontinued WinUI 3 Windows desktop client as reference source. It no longer participates in CI, releases, or version synchronization; future Windows integration is planned in the pick-and-place host project.
- `admin-web/` is a separated React + `shadcn/ui` operations console.
- `client/` remains as a legacy Flutter reference only.
- `server/` is a FastAPI service for account-isolated self-hosted sync and
  inventory admin APIs, optional authenticated Web inventory writes, and MQTT
  configuration writes.
- Android, Windows, and server all use SQLite in the current architecture, and
  each runtime is implemented against live storage.

The released `0.7.9` image runs API and Web as two containers (`api` and `web`).
The current source image defaults to `all` and serves both ports in the `app` container.
Both layouts keep SQLite under `/data`. An optional Updater runs separately.
Use the release's own Compose template and check the target image layout before migrating.
See [upgrading an existing deployment](docker-quickstart.md#6-从旧版-apiweb-双容器迁移到单容器).

The API provides a separate, small `/setup` page on its own origin for first-run
configuration and authenticated operational logs. It does not replace the React
inventory console. An explicit `admin_web_url` / `ADMIN_WEB_URL` identifies the
actual browser console entry, independently of the CORS origin list. Setup offers
an enter-console action after saving, leaving time to copy the token; credentials
are never appended to the navigation URL. The authenticated Web Settings form
uses the same `/setup/config` endpoints, respects environment-controlled fields,
and updates its browser session after a token change. Without a configured console
URL, `/setup` remains a complete configuration entry.
Initialization persists Token, allowed origins and the Web
write switch to `config.json` beside SQLite. Non-empty environment overrides
remain authoritative. Configuration writes are atomic; initializing twice cannot
replace a configured server without its current token. Logs under `logs/` are
bounded and contain operational events, not request bodies or credentials.

## Account ownership

The original `DATABASE_PATH` remains the administrator inventory. Its account
registry and stable server identity resolve high-entropy user keys to separate
`users/<account-id>.db` files beside it. Authentication, not request input,
chooses a database. Components, active SKU uniqueness, locations, allocations,
movements, tombstones, revision cursors and operation receipts are therefore
isolated together. User key digests are stored; full keys are returned only on
creation or reset. Disabling an account retains its database.

`/auth/me` identifies the server, account and role. Setup, logs, account creation
and global MQTT settings require the administrator. The first iteration keeps
MQTT publishing for administrator inventory only; ordinary writes never enter
that publisher's outbox. Shared public catalog caches contain no private stock.
Authenticated Web CRUD uses the account database and the existing global Web
write switch. The Web shell uses identity to show role-appropriate settings.

Each native installation currently has one local inventory workspace. Before
sync, it verifies the remote identity against a persistent local binding. A
mismatch stops both push and pull without modifying stock or adopting the new
identity. Legacy previously-synced workspaces initially bind only to admin;
ordinary sync requires the matching `X-Component-Vault-Account-Id` header so old
clients cannot accidentally upload an existing workspace to a new user key.
This header is a client compatibility check, not an authentication credential.
See [account operations and recovery boundaries](accounts.md). Back up the entire
`/data`, including the account registry and `users/`; older releases without
account support cannot authenticate ordinary users after a downgrade.

Web language preference uses browser-local `component-vault.language` with
`system`, `zh-CN` or `en`. It is a personal display choice, independent of server
configuration and stock values. Separate Web/API origins store it independently.

## Android Client

Batch scanning acknowledges a capture only after the draft queue accepts it.
`ContinuousCaptureGate` uses monotonic time for a configurable 0.5–5 second
interval, while full packaging payloads remain deduplicated for the session and
the persisted draft. `BatchScannerSettingsStore` persists the interval and
independent sound/vibration preferences outside the inventory schema. Success
copy remains visible for at least 800ms; optional feedback hardware failures
cannot cancel an accepted receipt.

Both clients export label-printing XLSX independently of full inventory backup.
The export contains selected columns and active components only. QR cells carry
the established standard/JLC-compatible long payload and `cvl3` short payload as
Excel text, so leading zeros and delimiters survive third-party label import.
The default all-location export keeps one row per component and total quantity.
An explicit location selection projects the current allocation snapshot into one
row per component/location, using that location's quantity in both cells and QR
payloads. Legacy components without allocations fall back to their stored
location; an empty location is selectable as unassigned. Export is read-only and
captures the selected rows and columns before opening the destination picker.

Catalog requests are language-scoped: Chinese uses the domestic EasyEDA catalog,
while English uses international LCSC exact-SKU lookup and international EasyEDA
keyword search. Neither mode automatically falls back to the other region.
Android reads its saved app language; Windows uses its current UI culture.
Failures remain visible for retry or manual editing; no server, Cookie or OpenAPI
key is required. The retained domestic-mall adapter is not the normal Chinese
lookup path. See [catalog and reference prices](#国内-eda-资料与参考价格).

Android component labels, free-label templates, preview, export and Bluetooth
printing share `BluetoothLabelPrintScreen`; the independent preview/diagnostic
dialog is no longer a normal navigation destination. M1 uses a paired Classic
or dual-mode device and an RFCOMM SPP socket, verifying model and status before
printing. Bitmap blocks contain complete rows, at most 1024 raw bytes per block
(20 frames for 320×480), with literal-only LZO1X and M1 POLI headers, right
alignment and a single normal label feed. No vendor binary or JNI is used.
Older no-feed/short-feed trials are historical diagnostic evidence, not the
default user flow. Paper size, rotation and offsets are local raster options;
the app does not write firmware paper-type or calibration settings.
`M1ComponentLabelRenderer` creates a 203 dpi black-and-white raster shared by
preview, export, and Bluetooth printing. `LabelTextRenderer` measures each text
element using its selected font on the printer's dot grid. Text fits automatically
by default. An explicit point size stays fixed, and the confirmation page shows
an error if it cannot fit. Drafts and queues store optional font IDs and point
sizes. Older elements use automatic sizing and the default sans-serif font.
QR codes retain their existing payload, integer
module sizes, and quiet zones. Paper dimensions, rotation and offsets are local
rendering options.
Actual labels have no outer frame. Offsets translate the raster on the paper axes
without resizing QR modules; positive horizontal values move ink right. Physical
validation on one M1 / Android 15 / 40×60 mm gap stock confirmed scannable labels
and two automatic copies with consistent placement and no extra paper after a
device-specific +0.5 mm horizontal adjustment. Default offsets remain zero.
`LabelPrintController` serializes jobs through the same M1 single-label transport
with normal label feed. Each item stores a component snapshot and copy number;
printing does not change inventory. `LabelPrintQueueStore` uses an app-private
AtomicFile JSON checkpoint before sending; interrupted Sending items recover as
Uncertain. Failed or uncertain items require explicit review/retry/skip before
continuing, and clearing a job does not clear stock. The current queue can contain
at most 500 labels, with up to 99 copies per selected component. Only one current
job is retained. Queues do not sync to the server or appear in shared diagnostics.
Automatic advancement requires a processing notification and a clean model reply
without reported printer errors. This proves protocol readiness, not physical
label completion; missing readiness pauses for review. Leaving the foreground
stops the queue and closes the transport. Query reads separate known asynchronous
status frames and exact `dithering_finish\0` processing notifications from ordinary
model/status replies, preserving split frames across
query boundaries. Processing-event counts do not certify paper placement. Socket write
completion means sent/unconfirmed, not physical print completion. Interrupted
jobs are never automatically resent. M1 test printing retains a successful SPP
connection for the next explicit print in the foreground dialog, releasing it
on cancellation, error, leaving the screen or 60 seconds idle. Each print still
checks model/status; after sending it also queries the model before retaining
the connection. An inconclusive model reply is drained for 250 ms and retried once,
without replaying any print data. Continued uncertainty after completed writes is
sent/unconfirmed, not proof of disconnection; it releases the connection. Actual
I/O failures remain distinct. Classic SPP writes are split into at most 1024 bytes per write.
Reports retain partial stages and status codes, but exclude arbitrary device
names, addresses, serial numbers and raw replies; a model match is recorded only
as the fixed value M1. See [device test steps](printer-compatibility.md) and
[the APK-derived protocol evidence](m1-apk-analysis.md).

Android catalog cache keys include the selected source. A cached result does not
switch the language-specific region. Metadata cache round-trips description, parameters and
datasheet links. Changing app language clears only lookup entries; startup
removes legacy unscoped, malformed and expired entries from that same prefix.

Database initialization failures are displayed before normal inventory controls
are available. Initial inventory reload errors use the same recovery screen.
Retry keeps the original database; diagnostic copy includes exception classes
and relevant class/method/line references, excluding exception messages and file
paths. Automatic startup sync begins only after the initial inventory load.
Pre-upgrade snapshots copy the SQLite database and WAL/SHM under a write lock;
failure stops the upgrade. Result-returning PRAGMAs use `rawQuery`, not `execSQL`.

Both native clients expose a Settings feedback surface. Reports are authored
locally; diagnostic inclusion is opt-in and editable. A bounded process-local
event log accepts fixed event types and numeric fields, never raw barcode
payloads, credentials, inventory or arbitrary exception text. Reports can be
copied/exported; the system browser opens a fixed GitHub new-issue URL for login
and final submission. Long bodies use an explicit copy/paste path rather than
silent truncation. No GitHub token, OAuth secret or feedback server is required.
See [feedback and scan diagnostics](feedback-and-scan-diagnostics.md).

- Built with Jetpack Compose and Material 3. Appearance follows the system by
  default; light/dark overrides and Teal/Mist blue/Sand accents persist in
  appearance-only SharedPreferences. Changes update the theme and system bars
  without submitting sync or import drafts. Printed labels retain their own palette.
- Current implementation is a stable-mode local-first client backed by
  on-device SQLite and shared preferences.
- User-facing copy is routed through Android string resources, with a
  Chinese-first default UI, persisted app-language switching (`zh-CN` and
  `en`), and matching Simplified Chinese (`zh-CN`) resource coverage for the
  primary screens. Compose Preview uses injected `ComponentVaultStrings`
  sample bundles plus content-level preview composables so Preview rendering
  does not depend on Android Studio resolving the runtime `R.string` graph.
- Navigation centers on four adaptive top-level destinations: `Home`,
  `Inventory`, `Records`, and `Settings`. Home presents the summary. Settings
  groups its Appearance, import, language, sync, warehouse/data, feedback and
  updates entries around a read-only summary of the loaded local inventory.
  The printing shortcut opens the existing label tools. Compact settings sections
  hide the bottom tabs and return to the saved settings list; wider layouts keep
  the adaptive panes and rail. The sync section remains directly addressable.
  The compact inventory's docked Add / Import action opens the existing sheet
  with Add component, Batch inbound
  and Project materials. Batch inbound uses one local draft for package scans,
  C-code text or XLSX lists, and LCSC order XLS files. Add component includes lookup, scanning and manual entry;
  Project materials unifies BOM and manual picking. Data migration is not a
  separate Android menu item. Settings > Inventory
  and data owns location management and Excel backup/restore. These secondary
  routes consume system Back and return to their parent. Batch review uses a
  bounded LazyColumn with collapsible summaries and fixed confirmation actions;
  editor fields scroll independently inside their dialog. Current user workflows
  are documented in [README](../README.md); historical UI evidence is kept in
  [the early UI verification record](history/verification.md#早期界面验收2026-09-16).
- `SecondaryPageScaffold` provides shared app bars, insets and busy-aware Back
  handling for location management, backup, BOM and batch pages. The import
  chooser overlays the existing inventory route and dismisses back to it.
  Locations use a bounded list and separate create/edit dialogs. BOM configuration
  scrolls separately from its compact-summary, bounded-list preview stage.
- Testing a connection uses a transient URL/token and does not save preferences
  or reset the sync cursor. Sync actions require connection changes to be saved
  explicitly. The same rule applies to the Windows settings page.
- `Inventory` is the high-frequency workflow and uses dense search,
  filter, and list-first layouts on phones, plus persistent list-detail panes
  on larger widths. The current shell is built on official Material 3 adaptive
  primitives: `NavigationSuiteScaffold` for top-level navigation,
  window size classes for width handling, and
  `NavigableListDetailPaneScaffold` for Inventory list-detail behavior. The
  Inventory header treats search as the primary action through
  a filled text field, with results visible while typing and all five filters
  on a single horizontally scrollable row. Compact rows emphasize quantity,
  with a separate overflow target alongside swipe actions. Issued quantity and
  last update remain visible in detail. The detail uses a flat hierarchy and
  a two-column field grid where width and font scaling permit. Its actions call
  the existing movement editor; current inventory cost and catalog reference
  price are displayed separately. `SavedStateHandle` stores only filter values and
  selection ID, and the first loaded projection validates restored selection.
  Loading uses a separate list state so it cannot reset the saved scroll position.
  Compact detail and delete confirmation each use their own target ID.
  Inventory also includes quantity-first
  import flows for JLC copied mobile product text, package QR payloads,
  supplier packaging and reel label OCR, and generated warehouse labels.
  The same import screen accepts a camera photo or an image from the device.
  Reel OCR prioritizes explicit manufacturer part numbers, recognizes common
  spaced label formats, and shows alternatives when a label has multiple codes.
  Only the selected model goes to the existing catalog search. Exact model
  matches can enrich the draft after selection, while a catalog miss leaves
  the label details editable. The reel review compares recognized brand,
  package and passive specifications to catalog fields in equivalent units.
  Differences require a separate confirmation. Missing or unparseable values
  are shown as unverified. Printed pack quantity is a hint and the actual
  inbound quantity must be entered separately.
- Package QR scanning runs through an in-app CameraX surface backed by the
  bundled ML Kit Barcode Scanning API, so first use does not depend on Google
  Play services downloading an external scanner module.
- Supplier text recognition runs through an in-app CameraX surface backed by
  bundled ML Kit Chinese text recognition. The current Android flow asks
  the user to align packaging text, capture a photo with ImageCapture, build a
  structured OCR result with ordered text lines, and only then parse packaging
  fields into the quantity-first import confirmation form.
- Android OCR goes through a dedicated engine abstraction with local
  preference storage. `Auto` currently resolves to the bundled ML Kit engine,
  `ML Kit` forces the same offline recognizer explicitly. The unavailable
  `Paddle experimental` choice is hidden and old preferences fall back to Auto.
- Label generation is client-owned and stays schema-compatible: JLC-sourced
  items generate JLC-compatible QR payloads with app extension fields, while
  non-JLC items generate an app-specific warehouse QR payload. Both paths can
  be exported as PNG or PDF for physical bag, bin, or drawer labels. The
  current Android implementation uses three client-side label templates:
  `10x40mm QR`, `30x40mm QR`, and a pure text strip. The narrow label renders
  horizontally with the QR code on the right and emits a shorter
  lookup-first warehouse payload (`cvl3|sku|qty`) so dense small labels stay
  scan-friendly; legacy compact `cvl2` labels and app-generated
  JLC-compatible labels still round-trip. The `30x40mm` label uses a
  horizontal physical `40x30mm` page with the QR on the left, a centered
  package-plus-name stack on the right, and bottom-aligned metadata rows, and
  the pure text strip uses single-line fit-to-fill typography. Preview now
  respects each template's physical aspect ratio, exports use the resolved
  label dimensions directly, and a bounded two-zone renderer keeps dynamic
  field text out of the QR safe area. Movement import and label scan flows
  resolve the compact `10x40mm` payload locally by `sku` so no sync API or
  schema change is required for the shorter code path.
- `Movements` uses the same adaptive approach: compact history-first layouts on
  phones and split history/detail arrangements on larger widths. It also
  supports a scan-first workflow for warehouse labels and original JLC packaging QR codes:
  CameraX + bundled ML Kit barcode scanning returns raw QR content, the client
  resolves the label locally by parsed `sku`, without catalog lookup or automatic component creation. Original packaging quantity is not a stock-out instruction; the review starts at one unit. A successful match closes the
  scanner and opens a dedicated batch review page for `Inbound`, `Outbound`,
  or `Adjustment`, quantities and notes. Adding another scanned item requires
  an explicit action. Returning to history preserves the pending review;
  inventory changes only when the reviewed batch is confirmed. The scanner runs in a dedicated
  small-label mode with higher analysis resolution, ML Kit
  potential-barcode detection, zoom suggestions, and tap-to-focus to improve
  read rates on narrow printed labels.
- `Inventory` routes create flows through the Import and scan sheet; manual
  entry is part of Add component rather than a duplicate top-level option.
  Component create/import forms stay open on save failure, surface repository
  errors inline, and reselect the saved component after a successful local
  reload so compact detail flows do not lose context.
- `Home` is the summary landing surface and routes users into inventory or
  movement workflows. Transient action feedback uses a snackbar.
- `Settings` is organized as grouped sync forms and status blocks instead of
  large summary-card stacks, with local-only import defaults and an About
  section. On compact widths it uses a summary/list home plus full-screen
  section drill-down, and on larger widths it uses a persistent section list
  plus detail pane.
- The app writes locally first, queues changed entities, and optionally syncs
  to the FastAPI service.
- JLC import metadata, OCR-derived metadata, and label round-trip hints are
  mapped into existing component fields and appended to `description` so these
  workflows do not require sync API or schema changes.
- Android local storage also includes an `import_learning_mappings` SQLite
  table for device-only JLC import learning keyed by source SKU with MPN
  fallback reuse.
- JLC text and QR imports are seeded by parser output, then enriched by
  bundled offline recognition rules, device-only learned mappings, and finally
  optional direct LCSC public product metadata. The local rule
  pack also recognizes more vendor numbering schemes so package and
  category inference can come from model families instead of only raw
  keywords. Canonical component names stay blank until explicit source
  text, learned mappings, or public product metadata confirms them, so raw model codes
  are no longer written into the saved `name` field by fallback. Local parsing
  also treats supplier `vendor` fields as a `brand` fallback and rejects
  model-like tokens when persisting learned names. User edits in the import
  confirmation form remain authoritative.
- Android keeps a local cache for repeated public lookups. It can also request
  optional recognition assistance from the bound server via `/admin-api/part-lookup`.
- Android build verification completed successfully on `2026-05-08` on the
  current host machine after local SDK and JDK configuration. The current
  Android build baseline is AGP `8.10.1`, Gradle wrapper `8.11.1`, Java 17
  bytecode, SDK Build Tools `35.0.0`, Kotlin `2.0.21`, and Lifecycle `2.9.2`.
  The last full Android `assembleDebug` and `assembleRelease` verification on
  this host completed on `2026-05-16`. After the build-chain refresh,
  `.\android-client\gradlew.bat -p android-client help --no-daemon`
  completed successfully on `2026-05-17`; current local APK assembly is
  blocked on this host because the Android SDK directory is not writable, so
  AGP cannot auto-install `build-tools;35.0.0`. Kotlin and Compose source
  compilation are not the blocker in the current state.
  Preview-focused `Phone`, `Medium`, `Tablet`, `Locale`, `Theme`,
  `Accessibility`, `Shell`, and `Dialogs` surfaces are isolated under
  `ui/screen/preview/`.

## Versioning

- `docs/CHANGELOG.md` is the repository-wide version source.
- The local pre-commit hook validates version state; it does not consume
  `Unreleased` or generate a stable version automatically.
- On changelog pushes to the default branch, `release-from-changelog.yml` reads
  the latest concrete version heading via `tools/versioning/changelog_release.py`.
  A `-dev.N` suffix selects prerelease; a stable heading synchronizes Android
  and admin-web metadata to that exact version. Windows metadata is frozen and
  excluded from synchronization and version validation. Changes limited to
  `Unreleased` do not publish. Existing releases are skipped; a manual run can
  retry a failed build from its existing tag when no release was created.
- A concrete dev section with `<!-- release: android-only -->` publishes only
  the signed Android APK. Admin-web artifact builds and Docker image
  publication are skipped for that release.
- Android uses semver for `versionName` plus a monotonically increasing
  `versionCode`.
- Windows retains its historical package and assembly metadata without following
  subsequent repository versions.
- The release path is:
  `docs/CHANGELOG.md latest heading -> changelog_release.py -> stable metadata sync if needed -> version tag -> reusable release.yml build and GitHub Release publish`
- Dev tags (`vX.Y.Z-dev.N`) build the same `master` code as prereleases, injecting
  artifact version names and monotonically ordered Android version codes. They
  do not advance stable metadata or move stable Docker tags. The separate Docker
  workflow publishes the fixed version and advances `dev` after validation,
  with `web-dev` and `web-<version>` retained for compatible deployments. New releases
  contain no Windows build or attachment. See [release channels](runbook.md#stable-and-dev-publishing).
- CI explicitly includes branch pushes alongside pull requests. The reusable
  release workflow prioritizes supplied inputs because its event context comes
  from the caller; it must not require an event name of `workflow_call`.

## Windows Client

Maintenance, CI tests/builds, packaging, and release distribution stopped on
2026-11-25. Source and existing data remain available; future Windows functionality
is planned for the pick-and-place host project. The following describes the
retained historical implementation, not an actively maintained client.

- Built with WinUI 3 and Windows App SDK.
- Current implementation is a native desktop client backed by local SQLite in
  the user's local app data directory.
- User-facing copy is organized around Chinese-first WinUI pages while
  retaining Windows-native layout and interaction patterns.
- Historical releases use a self-contained unpackaged WinUI 3 ZIP; no MSIX
  signing or certificate installation is required. Windows build and window
  startup checks are no longer run in this repository's CI.
- Navigation uses `NavigationView` with `Home`, `Inventory`, `Records`, and
  `Project BOM` in the main list and one `Settings` footer destination.
- `Home` is the summary landing page. `Inventory` uses a dense desktop workspace
  with search, fixed filters, a continuous list, and a persistent inspector.
- `Movements` is organized as a history-first ledger with compact metrics and a
  right-side audit inspector.
- `Overview` is a summary surface with KPI blocks, low-stock watch entries,
  recent activity, and sync posture instead of acting as the primary edit page.
- `Settings` is organized as grouped sync forms plus diagnostics rather than
  mirrored summary cards. Native About pages identify the author as
  `Rafael-Ikaros`, show installed versions and GPLv3, and retain GitHub Release
  checks and platform download/fallback actions.
- The implemented behavior matches Android at the business level and follows
  Windows-native layout conventions.
- Windows Frame history retains the cached inventory page when entering batch
  inbound. Busy batch operations block Back and sidebar navigation; leaving an
  idle batch persists edits. Dashboard, movements and batch controls reflow at
  narrower window widths. Sync progress and result dialogs have an action guard.
- Startup diagnostics log fatal launch/runtime exceptions under
  `%LOCALAPPDATA%\ComponentVault\logs\startup.log` and surface the log path in
  a native Windows error dialog.
- Windows build verification completed successfully on `2026-05-09`, and the
  portable publish path was verified successfully on `2026-05-08`.

## Legacy Flutter Reference

- The old Flutter client preserves field naming, workflow intent, and prior UI
  exploration.
- It should be used only as a migration reference, not as the active client UI
  implementation target.

## Target Client Persistence

Native batch JLC inbound uses private atomic JSON drafts with stable package-row
IDs and exact trimmed-payload deduplication. Capture does not perform network
lookup. Existing active SKUs reuse local metadata; new SKUs use bounded serial
catalog lookup. A separate pending screen retains failed or incomplete rows.
Reviewed rows commit component totals, allocations, inbound movements, sync
queue entries and local row receipts in one SQLite transaction. Android uses
`batch_jlc_receipts` (database v5), Windows uses `batch_inbound_receipts`.
Receipts reconcile drafts after interrupted commits and prevent local replay.
Drafts and local receipt tables do not synchronize. New identified order movements
carry an optional `source_ref` in local SQLite and sync, with an account-local
unique index on the server (including deleted movements). The server rejects the
entire conflicting push rather than dropping a movement while accepting its
inventory snapshot. Excel backup schema 2 does not carry order sources. See the
[batch inbound contract](batch-jlc-inbound.md) and [sync protocol](integration-guide.md).

### components

- Primary inventory entity rendered by overview summaries and inventory lists.
- Active records must have unique `sku`.
- `quantity` and `min_stock` are constrained to non-negative values.

### stock_movements

- Immutable-style movement log for inbound, outbound, and adjustment events.
- Each row references a component by `component_id`.
- Movement writes are also responsible for updating the current component
  quantity.

### sync_queue

- Local-only queue of entities pending upload.
- Stores `entity_type`, `entity_id`, `entity_updated_at`, and `created_at`.
- Acknowledged only against the uploaded entity version, or when a remote
  update supersedes that version. New local edits made during network requests
  remain queued.

## Server

- FastAPI exposes a small token-protected sync API.
- FastAPI exposes token-protected inventory snapshots at `/admin-api/*` and
  MQTT configuration GET/POST at `/admin-api/mqtt/config`.
- The server exposes `GET /admin-api/part-lookup` as a token-protected
  hybrid recognition endpoint that applies bundled or refreshed rule packs
  first and then optionally merges public LCSC product-page metadata when
  `ENABLE_WEB_FALLBACK_RESOLVERS=true`.
- The server also exposes `GET /admin-api/recognition-rules/meta` and
  `POST /admin-api/recognition-rules/refresh` so operators can inspect or
  refresh the active rule pack without changing the sync schema.
- `GET /admin-api/lcsc/lookup` remains available as a token-protected direct
  compatibility lookup against international LCSC public pages, with in-memory
  response caching. This explicit request is independent of the automatic
  recognition fallback switch. All supplier catalog paths use public data.
- SQLite stores the administrator's original inventory and account registry.
  Each ordinary account uses a separate inventory database.
- Legacy incoming entities and location metadata use last-write-wins on `updated_at`;
  managed inventory uses a checked `base_updated_at` and a complete allocation snapshot.
- `GET /health` is public.
- `POST /auth/ping`, `POST /sync/push`, and `GET /sync/pull` require an account
  key. Sync resolves inventory from the authenticated account.
- Duplicate active `sku` values are rejected with a conflict response.
- CORS is enabled for the configured admin web origins.

## Server Admin Web

- `admin-web/` provides a separate `shadcn/ui` inventory console with
  administrator-only deployment and account settings.
- Pages cover:
  - dashboard metrics
  - searched and paginated active inventory
  - component details and optional inventory operations
  - recent stock movements
  - runtime and sync posture details
- Inventory reads `GET /admin-api/components` with bounded page/page-size,
  optional low-stock filtering, normalized term matching across inventory
  fields and the description, and deterministic
  `updated_at DESC, id ASC` ordering. `GET /admin-api/components/{id}` returns
  reliable component fields and location allocations. Both exclude deleted
  components; the original `/admin-api/inventory` overview remains unchanged.
- Inventory and sync pages emphasize low-stock watchlists and sync posture.
  With `WEB_INVENTORY_ENABLED=false` inventory stays read-only. When enabled,
  authenticated users can create locations and zero-stock components, edit
  metadata, and record inbound/outbound movements.
- The Web console exchanges an account key for an HttpOnly session Cookie.
  Mutating requests using that session require a CSRF token.
- Admin writes use `expected_updated_at` compare-and-swap and a persistent
  `admin_operation_receipts` row keyed by `request_id`. Receipt, component,
  allocation, movement, sync revision, and MQTT outbox changes share one short
  transaction. Exact retries return current entity state; reusing a request ID
  for different operation, target, or payload returns HTTP 409.
- It reflects live server SQLite content through dedicated `/admin-api/*`
  snapshot endpoints.
- Inventory query and page state live in the URL. A 401 clears the invalid
  local session, explains why login is required, and restores only an
  allowlisted internal Dashboard, Inventory, Sync or Settings path after token
  validation; inventory query parameters are retained.
- Desktop and narrow/mobile layouts expose the same operations with responsive
  forms, explicit pending/error states, and refreshed component versions after writes.

## Sync Flow

1. The user changes inventory on the client.
2. The client commits the change to local SQLite first.
3. The client appends the changed entity to `sync_queue`.
4. Manual sync or auto sync pushes queued entities to `/sync/push`.
5. The client then pulls remote changes from `/sync/pull`.
6. Remote rows overwrite older local rows by comparing `updated_at`.
7. Matching or older queue entries are cleared after the remote snapshot lands.

## Conflict Model

- Managed inventory uses optimistic `base_updated_at` checks; mismatches reject
  the entire push. Legacy records and location metadata retain UTC timestamp LWW.
- Soft deletes are synchronized as normal entity updates with `deleted = true`.
- Local validation prevents negative stock and duplicate active `sku`.
- Server validation repeats the critical uniqueness and schema checks.

## Entities

### Component

- `id`
- `sku`
- `name`
- `category`
- `package_name`
- `location`
- `description`
- `quantity`
- `min_stock`
- `updated_at`
- `deleted`

### Stock Movement

- `id`
- `component_id`
- `movement_type`
- `quantity`
- `reason`
- `note`
- `happened_at`
- `updated_at`
- `deleted`

## Settings Surface

The native clients persist these sync settings locally:

- `device_id`
- `server_base_url`
- `fallback_server_base_url` (Windows; optional)
- `api_token`
- `auto_sync_enabled`
- `last_synced_at`
- `last_sync_message`

The Android client also persists local-only app behavior settings:

- `default_import_location`
- `last_import_location`
- `default_import_min_stock`
- `remember_last_import_location`
- `sync_after_local_changes`
- `enable_local_auto_recognition`
- `prefer_aggressive_auto_recognition`
- `enable_local_import_learning`
- `enable_server_jlc_lookup`
- `ocr_engine_mode`
- `app_language`

## Cursor sync and direct catalog enrichment (2026-09-15)

The server adds `sync_revision` to each synchronized entity table and maintains
one global counter in `sync_state`. Startup migrates and backfills existing
rows in a transaction without deleting data. Existing orphan movement rows are
retained during migration; all newly opened connections enforce foreign keys.
Push acquires a write transaction before the LWW read/check/write and commits
both entity families and revision allocation atomically. Pull reads the counter
and both families within a single SQLite snapshot. Timestamps use parsed UTC
instants; client modification time is not the replication cursor.

Windows stores nullable `last_sync_cursor` in `sync_settings` in the same
transaction as applied data. Android stores `sync_cursor` in preferences after
its data transaction: interruption before cursor persistence may repeat a pull
but cannot skip unapplied data. Both clients start with a full pull, discard
cursors on server changes, and use full pulls with old servers lacking cursors.
A server switch while a request is pending prevents the old response from
applying. Restoring or replacing a database is outside the cursor's identity
boundary; reset clients to a full pull after such maintenance.

Windows automatic sync debounces startup/local edits and serializes execution
with manual sync. New edits can request one later run; failed requests do not
schedule an unbounded retry loop.

Android `LcscPublicCatalog` extracts exact-SKU Product JSON-LD from a fixed
HTTPS LCSC product URL; it does not execute page JavaScript. `LcscPublicLookup`
provides bounded per-importer caching/backoff, and `InventoryRepository` retains
successful metadata for seven days in its existing local cache. Local parser,
rules, and learned mappings remain usable offline. The public lookup preserves
user overrides and never copies offers,
prices, or supplier stock into the local stock model. Direct query preference
is independent of synchronization and defaults to enabled.

## Project BOM and component-hub migration (2026-09-15)

Android 与 Windows 的 BOM 入口采用文件识别、库存匹配、确认出库的顺序。
列映射默认折叠，异常时调整；选择器同时显示表头与源数据样例。嘉立创
`Comment` 仅作为行说明，`Supplier Part` 与 `Manufacturer Part` 分别用于料号和型号。
无料号、无型号的非空行保留独立源行身份，必须手选库存或显式跳过。
跳过集合属于当前预览状态，原始解析数据保留以便恢复；跳过行不进入聚合扣料计划。
最终出库继续使用原有库存事务与幂等标记；dev18 的预设交换另用独立账户表与接口，不改变库存协议。
可选项目预设以客户端本地 JSON 保存解析后的单套清单和匹配/跳过选择，支持删除。
重新使用时创建新批次并从当前数据库生成库存计划；预设不保存库存快照，dev18 起通过独立预设接口同步，详见下方“项目用料与 BOM 预设同步”。

Both native clients provide bounded CSV/XLSX readers, exact-SKU and
model/package matching, preview, explicit confirmation and transactional stock
depletion. Duplicate demands are aggregated by final component ID. Each commit
rechecks the previewed version and available quantity before writing any rows;
stock movements, components, pending sync queue entries and the release marker
commit together. Windows uses `bom_consumption_batches`; Android schema version
3 adds `bom_releases`. Both add `component_hub_imports` for local file-fingerprint
idempotency. Android SQLiteOpenHelper upgrades these tables without replacing
existing components or history.

Release and migration markers remain device-local. Inventory sync retains the
existing component and movement protocol; dev18 exchanges reusable BOM presets
through a separate account-scoped endpoint, without synchronizing a production
batch ledger. Managed snapshots reject conflicting concurrent writes rather than
merging offline decrements. A production batch should be released
on one device and synchronized before using another device for the same stock.

Migration accepts the upstream `{components: [...]}` backup envelope, maps
`productCode`, `stock`, `threshold`, `encapStandard`, category and location, and
preserves source metadata in descriptions. It generates fresh local IDs;
positive starting stock also receives an inbound movement. Duplicates block by
default or are explicitly skipped. Input files and existing components are not
overwritten. See [BOM and migration guide](bom-and-migration.md) for supported
columns, file limits, unavailable XLS support and migration scope.

Both clients use Chinese public catalog records, exact-SKU fallback Product JSON-LD,
and trusted image hosts for catalog
enrichment. Official classifications precede heuristic guesses; recognized
English paths have Chinese display mappings and the original category path is
retained. Images use the portable `商品图片：URL` description convention. Lazy
image lookup changes presentation caches only, never component stock snapshots.
Normal Android imports no longer call the server recognition endpoint; old
server routes remain for older clients. OCR captures ImageCapture photos with
sensor orientation; the unavailable Paddle choice is no longer exposed.

Movement quantities remain stored as magnitudes for inbound/outbound and signed
deltas for adjustments. UI `quantityChange` / `QuantityChange` derives the sign
from the movement type, fixing outbound history without rewriting stored data.
Transfers carry source and destination location IDs and have zero quantity change.

## Multi-location inventory and Excel exchange

The native databases add `storage_locations`, `component_allocations`, and a
component `base_updated_at`. Android upgrades to schema version 4; Windows uses
column/table migration guards. An upgrade backup is retained before migration.
Existing location strings become stable location IDs. Active SKU uniqueness is
unchanged. Allocation quantities are non-negative and sum to component quantity;
all writers (forms, movements, BOM, migration and pull) maintain this invariant.

Native location creation and editing are distinct operations: creation rejects
an existing primary key (including tombstones), while editing only renames an
active location. Each check and write shares a transaction; neither operation
replaces a location row or modifies allocations. Server admin creation already
rejects duplicate IDs. Sync continues to apply location metadata using LWW;
this local creation guard does not change the sync protocol or database schema.

The server stores the same allocation relation and an `inventory_managed` flag.
The wire protocol carries full allocations inside each component snapshot and
complete location metadata on pull. This prevents independent per-bin LWW writes
from violating component totals. New clients require `inventory_protocol=1`,
and server CAS checks reject stale inventory bases atomically. New local edits
during a sync retain their queue entry and use only the acknowledged base version.

Both clients share the five-sheet `component-vault` Excel schemaVersion=1 format,
plus a reader for LCSC_android_erp's distinct schemaVersion=1. Preview validates
data before a transaction imports new records; existing IDs/SKUs are not overwritten.
Own history is retained; foreign workbooks lacking history produce explicit initial
inventory movements. Local images can be embedded without network access during export.
See [storage and backup guide](storage-and-backup.md) and the exact shared columns
in [storage and backup contract](storage-and-backup.md).

## Inventory statistics and MQTT publication

Each native client runs a full-history SQLite aggregation of non-deleted
`outbound` magnitudes, grouped by component ID once per refresh. The recent
movement list's 200-row limit does not affect these totals. Donuts and detail
statistics use current quantity plus recorded outbound quantity as the
denominator, with zero-safe ratios and 64-bit totals. Adjustments change current
quantity but are not counted as outbound; missing pre-migration history is not
reconstructed. Android detail reuses the trusted product image cache at a larger
display size; Windows detail retains its existing product image.

The FastAPI lifespan owns an optional single MQTT publisher. Accepted component
upserts and their exact state snapshots enter `mqtt_outbox` within the same
`BEGIN IMMEDIATE` transaction. Stale LWW writes and rolled-back pushes produce
no messages. A background worker reads the oldest revision, publishes retained
QoS 1, then deletes only after PUBACK. Retries preserve event IDs; consumers
must tolerate duplicates. Broker I/O happens outside request handling and uses
separate SQLite connections. Client writes and sync payloads are unchanged.

`mqtt_state` tracks snapshot initialization and the destination identity
(host/port/TLS/prefix, excluding credentials). First enable, re-enable after a
disabled startup, or changing destination seeds current components including
tombstones. A destination change replaces pending old-destination events with
current snapshots. Existing broker retained messages are not removed.
The publisher supports one API process, not multiple Uvicorn workers.
The authenticated `/admin-api/mqtt/status` reports connection and queue state;
it does not expose credentials. The existing admin-web Settings page adds
publisher status and a connection form, without adding a route. GET/POST
`/admin-api/mqtt/config` read/save a single `mqtt_configuration` SQLite row.
Saved MQTT settings override environment defaults at the next process startup;
saving does not hot-swap the publisher. Configuration responses omit passwords
and report whether a restart is required. Optional inventory writes are
independently gated by `WEB_INVENTORY_ENABLED` and do not change MQTT settings.
See [MQTT](mqtt.md).

Native Settings / About use standalone GitHub Release parsers and anonymous
HTTP clients, independent of inventory sync and its bearer token. A device-local
update-channel preference defaults to Stable; Dev also considers prereleases.
Semantic version comparisons, channel filtering, bounded responses, timeouts and
repository-specific asset URL validation determine the update UI. Android uses
DownloadManager for user-initiated APK downloads, with one persisted task in
SharedPreferences and an app-specific download directory. The About pane resumes
progress display, cancellation, retry and explicit cleanup after recreation.
Installation uses a granted content URI and the Android system installer after
an explicit click; unknown-source permission is requested only at installation.
Completed upgrades clean the old task when the update pane is opened. Windows
retains browser ZIP downloads. No automatic version polling, silent installation
or inventory database changes are introduced.
See [application updates](app-updates.md) for platform-specific installation.

## Catalog-name compatibility and native connection routing

Catalog metadata keeps the model and official description separately. New imports
prefer the model for the editable component name; user-customized names are not
rewritten. `ComponentPayload.name` accepts 1–4000 characters so earlier imports
containing long descriptions can synchronize without truncation. SQLite stores
names as TEXT, so this API compatibility change needs no database rebuild.

Android stores an optional external URL in its existing preferences. Each sync
first probes the configured primary address with `/auth/ping`; when a distinct
fallback is present the primary connect/read timeout is 3 seconds. Only transport
failures trigger the external probe. HTTP authentication/validation and malformed
response errors remain visible. Once selected, the endpoint is fixed for that
push/pull cycle; a failure preserves the local queue. The next cycle retries the
primary. Routing does not modify the saved primary URL or reset the sync cursor.
Both addresses must refer to the same service/database. Windows follows the
same boundary: it probes primary first, falls back only for DNS, connection, or
timeout failures, fixes the endpoint for the complete push/pull run, and never
switches and replays a failed write. Its optional address is added to older
settings databases with an empty default, and sync status shows the endpoint used.

BOM automatic matching requires exact SKU when provided, otherwise exact model
and optional package. Ambiguous matches require selection. Android preserves raw
matching rows separately from aggregated commit rows; Windows retains selection
groups for original rows. Editing a match remains possible after several rows
have been assigned to the same inventory item. Stock validation and deductions
use aggregated quantities, preserving the existing transactional commit path.
Both clients let the user map SKU, model, package, quantity, name, and reference
source columns before preview. Missing results can be exported as UTF-8 CSV with
an Excel UTF-8 BOM; export is read-only and contains SKU, model, required,
available, missing quantity, and match status.

## 库存搜索、官方规格与构建诊断

Android、Windows 和 Web 库存检索覆盖名称、SKU、分类、封装、库位与描述（含品牌和
官方参数）。空格词采用 AND；归一大小写、常见型号分隔符、微单位及欧姆写法，保留小数点。
Web 在 SQLite 查询函数中执行过滤，总数与分页使用同一条件，不复制库存到额外搜索索引。
原生客户端新增导入的 R/C/L 名称使用短型号、官方主值和精度；完整官方资料仍保存在描述，
已有自定义名称不批量回填。旧库存摘要只读取已保存的官方字段，不推测型号编码对应的规格。

Docker API 将发布 tag 和 checkout revision 写入镜像内的构建元数据。`/health` 与 `/admin-api/about` 读取同一份值，重建容器时沿用的旧版本环境变量不会改变结果。
Web 在 Docker 和静态包构建时分别写入发布 tag 与 checkout revision。「关于服务端」并列显示加载的 Web 版本和当前连接的 API 版本。身份校验仍以 `/auth/me` 的服务器和账户 ID 为准。
Android 和 Windows 的连接测试执行协议与账户接口检查而不保存绑定；正式同步保留原绑定保护。


Android 与 Windows 的批量库位转移使用现有 allocations 和 transfer 流水，不增加库存 schema。
原生端在一个本地事务内先核对所有来源、目标、复核版本与数量，再写全部分配、流水及同步队列。
源库存不足或复核过期时不提交部分结果。Android 左滑直接展开入库、出库、转移、删除四个按钮；单按钮宽 48–56 dp，保留可见卡片主体。点卡片或右滑收起，不以完整滑动触发操作，多选时关闭滑动。入/出弹层通过 InventoryViewModel.recordMovement 复用本地事务及同步队列；转移复用单项 BatchTransferDialog 和原有事务。提交期间禁止重复点击，失败保留输入；删除沿用软删除并二次确认。
Android 以“选择”进入批量操作，转移表单滚动、复核提交固定可见；Windows 使用原生列表多选与上下文命令栏。

标签工具入口只选择起始模板，再交给已有编辑器。自由标签由独立数据与 LabelDesign 组成，
与库存 seed 二选一；没有为通用标签创建虚拟元件。队列恢复保留旧任务，中断项仍需人工核对。
编辑器以适屏画布为中心，选中元素后编辑内容；纸张、元素位置和元件选择使用按需面板。打印准备与队列属于同一编辑器，继续复用既有渲染和 M1 传输流程。

## 元件参数与名称分离（0.7.7-dev.3）

`/admin-api/lcsc/lookup` 与 `/admin-api/part-lookup` 新增可选 `description` 和 `parameters`（键值对象，缺失为空对象）。参数只取上游明确值；无参数时不从型号解码。默认展示名称使用品牌和型号，长商品说明进入 `description`。

Android 和 Windows 将官方参数保存在既有元件 `description` 的参数行中，保持现有同步和备份格式；无需新增数据库字段。客户端基本信息与 Web 详情解析中英参数行，检索覆盖原值、单位及常见字段别名。已有名称不批量改写，旧记录未保存过的参数仍需要重新联网查询。

## 旧库存参数维护工具

Web 库存页的 `SpecEnrichmentPanel` 使用 `/admin-api/components/spec-enrichment/*`，按已认证账户预览、启动、恢复、取消和重试参数补全。服务端 `EnrichmentJobs` 逐项从国际 LCSC 公开商品详情精确匹配 SKU，独立于自动识别回退开关。仅保存官方明确参数及描述，不改名称、数量、库位或流水。

查询不持有写事务；回写以 updated_at/SKU/删除状态复核，复用 `save_sync_payload_in_transaction` 和原有账户同步 revision，因此原生客户端可通过增量同步获取。任务进度为进程内状态，每账户只保留最近完成任务及活动任务，提供清除入口；重启不自动重跑，已完成资料持久化，其余由候选重新选择。完整行为和部署边界见[旧库存参数补全](parameter-enrichment.md)。

## 会话、设备与审计（0.7.7）

- 管理员库中的 `web_sessions` 保存随机会话令牌的摘要、对应账户/密钥摘要和 12 小时有效期。浏览器持有 HttpOnly、SameSite=Lax Cookie；HTTPS 时加 Secure。Web/API 需同站点，允许来源仍精确匹配。非只读 cookie 请求验证 CSRF；原生 Bearer 认证不变。
- 账户数据库新增 `sync_devices`、`sync_audit`、`sync_conflicts`、`sync_conflict_resolutions`、`sync_entity_sources`，启动时幂等迁移。登记从新版本开始；推送携带 device_id，拉取可附 `X-Component-Vault-Device-Id`。两端原生客户端已附此请求头。
- 成功写入和审计在短事务中提交；失败的 CAS 推送回滚后保存冲突快照及失败审计。legacy 旧版本/同时间戳异值被丢弃也留记录。没有共同基线的 LWW 不能完整检测所有并发覆盖，不把正常新版本覆盖伪造为冲突。
- 处理冲突接口只追加“保留服务端/已从客户端重新提交”的处理记录、账户、时间和备注，不盲目重放旧快照。需要实际修改时重新拉取、编辑、同步。
- 删除普通账户先撤销访问并取消该账户参数补全，待任务停止后删除其数据库与 SQLite sidecar，再删除注册记录和会话。失败保留停用状态可重试；管理员原库与其他用户数据不动。已有本地客户端副本不会远程删除。
- 「关于服务端」可检测更新。启用独立 updater 后，管理员也可提交更新任务。Docker socket 只挂载到选择启用的更新组件。
- Android 标签工具复用既有编辑器/队列；新增模板与选纸步骤，自定义尺寸遵循当前 M1 打印头范围。保存草稿的旋转不强制归零，只有新建纸张为 0°。记录页过滤是展示层行为，不修改流水或同步墓碑。

### Android 库存扫码测试

CI 在原有回归组前单独运行 `MovementLabelResolutionTest`、`QuantityStepperTest`、`ImportLearningPersistenceTest` 和 `ImportMappingPriorityTest`，
分别保存 `android-stock-scan-tests` 日志和测试报告。直接检查最多运行 10 分钟，
原有回归组最多 15 分钟，避免再次静默等待到 GitHub 的 6 小时任务上限。
直接检查成功、完整 CI 成功和实机验收分别报告，不互相替代。

## 0.7.8-dev.7 库存修复与导入

- Android / Windows 编辑元件时，主库位变更会在原有短事务中清零其他 allocations，并将 draft.quantity 写入目标 allocation；总量与各库位之和保持一致。显式部分转移语义不变，不新增 schema。
- Android 库位选择只显示 name，内部持久化 id；选择与创建分开，创建生成内部码且拒绝重复名称。无供应商 SKU 的编辑草稿保存前生成 CV-UUID，不改变已有 SKU。
- Android CategoryLearningStore 按官方完整分类路径保存用户修正，跨 SKU 复用；User/Learned 字段仍优先。清空学习记录同时清理该映射，不依品牌猜分类。
- 立创订单 BIFF .xls 使用 JExcelAPI 解析，提取 C 料号、品牌、型号、商品分类、封装、订购数量。配送费/汇总不入库。订单号与源 SKU 构成稳定 order- 回执键。Android 继续使用本地 batch_jlc_receipts，Android 和 Windows 另可通过已同步入库流水的来源键防重；不传输原始订单表，不构建采购履约账本。
- 手工照片复用 InventoryImageStore 的本地图片标记与 Excel 图片工作簿能力。父编辑器管理暂存图片生命周期，取消清理新图，成功保存保留引用；description 同步照片关联，图片二进制通过下文照片协议独立交换。
- Web DELETE /admin-api/components/{id} 复用账户数据库、Web 写入开关、版本检查和请求回执，在事务内保存删除墓碑；下次同步传播删除，流水保留。


## Android BOM 会话、采购提醒与库位标签

- `BomImportSession` 使用 Activity 的 ViewModel 生命周期保留旋转期间的文件字节、匹配决策、预览及提交 ID；大文件不放入 Bundle。显式离开提供保留本次进度或放弃，永久复用仍使用项目 BOM 预设；不保证强制停止或进程被系统回收后的临时进度恢复。
- `BomProcurementStore` 将本机项目的采购提醒写入 `filesDir/bom-procurement.json`；以项目来源和需求标识幂等保存。它不参与服务端同步、库存 Excel 备份或库存预占。标记仅为 `InTransit` 和 `ArrivedNeedsReview`，到货后由用户核对数量并清除提醒。
- 实际单件导入、追加和批量/订单导入事务成功后才检查采购提醒；跳过重复包装和失败入库不产生到货。匹配按精确 SKU，缺少 SKU 时要求精确型号和封装，避免模糊匹配误提醒。提醒保存失败不会将已成功的库存写入误报成失败。
- `LocationQrCodec` 使用独立 `cvl-loc1|` 格式，只携带编码后的本地稳定库位 ID，不携带服务端路径、密钥或查询地址。扫描后验证当前有效库位并设置筛选，不改变库存。元件码仍交原有元件解析器处理。
- 库位管理的打印操作直接打开原有自由二维码标签编辑器；元素选框只在编辑画布显示，不加到实际标签渲染。蓝牙传输和走纸协议保持不变。
- 库位筛选考虑正库存分配；库存为零时保留主库位归属供补货查询。加载库位时清理已失效的“上次导入库位”引用，保留用户配置的默认仓位。

## 项目用料与 BOM 预设同步

Android / Windows 将导入 BOM 与临时配套统一到“项目用料”，入口为“导入 BOM”“已保存预设”“手动选料”。Android 由 `BomImportScreen` / `BomImportSession` 承载，Windows 由 `BomView` 承载；独立 `KittingScreen` / `KittingView` 及导航入口移除。验证记录见 [当前工作](history/verification.md)。

导入行和手动行共用既有 BOM 模型、库存匹配、跳过状态、每套数量、预设保存和复核流程。手动行使用稳定需求 ID；修改或保存清单保留导入来源行、位号及既有预设 ID。两端使用下述预设内容格式、离线存储和同步接口；不支持地图或 PCB 文件输入。

原生客户端 `BomPresetStore` 使用 `{version:2,presets:[...]}` 原子文件，旧格式成功解码后先备份再迁移。公共 content `schema_version:1` 保留稳定预设/需求 ID、工作表与源行、每套用量、套数、人工选择和跳过项。`selection=null` 表示自动匹配，空字符串表示明确不匹配，非空字符串为库存 component ID。Android 合并源行与 Windows 独立源行转换时，按需求行用量计算一次，不能按 source_rows 再累加。

服务端为每个已认证账户数据库增加 `bom_presets` 表。独立 `POST /sync/bom-presets` 在原库存同步及身份绑定验证后执行，短事务按 ID 与 UTC updated_at 执行 last-write-wins（LWW），返回完整快照及墓碑；同时间服务器记录胜出。预设冲突不逐字段合并，也没有人工冲突合并界面。客户端保留请求发出后的本地编辑，等待下次同步。预设失败单独显示，不回滚已完成的库存交换；库存协议仍为 1。服务器健康和身份检查新增 `bom_preset_protocol:1` 能力字段。

`GET /admin-api/bom-presets` 仅返回当前账户，管理台 `/bom-presets` 只读。预设交换不会写库存数量、流水或库存 revision。账户数据删除沿用既有独立数据库清理。

统一项目用料在本地保留当前会话草稿，复用已有 BOM planner/原子提交器和 releaseId 去重。导入、加载预设、手动编辑和复核都不预占或扣减库存；明确确认时重新校验数量、版本和分配，再进行原子扣料。应用结束后的草稿持久恢复未实现。预设不包含图片，不改变现有 Excel 库存备份范围。


dev18 直接验收记录：真实 Windows 服务将共享预设发送到隔离 FastAPI，Android 手机同步并保留人工选择和跳过项，再由 Windows 拉取核对。手机明确确认一次仅扣减 6 和 2，重试没有额外扣减；Windows 删除预设后手机列表清空，库存仍为 14/18。Web 浏览器确认只读列表、详情、每套 3 × 2 = 6、明确未匹配、跳过及中英文切换。该记录覆盖本次路径，不代表全部设备或异常场景回归。

## dev19 元件照片与分项同步状态

照片沿用已有内容摘要标记及元件版本关联，库存 SQLite/schema 不迁移。原生库存同步完成后独立交换照片，BOM 预设仍为独立 phase；已成功阶段不回滚，失败阶段显示部分完成并由下一次同步重试。照片状态持久化成功项、计数与最近成功时间，中断后不能误报完成。

服务端 `app/photos.py` 从认证账户数据库推导引用，文件为 `<database_path>.photos/<key>`，不引入通用附件系统或外部存储。整文件临时写入+原子替换，网络 I/O 不占库存事务。原生客户端原图与下载缓存分离，展示和 Excel 通过同一解析入口读取二者；清缓存不删除原图，失效下载与临时文件可回收。Web `ComponentPhoto` 使用会话获取 Blob 并回收 Object URL，图片缺失、失败、重试均有明确状态。

使用与备份边界见[元件照片跨设备同步](photo-sync.md)。不支持照片人工冲突合并或离线 Web；供应商公开图片保持既有独立规则。


## dev20 同步运行状态与中断恢复

- Android 使用既有 SharedPreferences，Windows 使用数据库旁的 `sync-run-state.json` 记录同步任务状态、阶段、库存/BOM 的范围成功时间与已确认预设版本。它们是进度元数据，不改变库存 schema、服务器 API 或本地库存优先的方式。
- 应用启动只将遗留 Running 恢复为 Interrupted；普通状态读取不能把当前仍在执行的任务误报中断。取消使用该任务的取消令牌并终止当前网络请求；重试复用原幂等交换和现有队列，不回滚成功库存，也不自动重新出库。
- 库存提交在附件阶段前完成。库存 pending 来自本地队列，BOM pending 比较当前 ID/updated_at 与服务器已确认版本，照片按当前引用和原有 manifest 推导；请求期间的新本地改动保持待处理。旧服务器/账户/配置范围的完成时间不显示成当前配置成功。
- UI 摘要和设置复用同一状态来源，分别标明库存/BOM/照片最近完成时间。人工冲突合并、自动后台恢复和跨设备生产批次账本仍不在范围内。
- 库存偶尔为空尚无证实的源码根因；仅在数据发布和实际库存列表渲染时加入脱敏计数诊断，记录数目及筛选激活形状，不记录搜索词、元件、库位名或凭据。诊断沿用当前进程的有界反馈缓冲，复现后应在关闭应用前导出反馈。

## Windows 订单复核与资料更新边界（2026-10-28）

`BatchInboundReviewState` 独立处理订单资料身份、来源警告和草稿恢复。`BatchScanItem` 追加 `MetadataSku`、`SourceWarning`、`SourceWarningConfirmed` 可选状态；旧 JSON 草稿按已有资料和错误恢复，不清空用户草稿、不修改 SQLite schema。可编辑行修改 SKU 时清空旧名称/分类/封装/描述并撤销旧确认，查询只补齐资料，明确的人工确认才解除来源警告。

历史 Windows 测试项目 `ComponentVault.WinUI.CoreTests`、`Tests/JlcOrderImport`、`Tests/ReleaseNotesMarkdown` 保留供按需本地验证，已从 CI 和发布候选流程移除；生产项目仍排除 `Tests/**`。Markdown 根目录 `README.md` 链接按仓库根目录解析，既有 `dockerhub.md` 等文档链接保持 docs 语义。

Issue #25 已实现为 `server/app/admin/order_metadata.py` 与 Web 库存页 `OrderMetadataPanel`。预览使用 xlrd 读取 BIFF `.xls`；按精确 SKU 匹配认证账户库存，无原始文件持久化。应用接口仅接受分类、封装和参数字典，逐项短事务重读当前行、校验 `expected_updated_at`，复用现有幂等收据及同步写入。保留名称、数量、库位、分配、图片和未选备注；参数只替换选定键的中英文同义参数行。没有新增库存表或同步协议版本；原生客户端按现有增量同步取得修改，受管库存并发冲突语义不变。详见 [使用与边界](order-metadata-update.md)。

## 0.7.8 稳定收束

0.7.8 汇总 dev.1–24，并在两端启动时按本机更新通道检查一次，仅更高可用版本弹窗，失败或最新静默，复用现有下载流程。稳定发布更新 Docker 正式标签，API/Web 配套升级并保护整个数据目录。平板 BOM、标签、配套件工作区后续布局延期。完整范围与验收边界见 [0.7.8 正式说明](releases/0.7.8.md)。

## 库存恢复的一致性

分类与封装通过分组表示，实存跟随物理库位分配，调拨保留原起止库位。合并采纳元件版本时，其分配作为一个集合恢复；活动 SKU 与其他元件冲突时整批回滚。Android 切换已绑定的仓库后需复核传输目标。见[库存升级说明](typed-inventory-upgrade.md)与[定向传输](INVENTORY_DIRECTIONAL_SYNC.md)。
