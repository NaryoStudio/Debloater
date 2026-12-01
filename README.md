> v0.9.3 正式版 / Stable release: [应用行为指南 / App activity guide](docs/BEHAVIOR_GUIDE.md).

# Debloater

[简体中文](#简体中文) · [English](#english) · [APK / GitHub Releases](https://github.com/emilwang0508/Debloater/releases) · [历史指南 / Archived guides](docs/README.md)

当前版本 / Current version **0.9.3** · `com.naryo.debloater`

[Root 用户使用指南 / Root user guide](docs/ROOT_GUIDE.md)

## 简体中文

Debloater 通过 Shizuku 管理 Android 应用，并提供可选的 Root 当前用户卸载能力。支持 Android 8.0 及以上，中英文界面随系统语言选择，也可以手动切换。

### 安装与授权

1. 从 [GitHub Releases](https://github.com/emilwang0508/Debloater/releases) 的 Assets 下载所需版本 APK。开发预览包由开发分支单独提供，公开版本以发布页为准。
2. 启动 Shizuku 13 或更新版本，在 Debloater 中完成授权。首页使用一行显示 Shizuku 和 Root 状态，Shizuku 已授权时隐藏授权按钮。
3. 有 Root 的设备可在超级用户管理器中允许 Debloater。应用首次启动、返回前台时检测 Root，5 秒内的重复触发会合并。点击 Root 状态可查看检测日志或重试。检测可能显示超级用户授权请求。
4. KernelSU 需要为 Debloater 单独开启超级用户授权。检测优先直接执行标准 su 路径，保留命令路径、退出码与输出。应用自身无法获得 Root 时，也会检测已授权 Shizuku 环境中的 Root 能力；成功时状态标明通过 Shizuku，并沿用同一环境执行 Root 卸载。
5. 只有实际验证得到 Root 权限，卸载菜单才显示「使用 Root 卸载」。执行前还会再次检查权限和目标 Android 用户。

### 首页与应用列表

- 按应用名称或包名模糊搜索。多个关键词用空格分隔，全部匹配时才显示。
- 可筛选已安装、系统应用、用户应用、已停用和当前用户已卸载的应用。
- 应用图标随列表行加载，接近底部时自动加载下一批。
- 列表优先读取本地缓存，搜索和筛选使用缓存。手动刷新、应用安装/卸载/状态变化后重新读取，返回前台也会检查过期缓存。
- 刷新相同筛选条件时尽量保留位置。从详情返回时保留首页搜索、筛选和滚动位置。

### 应用详情

点击应用进入详情页。顶部显示图标、名称、版本、安装状态及应用类型，包名可选择或点击复制。

| 入口 | 功能 |
| --- | --- |
| 打开应用 | 启动应用可打开的界面。 |
| 权限与通知 | 打开系统的应用权限详情或通知设置。 |
| 冻结 / 解除冻结 | 挂起或解除挂起当前用户的应用，按当前状态显示对应操作。后台服务仍可能运行。 |
| 后台限制 | 查询、限制后台运行或恢复默认值，并回读 `RUN_ANY_IN_BACKGROUND` 状态。 |
| 停用 / 启用 | 改变当前用户下的应用启用状态。 |
| 卸载与恢复 | 为当前用户卸载；系统仍保留安装包时可尝试恢复安装。 |
| 使用 Root 卸载 | 在已获得 Root 时显示，使用超级用户权限为当前用户卸载并验证结果。 |
| 更多详情 | 查看原始包信息、安装路径，以及强行停止操作。 |

卸载、停用、冻结等操作执行前会确认包名和 Android 用户。厂商保护或设备策略可能拒绝操作，应核对实际回读状态。失败结果包含原始输出、退出码和相关诊断提示。

### 系统记录与操作记录

应用详情 → 记录与诊断 → 系统记录，进入三级页面查询，通过 Shizuku 读取：

- **系统事件片段**，从当前 system、events、crash 缓冲区最近的记录中按包名匹配。
- **应用日志**，按当前用户的应用 UID 筛选；共享 UID 时可能包含其他应用。
- **进程退出记录**，需要 Android 11 及以上，系统输出可能含同包名的其他 Android 用户。

页面显示来源、读取时间、退出码和原始内容，支持刷新和复制；来源切换采用标签，范围说明可展开，日志区和底部操作栏分层显示。记录覆盖范围取决于系统缓存、读取权限、Android 版本和厂商实现。

应用管理、ADB Shell 和系统查询快照共用**最近 50 条本地记录**，重启应用后仍保留，超过后移除最旧记录。保存命令、输出、错误输出、退出码、耗时和超时状态，过长输出会截断并标注。旧版记录继续可读。侧边栏可查看全部记录，应用详情只展示对应应用记录，支持筛选、导出 JSON、清空和进入可用的恢复操作。

### 应用行为监测

在应用详情 → 记录与诊断 → 应用行为查看所选应用的系统访问观察记录。Shizuku 通道优先尝试实时监听，不支持时使用快照；Root 通道使用快照。页面提供采集状态、时间范围、类别筛选、统计卡片和活动趋势，记录按时间线展示并可展开更多。统计是系统保存的观察记录，不代表实际访问次数，也不能还原数据内容或用途。详情见[应用行为指南](docs/BEHAVIOR_GUIDE.md)。

### 进阶工具与 ADB Shell

侧边栏 → 进阶工具 → ADB Shell 终端，使用以 ADB 模式启动的 Shizuku 执行命令。输入区固定在底部，并适配键盘和系统手势区域。每条命令独立执行，支持上一条、下一条和清空当前输出，历史命令在重启后可继续调用。进阶工具同时提供 Shell 操作记录入口。

日志保存在应用私有存储中。命令和输出可能包含账号或令牌，导出后请检查内容再分享。

### 语言、外观与版本更新

- 侧边栏的「语言」可选择跟随系统、简体中文或 English。中文系统默认简体中文，其他系统语言默认英文。
- 页面跟随系统日间/夜间模式，首页、侧边栏和二三级页面共用固定高度 Header，并适配状态栏、刘海、系统手势和键盘区域。
- 点击侧边栏「版本号：当前版本」检查 GitHub 最新正式版，查看更新说明，并通过系统浏览器下载 APK，再在 Android 安装界面安装。预览版会正确区分后续正式版。
- v0.9.1 起采用同一签名密钥，后续高版本可覆盖安装。公开 v0.9.0 使用旧签名，升级需要卸载旧版并重新安装。

[构建与发布](docs/BUILDING.md) · [旧版本指南](docs/README.md)

## English

Debloater manages Android apps through Shizuku, with optional Root-based uninstallation for the current Android user. Android 8.0 or later is supported. The interface supports English and Simplified Chinese.

### Installation and access

1. Download an APK from Assets on [GitHub Releases](https://github.com/emilwang0508/Debloater/releases). Development previews are provided separately from the development branch.
2. Start Shizuku 13 or newer and grant Debloater access. One compact row shows Shizuku and Root status. Authorize is hidden once Shizuku permission is granted.
3. On rooted devices, allow Debloater in the superuser manager. Root is checked at startup and on return to the foreground, with a five-second debounce. Tap Root status for diagnostics or to retry. A check may display a superuser access request.
4. KernelSU needs a separate Superuser grant for Debloater. Detection executes standard su paths and records paths, exit codes, and output. If the app process cannot obtain Root, it also checks Root access in the authorized Shizuku environment. Delegated access is labeled via Shizuku and used consistently for Root uninstallation.
5. Uninstall using Root appears only after Root access is verified. The operation checks access and the active Android user again before execution.

### App list

- Search by app name or package ID. Space-separated keywords must all match.
- Filter installed, system, user, disabled, or uninstalled-for-current-user apps.
- Icons load with visible rows, and scrolling near the end automatically loads more results.
- Search and filters use the local cache. Refresh, package changes, and stale-cache checks on foreground return reload inventory.
- Returning from details preserves search, filter, and scroll position. Refresh tries to preserve position when the same filter is active.

### App details

Tap an app to view its icon, name, version, installation state, and app type. Select or copy the package ID.

| Entry | Function |
| --- | --- |
| Open app | Launch the app when it has a launcher activity. |
| Permissions and notifications | Open the system app permissions or notification settings. |
| Freeze / unfreeze | Suspend or unsuspend the app for the current user. The action follows current state. Background services can still run. |
| Background restrictions | Read, apply, or reset restrictions and read back `RUN_ANY_IN_BACKGROUND`. |
| Disable / enable | Change the current user’s enabled state. |
| Uninstall and restore | Uninstall for the current user, or try restoring a retained package. |
| Uninstall using Root | Appears after Root access is verified; uses superuser access and verifies removal for the current user. |
| More details | Raw package information, installation path, and force-stop. |

Changes require confirmation of the package and Android user. Device policy or vendor protections can reject operations. Review returned state, raw output, exit codes, and diagnostic hints.

### System records and operation history

App details → History and diagnostics → System records opens a third-level page using Shizuku for:

- **System event excerpts**, matching the package in recently retained system, events, and crash buffers.
- **App logs**, filtered by the app UID in the current user. Shared UIDs can include other apps.
- **Process exit history**, on Android 11 or later. Output can include the same package in other Android users.

The page shows source, read time, exit status, and raw content, with refresh and copy. Source filters use chips, scope notes expand on demand, and the log panel is separated from fixed bottom actions. Availability depends on retained buffers, access, Android version, and vendor implementation.

App actions, ADB Shell, and system query snapshots share the **latest 50 persistent local entries**. Older entries are removed automatically. Logs retain commands, output, stderr, exit codes, elapsed time, and timeout state. Long output is truncated with a marker. Older-format entries remain readable. Open all records from the drawer or app-specific records from details, then filter, export JSON, clear history, or use available recovery actions.

### App activity monitoring

Open App details → Records and diagnostics → App activity to review system-reported access observations. Shizuku attempts live listeners first and falls back to snapshots; the Root route uses snapshots. The page includes collection status, time ranges, category filters, metric cards, an activity trend, and an expandable timeline. Counts are saved observations, not actual access totals, and do not reveal content or purpose. See the [App activity guide](docs/BEHAVIOR_GUIDE.md).

### Advanced tools and ADB Shell

Drawer → Advanced tools → ADB Shell terminal runs commands through Shizuku started in ADB mode. Input stays at the bottom and respects keyboard and gesture areas. Each command runs in a separate shell. Previous/next command recall persists across restarts. Clear removes current terminal output. Advanced tools also links to Shell history.

Logs are stored in the app’s private storage. Commands and output can contain accounts or tokens. Review exported logs before sharing.

### Language, appearance, and updates

- Choose Follow system, Simplified Chinese, or English in the drawer. Chinese system languages default to Simplified Chinese, and other system languages default to English.
- The app follows system light/dark mode. The main screen, drawer, and secondary pages share a fixed-height header and respect status bars, cutouts, gestures, and the keyboard.
- Tap the installed version in the drawer to check the latest GitHub stable release, view notes, and download its APK through the system browser, then install through Android. Preview-to-stable version comparisons are supported.
- Releases from v0.9.1 share one signing key for in-place upgrades. Public v0.9.0 used a different key and requires uninstalling before installing a newer build.

[Build and publication](docs/BUILDING.md) · [Archived guides](docs/README.md)
