# Android E2E

每次 main / release / publish / tag / PR 构建都会先编译测试用 Debug APK 和独立 instrumentation APK，再在 Android 15（API 35）Google APIs x86_64 模拟器中运行实际应用与固定版本的官方 Shizuku v13.6.0。E2E 通过后，才生成和签名可下载的 Release APK。

## 覆盖路径

1. 启动应用，等待真实 Shizuku 管理服务连接，执行只读用户查询。
2. 搜索 Debloater 并通过界面进入应用详情和应用行为页。
3. 通过界面开启 Shizuku 监测，等待一次真实成功采集。
4. 确认管理 Binder 未死亡、未被替换，且仍能执行查询。
5. 应用退后台再回到前台，确认连接与监测仍在。
6. 停止监测，确认管理 Binder 保持不变。
7. 再次开启和停止，检查服务解绑后的再次绑定。

测试使用系统 Instrumentation / UiAutomation，无第三方测试运行时依赖。UI 操作用实际无障碍节点完成，并通过真实 Binder 查询验证连接状态。没有 mock Shizuku，没有停用或卸载系统应用，也不使用用户账号或个人数据。

失败会阻止 Release 构建与签名，并将 instrumentation 输出、logcat、服务状态及截图保存为 Actions 的 E2E-results。编译失败不会伪装成 E2E 成功。日志必须含 DEBLOATER_E2E_PASS 与成功退出码。

## 边界

模拟器验证不等于 ColorOS / KernelSU 真机验证，也不能证明每个厂商都允许实时 AppOps。首版 E2E 使用官方模拟器上的 shell（UID 2000）启动 Shizuku，覆盖连接隔离与完整 UI 路径；直接 Root、无线 ADB 配对和所有隐私事件类别需要额外测试。具体 Android 17 / ColorOS 17 表现仍需真机回归。

Every build compiles test APKs, runs the real app and pinned official Shizuku on an API 35 emulator, and only then builds/signs release artifacts. Tests cover launch, search, detail navigation, monitoring, foreground return, stop/restart and management Binder identity/liveness. Results and screenshots are retained in Actions. This does not replace OEM-device testing or validate every AppOps category.
