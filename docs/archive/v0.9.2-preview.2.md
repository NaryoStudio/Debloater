# Debloater

[简体中文](#简体中文) · [English](#english) · [APK / GitHub Release](https://github.com/emilwang0508/Debloater/releases)

## 简体中文

Debloater 是一款通过 Shizuku 管理 Android 应用的免 Root 工具。应用包名为 `com.naryo.debloater`。

### v0.9.2 开发预览

preview.2 侧边栏以「版本号：当前版本」展示版本，点击该区域检查更新。统一首页、侧边栏及二三级页面 Header，固定为 56dp 高度、20sp 单行标题，并统一导航图标和安全区间距。

- 点击应用进入详情页，可复制包名、打开应用，并管理冻结、后台限制、权限和通知。
- 新增「使用 Root 卸载」，通过超级用户授权为当前用户卸载。操作前核对 Android 用户，操作后检查实际安装状态。
- 应用管理和 ADB Shell 共用最近 50 条本地记录，保留命令、输出、错误输出、退出码、耗时和超时标记。单条日志输出有长度限制，截断会明确标注。
- 支持按应用、Shell 和执行结果筛选，以及导出 JSON 或清空全部记录。Shell 命令历史在重启后可继续调用。
- 进阶工具移至侧边栏，经「进阶工具 → ADB Shell 终端」进入三级终端页面。输入区固定在底部，返回可回到工具页。已移除重复的手动包名入口，进阶工具同时提供 Shell 日志入口。
- 统一二级页面的返回导航与列表样式。侧边栏新增「检查更新」，查看 GitHub 正式版更新说明并通过系统浏览器下载 APK。
- 应用详情的「系统记录」三级页面支持系统事件片段、按 UID 筛选的应用日志及进程退出记录（Android 11+）。每次读取快照存入最近 50 条操作记录。结果受系统缓存和读取权限限制，共享 UID 的日志可能包含其他应用，退出记录可能包含其他 Android 用户。
- 本分支为 0.9.2-preview.2。Root 与 Shizuku 功能需要在已授权的真机上验证。

### v0.9.1 更新内容

- 新增侧边栏和语言二级菜单，支持简体中文、English 及跟随系统。
- 搜索与筛选直接使用本地缓存。应用安装、卸载或状态变化后自动刷新，刷新时尽量保留列表位置。
- 新增操作记录，保留最近 50 条记录。已确认的冻结、停用和卸载记录可进入相应的恢复操作。
- Shizuku 状态栏仅在已连接且未授权时显示授权入口。

### 安装与连接

1. 打开 [GitHub 发布页](https://github.com/emilwang0508/Debloater/releases)，在 **Assets** 中下载所需版本的 APK（v0.9.1 的文件名为 `Debloater-v0.9.1.apk`） 并安装。APK 最低安装要求为 Android 8.0（API 26），实际使用还需要设备支持 Shizuku。
2. 安装并启动 [Shizuku](https://shizuku.rikka.app/) 13 或更新版本，可使用无线调试或 USB ADB。
3. 打开 Debloater，未授权时点「授权」，允许 Shizuku 授权。旧版包名不同，可与本版并存，本版需要单独授权。

### 查找与管理应用
应用安装、更新、卸载或组件状态变化后，列表会自动刷新。侧边栏的「操作记录」最多保留最近 50 条冻结、停用、卸载和恢复相关操作，可从已确认的记录进入恢复操作。
从左上角打开侧边栏，点「语言」可选择跟随系统、简体中文或 English。跟随系统时，中文系统显示简体中文，其他系统语言显示英文。列表优先读取本地缓存，搜索只筛选缓存。点「刷新」或完成卸载、恢复、停用等操作后会重新读取。

输入应用名称或包名即可即时搜索。多个关键词用空格分隔，所有词都匹配时才显示。列表可筛选「已安装」「系统应用」「用户应用」「已停用」「已卸载」。滚动接近末尾时自动加载下一批，搜索覆盖当前分类的完整清单。可用的应用图标会随列表行加载。

| 入口 | 用法 |
| --- | --- |
| 应用详情、安装路径 | 查看包管理器原始信息。可在首页搜索框输入应用名或包名。 |
| 权限与通知 | 「应用权限」打开应用的系统详情页，再点系统页的「权限」。「应用通知」打开系统通知设置。 |
| 后台限制 | 查询、限制后台运行或恢复默认设置。修改后回读 `RUN_ANY_IN_BACKGROUND` 状态。 |
| 冻结 / 解除冻结 | 挂起或解除挂起当前用户的应用。挂起会限制打开界面和显示通知，后台服务仍可能运行。 |
| 更多操作 | 可强行停止、停用、重新启用、为当前用户卸载，或尝试恢复当前用户安装。强行停止会结束当前运行，应用仍可再次启动。 |
| 工具 → ADB Shell 终端 | 用以 ADB 模式启动的 Shizuku 执行命令，查看输出和退出码。支持命令历史，每条命令独立执行。 |

变更前请核对包名和 Android 用户编号。「恢复当前用户安装」只适用于系统仍保留安装包的情况。厂商保护或设备策略可能拒绝相关操作。看到退出码 `0` 时，仍应检查实际回读状态。若出现 `DELETE_FAILED_INTERNAL_ERROR`，可在操作结果中查看原始输出和诊断提示。

## English

Debloater is a rootless Android app-management tool powered by Shizuku. Its package ID is `com.naryo.debloater`. Menu names below include the Chinese labels shown in the app.

### v0.9.2 development preview

preview.2 displays the installed version in the drawer; tap that row to check for updates. It uses one shared 56dp header with a 20sp single-line title across the main page, drawer, and secondary pages, with consistent navigation icons and system inset spacing.

- Tap an app to open a detail page with its identity, launcher, freeze, background restrictions, permissions, and notifications.
- Uninstall using Root requests superuser access and removes the package for the current user. It checks the active Android user before execution and reads back installation state afterward.
- App management and ADB Shell share the latest 50 persistent local entries with commands, output, stderr, exit codes, elapsed time, and timeout flags. Long output is truncated with an explicit marker.
- Filter by app, Shell, or result, export JSON, or clear all history. Shell command recall persists across restarts.
- Advanced tools now lives in the drawer. Open Advanced tools → ADB Shell terminal to reach the terminal page, whose input stays at the bottom and whose Back button returns to tools. The duplicate manual package entry is removed, and tools also links to Shell logs.
- Secondary pages share the same back navigation and list style. Check for updates in the drawer to view GitHub release notes and download an APK through the system browser.
- System records in app details opens a third-level page for package-matched system events, UID-filtered app logs, and process exit history (Android 11+). Snapshots enter the same latest-50 history. Availability depends on system buffers and permissions. Shared UIDs can include other apps, and exit history can include other Android users.
- This branch is 0.9.2-preview.2. Root and Shizuku flows require verification on an authorized device.

### What's new in v0.9.1

- The navigation drawer includes a Language submenu for Simplified Chinese, English, and Follow system.
- Search and filters use the cached app list. Package changes refresh the list automatically and preserve the scroll position when possible.
- Operation history stores the last 50 entries. Confirmed freeze, disable, and uninstall entries offer their corresponding recovery actions.
- The Shizuku status row shows Authorize only when connected and permission has yet to be granted.

### Install and connect

1. Download the desired APK from **Assets** on the [GitHub Releases page](https://github.com/emilwang0508/Debloater/releases) and install it. For v0.9.1, the asset is named `Debloater-v0.9.1.apk`. The APK requires Android 8.0 (API 26) or later. The device must also support Shizuku.
2. Install and start [Shizuku](https://shizuku.rikka.app/) 13 or newer using wireless debugging or USB ADB.
3. Open Debloater, tap **授权** (Authorize) when prompted, and grant Shizuku access. Builds with the old package ID can coexist with this version, which needs its own authorization.

### Find and manage apps
The list refreshes when Android reports app installation, updates, removal, or component changes. Operation history in the drawer stores up to 50 recent freeze, disable, uninstall, and recovery actions. Confirmed entries can provide a shortcut to recovery.
Open the top-left menu and select Language to choose Follow system, Simplified Chinese, or English. Follow system uses Simplified Chinese for Chinese system locales and English otherwise. Search filters the cached list. Refresh or a package state change reloads the list.

Search by display name or package ID. Separate keywords with spaces to match all terms. Filter by installed, system, user, disabled, or uninstalled for the current user. More results load automatically as you scroll. Search covers the entire selected category, and available app icons load as rows are displayed.

| Menu | What it does |
| --- | --- |
| App details and installation path | Inspect package-manager output. Search for an app name or package ID from the main app list. |
| 权限与通知 (Permissions and notifications) | Open the app's system info page to manage permissions, or open its notification settings directly. |
| Background restrictions | Check, apply, or reset the background restriction. Debloater reads back the `RUN_ANY_IN_BACKGROUND` setting after changes. |
| Freeze / unfreeze | Suspend or unsuspend the app for the current user. Suspension restricts opening the app and showing notifications. Background services may still run. |
| 更多操作 (More actions) | Force-stop, disable, enable, uninstall for the current user, or try restoring an existing package. Force-stop ends the current execution. The app can still be launched again. |
| 工具 → ADB Shell 终端 (Tools → ADB Shell terminal) | Run commands through Shizuku in ADB mode, view output and exit codes, and reuse command history. Each command runs in a separate shell. |

Check the package ID and Android user before applying a change. Restore works when Android still has the package. Device policy or vendor protections may reject operations. Check the returned state even when the exit code is `0`. When uninstall returns `DELETE_FAILED_INTERNAL_ERROR`, the result includes the raw output and diagnostic hints.

## 构建 / Build

使用 / Use JDK 17 or 21, Gradle 9.3.1, Android SDK 37.0, and Build Tools 36.0.0.

```sh
gradle assembleDebug lintDebug
```

APK 输出 / APK output: `app/build/outputs/apk/debug/app-debug.apk`.

### 版本合并 / Release merges

将 `release/vX.Y.Z` 合入 `main` 前，在 `app/build.gradle.kts` 将 `versionName` 设为 `X.Y.Z`，并将 `versionCode` 提高到大于已分发的所有构建（包括预览版）。通过 PR 合并，等版本检查和 APK 构建通过后再合入。

Before merging `release/vX.Y.Z` into `main`, set `versionName` to `X.Y.Z` in `app/build.gradle.kts` and increase `versionCode` above every distributed build, including previews. Merge through a pull request after the version check and APK build pass.

### 正式发布 / Publish a release

在 GitHub Actions 中一次性配置仓库签名 secrets：`RELEASE_KEYSTORE_BASE64`（Base64 编码的 keystore）、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`。沿用上一版的签名密钥可支持覆盖安装。

Set the repository's Android signing secrets in GitHub Actions once. Use `RELEASE_KEYSTORE_BASE64` for the Base64-encoded keystore, plus `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. Reuse the previous release's signing key for in-place upgrades.

合并后，从 `main` 上版本号匹配的提交推送标签。Actions 将构建、签名并验证 APK，再创建 GitHub Release。

After merging, push a version tag pointing to the matching commit on `main`. Actions builds, signs, and verifies the APK, then creates the GitHub Release.

```sh
git fetch origin main
git tag v0.9.1 origin/main
git push origin refs/tags/v0.9.1
```

也可以从同一个 `main` 提交推送 `publish/vX.Y.Z` 分支。签名验证成功后，Actions 会创建对应标签和 Release。

You can also push a `publish/vX.Y.Z` branch from the same `main` commit. Actions creates the tag and release after APK signature verification.
