package com.naryo.debloater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** Explicit, user-started monitoring. Never restarts silently after process death/reboot. */
class BehaviorMonitorService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var remote: IPackageService? = null
    private var bound = false
    @Volatile private var stopped = false
    private val started = System.currentTimeMillis()
    private val store by lazy { BehaviorStore(this) }
    private val args by lazy { Shizuku.UserServiceArgs(ComponentName(this, PackageService::class.java))
        .processNameSuffix("behavior_service").daemon(false).version(11) }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { remote = IPackageService.Stub.asInterface(binder) }
        override fun onServiceDisconnected(name: ComponentName) { remote = null; report(getString(R.string.behavior_connection_lost)) }
    }
    private val tick = object : Runnable {
        override fun run() {
            if(stopped) return
            val names = targets(this@BehaviorMonitorService)
            if(names.isEmpty()) { stopSelf(); return }
            executor.execute {
                for(name in names) {
                    if(stopped || name !in targets(this@BehaviorMonitorService)) continue
                    try {
                        val result = when(preferences(this@BehaviorMonitorService).getString("route", "shizuku")) {
                            "root" -> RootShell.behavior(this@BehaviorMonitorService, name)
                            else -> {
                                val service = remote ?: error(getString(R.string.behavior_connection_lost))
                                service.execute("behavior-snapshot", name, android.os.Process.myUserHandle().hashCode(), "en")
                            }
                        }
                        check(result.getInt("exit") == 0 && !result.getBoolean("truncated") && !result.getBoolean("timedOut")) {
                            result.getString("output").orEmpty().take(600)
                        }
                        if(!stopped && name in targets(this@BehaviorMonitorService)) store.importSnapshot(name, result.getString("stdout", result.getString("output").orEmpty()), started)
                        report(getString(R.string.behavior_collecting), name)
                    } catch(e: Exception) { report(getString(R.string.behavior_unavailable) + "\n" + (e.cause?.message ?: e.message).orEmpty().take(600), name) }
                }
                if(!stopped) main.postDelayed(this, 15_000)
            }
        }
    }
    private fun report(text: String, name: String? = null) {
        val edit = preferences(this).edit().putString("status", text)
        if(name == null) targets(this).forEach { edit.putString("status_$it",text) }
        else edit.putString("status_$name",text)
        edit.apply()
    }
    override fun attachBaseContext(base: Context) {
        val selected = base.getSharedPreferences("settings", MODE_PRIVATE).getString("language", "system")
        val lang = if(selected == "system") base.resources.configuration.locales[0].language else selected
        val config = android.content.res.Configuration(base.resources.configuration).apply {
            setLocale(if(lang == "zh") java.util.Locale.SIMPLIFIED_CHINESE else java.util.Locale.ENGLISH)
        }
        super.attachBaseContext(base.createConfigurationContext(config))
    }
    override fun onCreate() {
        super.onCreate()
        running = true
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("behavior", getString(R.string.behavior_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BehaviorMonitorService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(93, Notification.Builder(this, "behavior").setSmallIcon(R.drawable.ic_behavior)
            .setContentTitle(getString(R.string.behavior_title)).setContentText(getString(R.string.behavior_notification))
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null, getString(R.string.behavior_stop_all), stop).build()).build())
        if(preferences(this).getString("route", "shizuku") != "root") {
            runCatching {
                check(Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)
                Shizuku.bindUserService(args, connection)
                bound = true
            }.onFailure { report(getString(R.string.behavior_connection_lost)) }
        }
        main.postDelayed(tick, 1000)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if(intent?.action == "stop") {
            preferences(this).edit().remove("targets").apply()
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        stopped = true
        running = false
        main.removeCallbacksAndMessages(null)
        if(bound) runCatching { Shizuku.unbindUserService(args, connection, true) }
        executor.execute { store.close() }
        executor.shutdown()
        report(getString(R.string.behavior_stopped))
        super.onDestroy()
    }
    companion object {
        @Volatile var running = false
            private set
        fun preferences(context: Context) = context.getSharedPreferences("behavior", MODE_PRIVATE)
        fun targets(context: Context): Set<String> = preferences(context).getStringSet("targets", emptySet()).orEmpty().toSet()
    }
}
