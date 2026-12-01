# Android 客户端

本目录是 Jetpack Compose / Material 3 原生客户端。库存先保存到本机 SQLite，
离线可用；服务端同步是可选项。完整能力和操作见[使用指南](../docs/README.md)。

## 功能与代码入口

应用提供首页、库存、记录、设置四个主入口。发布 APK 需要 Android 9（API 28）或更新版本，安装与覆盖更新见[应用更新](../docs/app-updates.md)。库存中的“导入与扫码”包含添加元件、
批量入库和项目用料。批量入库支持连续扫码、C 编码清单和立创商城订单。添加元件时可以扫描包装二维码、手工录入，或用照片识别料盘标签并核对厂商型号。标签模板、预览、编辑及打印共用编辑器。
中文目录查询使用国内嘉立创 EDA，英文使用国际来源，不依赖识别服务器或 OpenAPI 密钥。

`app/src/main/java/com/componentvault/android/` 下的 UI、数据和同步按功能分工。
当前职责见[Android 模块边界](../docs/architecture.md#android-功能模块边界)，
照片和 BOM 预设通过独立阶段同步；打印队列、采购提醒等本机状态不等同于共享库存。

## 构建

安装 Android SDK 和符合项目要求的 JDK，配置 `ANDROID_HOME` / `ANDROID_SDK_ROOT`，
或复制 `local.properties.example` 为 `local.properties` 并填写本机 `sdk.dir`。
插件、SDK 和 Kotlin 版本以构建文件为准，不提交开发者机器的绝对路径。

在仓库根目录执行：

```powershell
.\android-client\gradlew.bat -p android-client assembleDebug --no-daemon
.\android-client\gradlew.bat -p android-client assembleRelease --no-daemon
```

Windows 也可使用 `scripts/android-gradle.ps1`。安装包名（`applicationId`）和源码 `namespace` 均为上游的 `com.componentvault.android`。

Release 默认启用 R8 代码和资源裁剪；Debug 保留调试能力。离线 OCR/扫码模型仍随包提供。
发布工作流使用 `-PsplitApks=true` 同时生成通用 APK 和 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 单架构 APK，并验证每个包的签名。
普通 64 位 Android 手机优先选择文件名带 `arm64-v8a` 的版本；不确定架构时使用原文件名的通用版本。
应用 ID、版本和签名相同的单架构包可覆盖更新兼容架构上的通用包。R8 mapping 作为 CI 附件保留以便还原崩溃堆栈。

仅本机构建指定架构时可使用（不与 `splitApks` 同时指定）：

```powershell
.\android-client\gradlew.bat -p android-client assembleRelease -PtargetAbis=arm64-v8a
```

签名发布所需的四个 Secrets、Workflow 触发方式和首次发布验收见[Android GitHub Actions 发布指南](../docs/android-release-github-actions.md)及
[运维手册](../docs/runbook.md#android-release-secrets)。构建成功不代表相机、键盘或打印机已经实测。

## 界面开发与设备验证

使用 Android Studio 打开本目录。Compose Preview 位于
`app/src/main/java/com/componentvault/android/ui/screen/preview/`，使用合成数据，
不连接用户库存；可先检查尺寸、主题和语言，再用真实设备检查权限、相机、键盘和返回行为。
Compose 使用 Preview / Live Edit，不使用 XML 拖放设计器。

涉及升级或同步的设备检查须保留应用数据。已记录的验证路径和未覆盖边界见
[验证记录](../docs/history/verification.md)。公开 APK 为 M1 使用原驱动，为 HM-A300E 使用通用 CPCL。汉印 SDK 仅用于本地对照构建。纸张和已验证机型见[打印机兼容性](../docs/printer-compatibility.md)。
