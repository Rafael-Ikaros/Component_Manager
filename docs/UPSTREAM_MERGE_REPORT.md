# 上游回归合并报告（2026-12-01）

## 合并基线

- 当前分支：`master`；合并前提交：`449e5d5c36fe72867658922602a68a39ed6e85a1`。
- 上游：`https://github.com/Rafael-Ikaros/Component_Manager.git` 的 `master`。
- 本次抓取的上游提交：`9ddc18b6613e05413b28bc9f6fbea32440fe0328`（0.8.0-dev.7）。
- 共同祖先：`87e58e0a573eed4a3ed1460864857bfd280ee2f5`；合并前本地独有 53 个提交，上游独有 29 个提交。
- 备份分支：`backup/pre-upstream-merge-20261201-449e5d5`。
- 使用普通双亲 merge，保留双方提交历史；本次没有重写既有提交，也没有推送远程。

## 合并结果

- 纳入上游外观主题／强调色偏好、设置分层路由、库存列表和详情、批量入库、BOM 复核、标签打印、反馈、更新与备份恢复页面，以及相关资源和测试。
- 保留本地元件／耗材／零件三类库存、仓库分类树、分类和封装组合筛选、独立耗材卷及余量、RFID 批量导入与去重、报价项目与 PNG 收据、本机 PACK、账户登录及类型化同步。
- 上游变更范围主要为 Android 和文档；服务端、Web、单容器部署与 Windows 历史实现保持本地功能。
- 设置的仓库树管理新增“存放库位”入口，接入上游可搜索的物理库位管理、标签和删除确认流程。
- 默认／上次导入库位与分类树分开保留：未选库位时按种类和封装自动分配；单项和批量导入明确选择库位时保留所选存放位置，并继续维护种类／封装分类。旧草稿的缓存库位不会自动成为显式选择。
- 恢复仓库树筛选缓存刷新，避免新版刷新路径导致种类／封装筛选失效。保留耗材和零件流水，不将它们按已删除元件过滤。
- 新流水布局保留耗材的小数数量和单位；修复重复导入提示的格式参数与多语言说明。未选库位的重复料号追加使用当前自动匹配位置／已有主库位，仍需用户确认。
- 升级前快照保留数据库和 WAL，在独占事务内复制；不复制可重建的 SHM 索引，避免 Windows 锁定共享内存页导致快照失败。

## 包名和安装迁移

- Android `applicationId` 恢复为上游的 `com.componentvault.android`；源码 namespace 相同。
- 发布工作流的包名断言同步修改；T50 隔离测试包仍为 `com.componentvault.android.supvantest`。
- 合并当时曾保留分支更新来源。后续已按上游要求统一为 `Rafael-Ikaros/Component_Manager` 与 `component-vault-android-release.apk`；当前发布参数以源码和发布文档为准。
- 覆盖已有上游应用还需相同签名和兼容的 versionCode。旧 `com.bh2vsq.componentmanager` 私有数据不会由 Android 自动迁移；先导出 PACK，保留原应用，导入并核对成功后再决定是否卸载。
- 具体步骤见 [应用更新](app-updates.md) 与 [Android 发布](android-release-github-actions.md)。

## 验证

- 服务端：`server/.venv/Scripts/python.exe -m pytest -q`，221 项通过。
- Web：`npm test`，33 项通过；`npm run build`，TypeScript 和 Vite 生产构建通过。
- 版本工具：17 项 unittest 通过；`sync_version.py --validate` 通过。
- 更新器：16 项执行，15 项通过、1 项按环境跳过。
- 容器监督器：2 项通过。
- Android APK：Debug 构建通过；使用 SDK `aapt dump badging` 核实包名为 `com.componentvault.android`。最终全量回归执行 612 项，611 项通过、0 失败、1 项因未提供 `LCSC_ORDER_SAMPLE` 私有订单样本跳过；122 个测试类全部完成。定向 40 项回归也全部通过。
- Android Release：`assembleRelease` 与 `lintVitalRelease` 通过，生成未签名 Release APK；未使用发布密钥。
- Android 日志：最终全量 `.tmp/android-accepted-regression.log`；测试 XML 与 HTML 位于 `android-client/app/build/test-results/testDebugUnitTest/` 和 `android-client/app/build/reports/tests/testDebugUnitTest/`。
- Android 截图：已检查设置、六入口导航和窄屏库存截图；完整截图在 `android-client/app/build/reports/ui-screenshots/`。

## 验证边界

- Docker 引擎未运行（找不到 docker_engine 命名管道），容器镜像启动／兼容入口测试无法执行；没有更改本机 Docker 服务状态。
- 相机、NFC 实体标签、蓝牙打印、签名覆盖安装和真实设备数据迁移仍需设备验收。自动化测试和构建不能证明所有硬件与生产部署场景均正常。
- 未使用发布私钥、未发布 APK、未推送远程。
