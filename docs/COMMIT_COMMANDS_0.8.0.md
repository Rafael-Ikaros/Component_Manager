# 0.8.0 Patch / Git commit commands

目标基线：`5e472cf833a78047168072c8acdd37c33f1304f2`（`master`）。

建议在新分支应用增量 patch，不要直接覆盖现有工作区。把下载的 `Component_Manager-v0.8.0.patch` 放在仓库根目录后，在 PowerShell 执行：

```powershell
git fetch origin
git switch --create feature/v0.8.0-inventory-workflows 5e472cf833a78047168072c8acdd37c33f1304f2
git apply --check .\Component_Manager-v0.8.0.patch
git apply .\Component_Manager-v0.8.0.patch
git diff --check

# Android 单元测试与 Debug APK 构建
Push-Location .\android-client
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
Pop-Location

# Python 服务端检查
py -m compileall -q server\app server\tests
$env:PYTHONPATH = "server"
py -m pytest -q server\tests\test_warehouse_tree.py
# 完整 typed-inventory 测试需要先安装 server\requirements.txt 中的依赖（包括 xlrd）

# 提交本版本
git add android-client server docs\RELEASE_NOTES_0.8.0.md docs\COMMIT_COMMANDS_0.8.0.md
git commit -m "feat(inventory): enhance typed stock and warehouse workflows"
git status
git push -u origin feature/v0.8.0-inventory-workflows
```

如果不使用 patch，而是将 `Component_Manager-v0.8.0-source.zip` 解压到独立目录作为完整源码，则先对照基线确认差异，再按项目自身工作区策略提交；不要把 ZIP 目录直接覆盖到含有个人未提交改动的工作区。
