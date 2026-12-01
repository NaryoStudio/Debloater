# v0.9.3 应用行为 / App activity

> 开发预览版，尚未合入 main。Development preview; not merged into main.

## 中文

进入应用详情 → 记录与诊断 → 应用行为，点击“开启此应用监测”。可以通过已授权的 Shizuku 启动采样；应用自身获得 Root 授权时，也可以选择 Root。Root 模式通过已验证的 su 环境运行只读采集，不需要 Shizuku。以 Root 启动的 Shizuku 也能使用 Shizuku 通道。

- 主动监测最多 8 个应用，每轮结束后约 15 秒采样一次。服务会显示通知，可随时全部停止。
- AppOps 返回系统保留的最近前台访问、后台访问及拒绝时间。只统计 SELF 归因，不将代理访问重复归给目标应用。
- 精确时间戳与 UID、操作类型、前后台、拒绝状态组成去重键。重复采样不会增加记录数。
- 监测之前的系统记录标为“本次监测前的系统保留记录”，不冒充实时捕获。
- 本次、今天、7 天、30 天筛选，分类点击联动图表和时间轴。时间轴自动加载更多。
- 拒绝记录不推断前后台。持续运行的操作不会虚构为每次采样一次访问。
- 本地数据库与最近 50 条管理/Shell 操作日志分开。保存最多 30 天、全局上限 50,000 条。当前窗口最多查询最新 5,000 条，超过时不代表完整统计。
- 无记录、无法采集和监测停止有独立提示。空白图表不证明没有行为。快照可能漏掉两次采样之间的重复访问，记录数只代表观察下限。
- 进程被系统结束、手机重启或应用升级后不会自动开始监测。请重新开启。授权断开后显示错误，恢复连接后重新开启监测。
- 清除本地记录不会清除 Android 的 AppOps 记录，因此采样开启时可能重新导入。

### 当前范围

支持位置、摄像头、麦克风、剪贴板、联系人与账户、短信、电话信息、日历、文件与媒体、传感器与运动、附近设备及其他 AppOps 分类。类别是否有数据由系统提供的 AppOps 决定。

本预览不包含 Perfetto、网络连接/域名监测、完整 AppOps 历史计数或独立无线 ADB 配对。不会声称与揪咪覆盖完全一致。需在实际 ColorOS 17 / Android 17 设备核实隐藏 API 与厂商权限限制，构建检查无法替代设备验证。

## English

Open an app → Records and diagnostics → App activity → Start monitoring this app. Choose authorized Shizuku, or Root when the app itself has verified Root access. Root uses the verified su environment to run a read-only snapshot process without Shizuku. Root-started Shizuku also works through the Shizuku route.

Monitoring is opt-in, limited to eight selected apps, and samples about 15 seconds after each round. A foreground notification allows stopping all monitoring. No automatic restart after reboot, process death or upgrade.

AppOps exposes retained foreground, background and rejection timestamps. SELF attribution avoids counting proxy accesses for the target. Exact timestamp/UID/operation/state keys deduplicate repeated reads. Entries before the monitoring session are labelled as Android-retained. Rejection state is unknown. Continuous operations are not counted once per poll.

Session, today, seven-day and thirty-day filters share category selection, a bucket chart and an automatically paged timeline. The separate local database retains at most 30 days and 50,000 rows globally. The UI queries at most the newest 5,000 rows per window. The existing last-50 management/Shell history remains independent.

Counts are lower bounds. Repeated accesses between samples can be missed. Empty periods are not evidence of inactivity. Connection errors, stopped monitoring and missing coverage are reported explicitly. Clearing local data does not erase system AppOps data and retained entries may be imported again.

This preview does not include Perfetto, network/domain monitoring, full historical AppOps counters or built-in wireless ADB pairing. Actual coverage must be checked on the target Android/ColorOS version; successful compilation does not establish device compatibility.

## Design provenance

The AppOps/shell collection approach was researched from [Jiumi](https://github.com/ybblab/Jiumi), reviewed at commit `ba27a408601dafdcd3af55181861536fd18af4b6`. This preview uses a separate Debloater implementation and does not bundle Jiumi source or binaries.
