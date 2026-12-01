# v0.9.3-preview.6 应用行为 / App activity

## 中文

入口：应用详情 → 记录与诊断 → 应用行为。

- Shizuku 通道优先尝试 AppOps 访问通知和使用开始事件。只有两类监听都注册成功时显示“实时监听”，否则降级到快照采样。当前直接 Root 通道仍使用快照，页面明确展示采集方式。
- 实时事件约每 3 秒写入本地，快照约每 15 秒采样。最多同时监测 8 个应用。通知栏可停止全部监测。进程结束或重启后不自动恢复。
- 分别显示连接中、实时监听、快照采样、连接中断、当前环境不支持、采集失败、部分记录丢失、已停止，以及最近成功采集时间。失败时不显示为“没有行为”。
- 实时回调无法可靠确定前后台时标为“前后台状态未知”，不会计入后台次数。拒绝记录不推断前后台。
- 分类提供通俗说明。点击时间轴记录可看解释，原始操作名等信息默认折叠在“技术详情”中。
- 实时队列最多保留 2048 条待写入事件。客户端在本地事务提交后才确认消费；重复投递通过事件 ID 去重。相同毫秒的不同事件不会错误合并。队列溢出明确显示部分记录丢失。
- 数据库升级保留原有快照和覆盖记录。保留最多 30 天、全局最多 50,000 条；所选时段最多显示最新 5,000 条。列表自动分页。
- 统计的是观察记录数量，不等于实际访问总次数。实时事件和系统快照可能描述同一行为，不能直接相加解释为真实访问次数。空白时段不证明没有行为。
- 无法通过访问通知判断应用取得了什么内容、是否上传、用于什么目的。暂不包含网络、Perfetto、连续使用时长和内置无线 ADB。

普通用户应先在实际设备核对采集状态。ColorOS 17 / Android 17 对隐藏 API 和权限的限制可能导致降级或不支持，构建通过不能替代设备验证。

preview.5 将页面改为与 Debloater 一致的绿色综合卡片布局，突出采集状态、独立统计指标、区间与分类筛选，并以时间线卡片展示记录。长列表按需展开，支持深色主题。preview.6 继续统一系统记录页的来源筛选、范围说明、状态、日志阅读和底部操作，并将详情菜单调整为卡片式导航。

## English

Open an app → Records and diagnostics → App activity.

The Shizuku route attempts both AppOps access notifications and use-start listeners. It reports live mode only when both register; otherwise it falls back to snapshots. The direct Root route currently uses snapshots. Live batches are saved about every 3 seconds, snapshots about every 15 seconds, for up to eight selected apps.

Connection, live, snapshot, interrupted, unsupported, failed, lost-record and stopped states are distinct. The UI shows the last successful collection time. Unknown app state is labelled explicitly and excluded from background counts. Category descriptions use plain language; raw operation details are collapsed.

The bounded live queue holds up to 2048 pending events. A batch is acknowledged only after the local transaction commits. Stable event IDs deduplicate replay without merging different events in the same millisecond. Overflow is reported as lost records. Database upgrades preserve existing snapshots. Retention is 30 days / 50,000 rows globally, with at most the newest 5,000 rows queried per period.

Preview 5 refreshes the page with Debloater's green card styling, clearer collection status, separate metric cards, range and category filters, and a readable activity timeline. Long lists expand on demand and support dark mode. Preview 6 updates system records with source filters, expandable scope notes, clear status, a readable log panel, and fixed actions, and applies card navigation to detail menus.

Counts represent saved observations, not actual access totals. Different sources may describe the same activity. Empty periods do not prove inactivity. Signals do not reveal content, upload activity or intent. Network, Perfetto, continuous-use duration and built-in wireless ADB are not included. Device validation is still required.

## Third-party notice

Listener compatibility was researched and adapted from [Jiumi](https://github.com/ybblab/Jiumi), commit ba27a408601dafdcd3af55181861536fd18af4b6, under Apache-2.0. See [notice](licenses/JIUMI_NOTICE.md) and [license](licenses/JIUMI_LICENSE).

## preview.4 连接修复 / Connection fixes

应用管理与监测服务分别使用按 Android 用户区分的稳定 Shizuku tag。进程后缀不用于服务身份区分。修复两边因同一组件、不同版本号而互相替换的问题，停止监测不会移除管理服务。监测支持连接超时及最多三次退避重连；Shizuku 重启后重新绑定。管理服务连接超时后可点击状态重试，避免无限显示“连接中”。

包名校验支持真实存在的单段系统包名，如 android、oplus，同时拒绝空白、Shell 元字符和命令选项。仍按精确包名与 Android 用户筛选记录。

Management and monitoring bind independent, stable, per-user Shizuku tags. Process suffixes do not distinguish service identity. This prevents version changes and monitoring teardown from replacing or removing management. Binding times out and retries use a bounded backoff. Monitoring rebinds after Shizuku restarts. Single-segment system package names are accepted without accepting whitespace or shell syntax.

SDK identity behavior verified from the upstream [connection cache](https://github.com/RikkaApps/Shizuku-API/blob/master/api/src/main/java/rikka/shizuku/ShizukuServiceConnections.java).
