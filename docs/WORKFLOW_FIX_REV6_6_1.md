# Workflow 修复说明 — Rev.6.6.1

## CI 根因

GitHub Actions CI run #47（commit `a07381704ee2764df229d84df98e11f85ffe06ca`）的 Android Debug APK 构建成功；失败发生在单元测试 Kotlin 编译阶段。

旧测试 `FilamentQuoteWorkspaceCsvTest.kt` 仍引用 `quoteCsvCell()` 和 `quoteCsvLine()`，但 Rev.6.6 已将报价凭证导出从 CSV 迁移为带隐写和签名的 PNG，旧 CSV 测试函数已不存在。因此 `compileDebugUnitTestKotlin` 报 `Unresolved reference`，导致 focused stock scan 和 Android inventory regression 两个测试任务均被同一编译错误阻断。

## 修复

删除过期的 `FilamentQuoteWorkspaceCsvTest.kt`。Rev.6.6 已有的 `QuoteReceiptStegoTest.kt` 覆盖 PNG 隐写负载写入/提取、LSB 指纹一致性、像素篡改检测和载荷容量限制；继续保留这些 PNG 凭证测试。

没有修改应用运行时代码、报价凭证格式或库存业务逻辑。

## 本次验证

- CI #47 的 `Build Android debug APK` 已经通过。
- 本修复只移除无法编译的过时 CSV 测试文件。
- 需在 GitHub Actions 重新运行 `compileDebugUnitTestKotlin`、focused stock scan 和 inventory regression，确认其余测试执行结果。
