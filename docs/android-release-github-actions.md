# 使用 GitHub Actions 构建并发布 Android APK

本仓库的 APK 发布由 `.github/workflows/release.yml` 负责。该工作流使用 Android Gradle Plugin 构建 `release` variant，
校验 APK 包名和签名，再将 APK 上传为 Actions Artifact；提供 `release_tag` 时，还会将 APK 附加到 GitHub Release。

## 1. 应用包名与上游兼容

APK 的 Android `applicationId` 是：

```text
com.componentvault.android
```

包名、更新来源和附件名称均使用上游参数。覆盖安装还需要相同签名和满足版本号要求。历史独立包名 `com.bh2vsq.componentmanager` 的数据请先导出 PACK，再导入恢复后的应用。
源码中的 Kotlin/Compose `namespace` 仍为 `com.componentvault.android`，它用于生成 `R`、`BuildConfig` 和源码引用；
不需要为了更换安装身份而批量重命名 Kotlin package。

从其他包名迁移时，系统会将新包名视为一个全新的应用数据沙箱。旧安装的本地 SQLite 库存不会自动迁移；
安装前建议从旧版本导出 `.pack`，再在新应用中导入。若连接同一个服务端账户，也可以登录后同步共享库存。

## 2. 配置 Android 发布签名

正式 APK 必须沿用上游已有发布签名，不要为一次更新重新生成密钥。维护者将现有 keystore 配置为下方 Secrets；只有尚无既有安装的新应用才需要一次性创建密钥。新应用示例使用 PKCS#12：

```powershell
keytool -genkeypair -v `
  -keystore component-vault-release.p12 `
  -storetype PKCS12 `
  -alias component-manager `
  -keyalg RSA -keysize 4096 -validity 10000
```

请妥善保存 `.p12` 文件、store password、key password 和 alias 的离线备份。不要把 keystore、密码或 Base64 内容提交到 Git，也不要放入源码 ZIP。
如果丢失签名密钥，后续同包名更新通常无法覆盖安装在用户设备上的旧版本。Android 官方建议在应用生命周期内保持相同签名证书。

### 配置 GitHub Secrets

进入 `Rafael-Ikaros/Component_Manager`：

`Settings → Secrets and variables → Actions → New repository secret`

建立以下四个 Repository secrets：

| Secret 名称 | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | keystore 文件的 Base64 字符串，不含换行 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore store password |
| `ANDROID_KEY_ALIAS` | 上面创建时的 alias，例如 `component-manager` |
| `ANDROID_KEY_PASSWORD` | 对应 alias 的 key password |

PowerShell 可用下面命令生成单行 Base64 并复制到剪贴板：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path '.\component-vault-release.p12'))) | Set-Clipboard
```

Linux/macOS 可用：

```bash
base64 -w 0 component-vault-release.p12
```

工作流会在临时 Runner 目录还原 keystore，构建后由 `apksigner verify` 检查签名，并验证 APK 的 package name 必须是
`com.componentvault.android`。四个 Secrets 缺少任意一个都会失败，不会退回 Debug 签名 APK。

## 3. 发布方式

### 方式 A：推送版本 Tag 自动发布

`release.yml` 监听 `v*` Tag。标签格式需要符合仓库版本解析规则：

- 正式版：`v主版本.次版本.修订版本`，例如 `v1.2.3`
- 开发预发布：`v主版本.次版本.修订版本-dev.序号`，例如 `v1.2.3-dev.1`

示例：

```bash
git tag -a v1.2.3 -m "Release v1.2.3"
git push origin v1.2.3
```

推送 Tag 后，GitHub Actions 会检出该 Tag 的源码、设置 JDK 21 和 Android SDK、通过 Gradle Wrapper（Gradle 8.11.1）
执行 `assembleRelease`，并上传 APK。正式版创建普通 Release；`-dev.N` 标签按版本工具配置为 prerelease。
当前 `release.yml` 的 Tag 推送路径还会构建 Web 静态包；仅 Android 的预发布沿用上游 CHANGELOG 标记方式。

### 方式 B：Actions 页面手动构建 Release

`workflow_dispatch` 工作流必须先存在于仓库默认分支，之后才能从 Actions 页面手动启动。

1. 打开仓库的 `Actions`。
2. 选择 `Release Artifacts` 工作流。
3. 点击 `Run workflow`。
4. `source_ref` 留空时构建当前工作流所在提交，也可填写分支、Tag 或 commit SHA。手动入口与上游一致，默认同时构建 Android 和 Web；`android_only` 仅保留为可复用工作流输入，由 CHANGELOG 流程传入。
5. 填写 `release_tag`（例如 `v1.2.3`）才会创建/更新 GitHub Release；留空则只生成 Actions Artifact，不发布 Release。
6. `release_name` 和 `release_notes` 可选；不填标题时使用 Tag 名称，不填说明时使用 GitHub 自动生成的发布说明。

如需重试一个已存在的 Tag/Release，`source_ref` 必须指向该 Tag 对应的同一个 commit；工作流会校验两者，不一致时停止，避免把其他源码构建的 APK 附加到旧版本 Release。

手动输入 `release_tag` 但该 Tag 尚不存在时，工作流会以 `source_ref` 作为目标创建 Tag，确保 Release 标签对应本次实际构建的源码。

### 方式 C：通过 CHANGELOG 自动发布

`release-from-changelog.yml` 监视默认分支上的 `docs/CHANGELOG.md`。在 `Unreleased` 下准备新版本内容并按仓库格式添加版本标题后，
它会同步版本号、创建 Tag，再调用 `release.yml`。只发布 Android 开发版时，在对应 dev 版本章节中加入：

```html
<!-- release: android-only -->
```

此路径需要先配置上述四个签名 Secrets；没有可用签名时工作流会失败，不会发布一个表面成功但不能稳定升级的 Debug APK。

## 4. 从哪里下载 APK

- **GitHub Release**：`Releases` 页面中的 `component-vault-android-release.apk`，可作为面向用户的长期下载地址。
- **Actions Artifact**：打开工作流运行记录，在 Artifacts 区域下载 `android-release-apk`；适合无 Tag 的测试构建，Artifact 会按 GitHub 保存期限过期。

应用内“检查更新”现在只查询 `Rafael-Ikaros/Component_Manager`，并且只接受本仓库、相同 Tag 下的指定 APK 文件名。
请勿在 Release 中随意改名，否则应用内更新检查将找不到 APK。

发布同时包含 `component-vault-android-arm64-v8a-release.apk` 等单架构包；应用内下载仍使用上游通用附件名。R8 mapping 保存为独立 Actions Artifact。

上游 `v0.8.0-dev.7` 对应提交为 `9ddc18b`。该提交源码默认值为 Android `versionName = "0.7.9"`、`versionCode = 32`，Web package 元数据为 `0.7.9`；本工作区保留相同默认值与覆盖逻辑。上游发布工作流读取实际 Tag，经 `tools/versioning/release_channel.py` 生成 `0.8.0-dev.7 / 800007`，再通过 `-PcomponentVersionName` 和 `-PcomponentVersionCode` 注入 Gradle。发布 APK 的版本因此是 `0.8.0-dev.7`，不是源码默认的 `0.7.9`；不能把源码默认值当成当前发布版本，也不应将其批量硬编码为预发布值。

## 5. 推荐的首次发布验收

1. 先运行一次 `workflow_dispatch`，不填 `release_tag`，确认 Artifact 生成。
2. 下载 APK，使用 Android Package Manager 验证安装包名为 `com.componentvault.android`。
3. 在测试设备核对已安装上游版本的签名和 versionCode：同签名才能覆盖更新；不同签名应拒绝覆盖。旧独立包名版本可以保留用于 PACK 迁移。
4. 配置并保管好签名密钥后，发布一个 dev Tag，确认应用内能检测并下载本仓库 Release。
5. 用同一密钥发布更高版本，验证可覆盖升级且保留新应用的本地数据。

注意：上述设备安装、PACK 迁移和签名覆盖升级仍需在真实 Android 设备上实测；Workflow 的 APK 静态签名检查不能代替设备验收。
