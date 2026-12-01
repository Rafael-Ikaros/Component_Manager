# 德佟 P1 Android 打印 SDK

`LPAPI-2026-10-21-R.jar` 为德佟/道臻官方 SDK 原始文件，版权归原厂所有，
不作为本项目自有源码重新授权。仅用于德佟打印机的蓝牙连接、位图编码与状态回调。

- 官方入口：https://www.detonger.com/sdk/list
- 下载 API：https://dtcloud.d6688.cn/api/SDK
- 原始包：https://dtcloud.d6688.cn/File/Zip/350/350198AC61F518F6943BA4F73C41A76D.zip
- JAR SHA-256：`39c7b7eddfea8035e5cc3e12875e946dc99a73ffb02eb3222da1c46e0c078b5a`
- 核对日期：2026-11-12。随包提供 LPAPI 接口说明及 Demo。

SDK 的日志元数据调用 Fastjson，应用通过 Maven 显式依赖 `com.alibaba:fastjson:1.2.83`。
Release R8 保留打印 SDK 的回调、JNI/反射入口及 JSON 类型信息；Fastjson 的可选桌面/服务端集成不在 Android 上启用。
