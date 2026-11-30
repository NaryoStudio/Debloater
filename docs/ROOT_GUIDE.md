# Root 使用指南 / Root user guide

[简体中文](#简体中文) · [English](#english) · [返回完整指南 / Full guide](../README.md)

适用于 / Applies to **Debloater v0.9.2**，包名 / Package ID `com.naryo.debloater`。

## 简体中文

### 先确认授权环境

Debloater 支持应用自身获得 Root，以及通过已授权 Shizuku 环境获得 Root。首页 Shizuku 旁显示 Root 检测结果，点击 Root 状态可进入检测与诊断。

KernelSU 按应用控制超级用户权限。请在 KernelSU 的超级用户列表中找到 **Debloater**，核对包名 `com.naryo.debloater`，开启授权并返回应用。首次执行检测时，超级用户管理器也可能显示授权请求。KernelSU 的应用配置可以限制 UID 和其他权限，自定义配置的结果需要结合检测输出判断。[KernelSU 官方权限说明](https://kernelsu.org/guide/app-profile.html)

### 临时 Root 与 KernelSU

1. 在你使用的临时 Root 工具和 KernelSU 中确认当前会话仍有效。
2. 给 Debloater 单独开启超级用户权限。终端中的 `su` 成功说明该终端环境获得了权限，应用自身的结果可在首页检测日志中查看。
3. 返回 Debloater，点击 Root 状态 → 重新检测 Root。
4. 若应用自身检测失败，连接并授权 Shizuku 后再次检测。应用会检查已授权 Shizuku 环境中的 Root 能力，成功时显示 `Root · Shizuku`。
5. 如果 KernelSU 版本提供 su 兼容开关，核对该开关是否已开启。检测日志列出实际尝试的路径和错误信息，适合确认当前临时 Root 是否向该执行环境提供 su。

重启或会话变化后，请重新确认临时 Root 状态。退出临时 Root 的方式以所用工具的说明为准。

### 状态与检测时机

| 首页状态 | 含义与下一步 |
| --- | --- |
| Root · 检测中 | 正在读取身份，等待管理器授权或命令返回。 |
| Root · 已授权 | 应用自身执行身份检查得到 UID 0。 |
| Root · Shizuku | 已授权 Shizuku 环境中验证得到 Root，Root 卸载会使用同一环境。 |
| Root · 未找到 su | 当前尝试的路径未能执行 su，检查授权、su 兼容和临时 Root 会话，并查看日志。 |
| Root · 未授权 | 当前身份检查未得到 Root，查看管理器授权和日志。 |
| Root · 超时 | 命令未在时限内完成，确认授权窗口后重新检测。 |

首次启动、从后台回到前台时检测，5 秒内的重复触发会合并。手动重试可立即重新检测。真正执行 Root 卸载前，还会再次验证权限和目标 Android 用户。

### 使用 Root 卸载

1. 在首页按名称或包名搜索应用，点击进入详情。
2. 打开「应用管理 → 卸载与恢复」。Root 验证通过后，菜单会显示「使用 Root 卸载」。
3. 核对确认弹窗中的包名、目标用户与执行环境，再确认操作。
4. 检查结果中的验证状态、退出码和原始输出。返回列表后核对安装状态。

此操作为目标 Android 用户卸载应用。系统保留安装包时，可尝试「恢复当前用户安装」。恢复能力取决于 Android 仍保留的包和设备策略，卸载可能清除目标用户的应用数据，需保留的数据请在卸载前导出。可以从已确认的卸载记录进入恢复操作。

应用列表、普通管理命令、系统记录查询和 ADB Shell 仍按各自的 Shizuku 授权要求运行。Root 状态标明已验证的 Root 执行环境。

### 检测失败时收集信息

点击首页 Root 状态 → 查看执行日志，保留以下内容，便于排查：

- Debloater 版本、Android 版本，以及 KernelSU 或临时 Root 工具版本。
- 应用自身与 Shizuku 环境的检测结果。
- 尝试的 su 路径、退出码、标准输出和错误输出。
- KernelSU 中 Debloater 的授权情况，以及是否使用自定义应用配置。

| 现象 | 排查方向 |
| --- | --- |
| 终端能 Root，应用未授权 | 核对 Debloater 自身的 KernelSU 授权。 |
| 显示找不到 su | 检查授权、su 兼容、当前会话以及日志中的具体路径。 |
| 输出 UID 2000 | 检查执行环境和自定义 Root 配置，当前身份为 Shell。 |
| 显示通过 Shizuku，执行时连接断开 | 重新连接并授权 Shizuku，然后重新检测。 |
| Root 已授权但卸载失败 | 查看厂商保护、设备策略、目标用户或具体命令错误。 |
| 退出码 0，但结果未验证 | 检查状态回读与列表，保留日志继续排查。 |

如需在「进阶工具 → ADB Shell 终端」核对当前环境，可以执行只读命令：

```sh
id
su -c '/system/bin/id -u'
am get-current-user
```

`su` 命令执行后输出 `0`，表示该次命令得到 UID 0。首页诊断会分别标记应用和 Shizuku 环境。Android 用户编号与进程 UID 是两个字段，卸载确认时请核对弹窗中的目标 Android 用户。

### 操作日志与恢复

侧边栏的操作记录最多保留最近 50 条，包含应用操作、ADB Shell 和系统查询快照。长输出会截断并标注，记录可筛选、复制、导出 JSON 或清空。命令和输出可能含账号或令牌，分享前请检查导出的内容。

[Android 包管理命令说明](https://developer.android.com/tools/adb#pm) · [返回完整指南](../README.md)

## English

### Check the access context

Debloater can obtain Root directly or through an authorized Shizuku environment. Root status appears beside Shizuku on the main screen. Tap it to open detection and diagnostics.

In KernelSU, open Superuser, find **Debloater**, verify `com.naryo.debloater`, and allow access. A check can also display a superuser prompt. KernelSU app profiles can restrict the resulting UID and privileges, so review diagnostic output when using a custom profile. [KernelSU access documentation](https://kernelsu.org/guide/app-profile.html)

### Temporary Root

1. Confirm that your temporary Root session is active in the tool you use and in KernelSU.
2. Grant Debloater access separately. A successful terminal command demonstrates access for that terminal context. Check Debloater’s own result in its detection log.
3. Return to Debloater, tap Root status, and choose Check Root again.
4. If direct access fails, connect and authorize Shizuku, then retry. Successful delegated access is labeled `Root · via Shizuku`, and Root uninstallation uses that same environment.
5. If your KernelSU version offers su compatibility, check its setting. Logs show attempted paths and failures for the current environment.

Check the temporary session again after a restart or session change. Follow your Root tool’s instructions when ending the session.

### Detection and status

| Status | Meaning |
| --- | --- |
| Checking | Waiting for identity output or a superuser decision. |
| Granted | The app process obtained UID 0. |
| via Shizuku | Root was verified in the authorized Shizuku environment. |
| su hidden / su not found | The attempted paths could not execute su. Check access, compatibility, session state, and logs. |
| Denied | The identity check did not obtain Root. |
| Timed out | Review any pending grant prompt, then retry. |

Checks run on startup and foreground return, with a five-second debounce. Manual retry runs immediately. Root uninstallation rechecks access and the target Android user before execution.

### Uninstall and restore

Search for an app, open its details, and choose App management → Uninstall and restore. Uninstall using Root appears after access is verified. Confirm the package, Android user, and execution context, then review the returned state, exit code, and output.

The operation removes the app for the specified Android user. If Android retains the package, try restoring its current-user installation. Package retention and device policy determine whether restoration is available. Uninstallation can remove that user’s app data. Export needed data before proceeding. Confirmed uninstall entries can provide a recovery shortcut.

Inventory, regular app management, system-record queries, and ADB Shell retain their respective Shizuku access requirements.

### Troubleshooting and logs

Open Root status → View execution log. Include app, Android, KernelSU, and temporary-tool versions, both access-context results, attempted paths, exit codes, output, and any custom profile details when reporting a problem.

| Symptom | Check |
| --- | --- |
| Terminal has Root but Debloater does not | Debloater’s own KernelSU grant. |
| su cannot be found | Grant, compatibility, session state, and attempted paths. |
| UID 2000 | Shell identity and any custom Root profile. |
| Delegated access loses its connection | Reconnect Shizuku and retry detection. |
| Root granted, uninstall failed | Vendor policy, Android user, and command output. |
| Exit 0, state unconfirmed | Readback and the refreshed inventory. |

Read-only checks in Advanced tools → ADB Shell terminal can help identify that command’s context.

```sh
id
su -c '/system/bin/id -u'
am get-current-user
```

Output `0` after su indicates UID 0 for that command. Debloater’s diagnostics label the app and Shizuku contexts separately. Android user IDs and process UIDs are separate fields. Check the target Android user in the uninstall confirmation.

Operation history retains the latest 50 local app actions, Shell commands, and system query snapshots. Long output is marked when truncated. Filter, copy, export JSON, or clear records from the history screens. Review exported commands and output for accounts or tokens before sharing.

[Android package-manager reference](https://developer.android.com/tools/adb#pm) · [Full guide](../README.md)
