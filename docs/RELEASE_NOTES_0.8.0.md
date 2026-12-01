# Component Manager 0.8.0

基于 `master` 基线 `5e472cf833a78047168072c8acdd37c33f1304f2`。

## 本版本更新

1. **旧版元件库导入**：导入时按元件种类和封装自动确保二级封装库位，写入元件分类关联、库存分配和入库记录；原始位置保留在流水备注中。
2. **仓库树管理**：父分类选择器按树结构和 `sort_order` 展示，并使用缩进表达层级；仓库树行移除“根仓库/元件种类/元件封装”等副标题，重命名与删除合并到“编辑”入口。
3. **耗材库存卡片**：改为紧凑自适应色卡，展示颜色名称与当前余量百分比；短按编辑，长按打开库存变动/编辑菜单。
4. **渐变色耗材**：支持 2–16 个 HEX 色标，支持增加/移除色标，列表、详情和库存变动窗口统一显示渐变预览。
5. **零件照片和交互**：复用元件编辑器的系统相机/照片选择及本地照片存储；零件卡片改为缩略图、名称/分类/编号和右侧数量布局；短按编辑，长按可库存变动、转移分类、编辑或删除。
6. **元件封装筛选**：封装选项按封装名称全局去重，可与元件分类筛选组合使用。
7. **typed 库存搜索筛选**：耗材和零件页增加搜索框及分类筛选。
8. **低库存预警**：耗材增加最低余量（g），零件继续使用最低库存数量；两类库存均纳入首页低库存关注列表。
9. **统一库存流水**：耗材和零件的入库、出库、余量调整和分类转移记录并入库存变化记录；本地变更完成后刷新首页和流水视图。

## 数据与兼容性

- Android SQLite 数据库版本提升到 16；已有安装会补齐 `filament_inventory.color_stops_json` 和 `filament_inventory.min_stock_g`，无需清空数据。
- 服务端 typed inventory schema / migration 同步增加渐变色和耗材最低库存字段。
- 兼容旧客户端推送：旧版本客户端未发送新增耗材字段时，服务端保留已有渐变色和最低库存值。
- 零件本地照片标识继续使用内容哈希；照片同步扫描范围扩展至 `misc_inventory.image_url`。

## 验证情况

- `git diff --check`：通过。
- `python -m compileall -q server/app server/tests`：通过。
- `PYTHONPATH=server python -m pytest -q server/tests/test_warehouse_tree.py`：7 项通过。
- Pydantic schema/draft：渐变色、最低库存、本地照片标识及非法渐变输入检查通过。
- `server/tests/test_typed_inventory.py`：未能收集测试，当前执行环境缺少 `xlrd`（`ModuleNotFoundError`）。
- Android Gradle 编译：未能进入 Kotlin 编译阶段，Gradle Wrapper 需要下载 Gradle 8.11.1，但执行环境无法访问 `services.gradle.org`。因此此版本仍需在可联网的 Android/Gradle 环境执行单元测试和 `assembleDebug`。
