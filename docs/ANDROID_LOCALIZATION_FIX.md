# Android 库存与报价语言切换修复

日期：2026-12-01。

## 行为

- 耗材与零件库存的搜索、筛选、编辑、导入、库存变动、详情、转移、删除和校验消息，以及 RFID 批量导入、仓库树维护，改用配对的中英文资源。
- 默认单位“件”、内置仓库根路径和默认库存流水原因按当前语言呈现。数据库中的稳定节点、标签协议标识、历史数据和自定义名称/备注不做迁移。
- 报价参数设置、计算、草稿、项目集、报价明细、导出和校验消息支持语言切换。PNG 的标题、参数、费用、单位和水印使用导出时的语言快照，后台渲染不依赖系统默认语言。英文长文本优先按单词换行。
- 兼容旧中文与英文 Shipping/Manual shipping 运费名称；明细和凭证合并展示运费，不重复累计。金额仍以 CNY 计价。
- 英文底部库存标签为 Component、Filament、Parts。Component 获得较宽的标签空间，字号按实际文字宽度适配；完整库存名称保留为无障碍描述。

## 验证

- 完整 Android Debug 测试：626 项，625 通过，1 项私有夹具测试跳过，0 失败。
- 最后调整英文 Shelf/Slot 按钮和声明默认资源语言后，重新运行 12 项新增语言/界面测试，全部通过。
- 覆盖 430 条迁移资源的中英文和格式参数；中英往返切换、耗材/零件导入、报价设置/已存明细、历史数量/单位、默认路径/原因、自定义中文保留、运费计费一致性及非法凭证错误语言。
- 320dp 宽、1.3 倍字体的六标签文本布局均无溢出；保存并检查库存编辑、底栏和中英文凭证渲染截图。
- Debug 和 Release 构建成功，Release vital lint 通过。Release APK 为未签名构建；Debug APK 可用于本地测试，包名为 com.componentvault.android。
- 普通 Debug Lint 仍有仓库既有问题：已有资源默认语言声明、相机 API opt-in、旧 Compose 配置读取和测试中的 ViewModel 构造。没有通过修改全局检查配置来隐藏这些问题。
- 未进行实体手机的语言切换、RFID 标签或系统文件选择器实测。

## 本地产物

- Debug：android-client/app/build/outputs/apk/debug/app-debug.apk
- 未签名 Release：android-client/app/build/outputs/apk/release/app-release-unsigned.apk
- 截图：android-client/app/build/reports/ui-screenshots/ 下的 filament-editor-en.png、parts-editor-en.png、navigation-en-320dp.png、quote-receipt-en.png 和 quote-receipt-zh-CN.png。

本次提交同时包含此前的 PACK 文件选择器修复及其回归测试。
