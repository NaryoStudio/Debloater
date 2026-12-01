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
import org.json.JSONObject

/** Explicit, user-started monitoring. Never restarts silently after process death/reboot. */
class BehaviorMonitorService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var remote: IPackageService? = null
    private var bound = false
    @Volatile private var binding = false
    private var listening = false
    private val retry = ServiceRetryPolicy()
    private var reconnectScheduled = false
    private val rebind: Runnable = Runnable { reconnectScheduled = false; bindCollector() }
    private val bindingTimeout: Runnable = Runnable {
        if(binding && remote == null && !stopped) {
            binding = false
            if(bound) runCatching { Shizuku.unbindUserService(args, connection, false) }
            bound = false
            setAll("disconnected")
            scheduleReconnect()
        }
    }
    private val binderReceived = Shizuku.OnBinderReceivedListener {
        main.post {
            if(!stopped) {
                retry.reset()
                bindCollector()
            }
        }
    }
    private val binderDead = Shizuku.OnBinderDeadListener {
        main.post {
            if(!stopped) {
                remote = null
                binding = false
                bound = false
                main.removeCallbacks(bindingTimeout)
                main.removeCallbacks(rebind)
                reconnectScheduled = false
                setAll("disconnected")
            }
        }
    }
    @Volatile private var stopped = false
    private val acknowledgements = mutableMapOf<String, String>()
    private val nextRead = mutableMapOf<String, Long>()
    private var knownTargets = emptySet<String>()
    private val started = System.currentTimeMillis()
    private val store by lazy { BehaviorStore(this) }
    private val args by lazy { Shizuku.UserServiceArgs(ComponentName(this, PackageService::class.java))
        .tag(UserServiceIdentity.monitoring(android.os.Process.myUserHandle().hashCode()))
        .processNameSuffix("behavior_service").daemon(false).version(UserServiceIdentity.VERSION) }
    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if(stopped) return
            main.removeCallbacks(bindingTimeout)
            main.removeCallbacks(rebind)
            reconnectScheduled = false
            retry.connected(android.os.SystemClock.elapsedRealtime())
            binding = false
            remote = IPackageService.Stub.asInterface(binder)
            setAll("connecting")
        }
        override fun onServiceDisconnected(name: ComponentName) {
            if(stopped) return
            remote = null
            binding = false
            main.removeCallbacks(bindingTimeout)
            setAll("disconnected")
            scheduleReconnect()
        }
    }
    private fun scheduleReconnect() {
        if(stopped || reconnectScheduled) return
        val delay = retry.nextDelay(android.os.SystemClock.elapsedRealtime()) ?: return
        reconnectScheduled = true
        main.postDelayed(rebind,delay)
    }
    private fun bindCollector() {
        if(stopped || binding || remote != null) return
        if(!runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) {
            setAll("disconnected")
            return
        }
        try {
            binding = true
            setAll("connecting")
            Shizuku.bindUserService(args, connection)
            bound = true
            main.removeCallbacks(bindingTimeout)
            main.postDelayed(bindingTimeout,10_000)
        } catch(error: Exception) {
            binding = false
            targets(this).forEach { state(it,"disconnected",error.message.orEmpty().take(1000)) }
            scheduleReconnect()
        }
    }
    private fun state(name: String, state: String, detail: String = "", source: String = "", success: Boolean = false) {
        val edit = preferences(this).edit().putString("state_$name", state).putString("detail_$name", detail)
        if(source.isNotBlank()) edit.putString("source_$name", source)
        if(success) edit.putLong("last_$name", System.currentTimeMillis())
        edit.apply()
    }
    private fun setAll(value: String) { targets(this).forEach { state(it, value) } }
    private val tick = object : Runnable {
        override fun run() {
            if(stopped) return
            val names = targets(this@BehaviorMonitorService)
            if(names.isEmpty()) { stopSelf(); return }
            executor.execute {
                val user = android.os.Process.myUserHandle().hashCode()
                for(name in knownTargets - names) {
                    runCatching { remote?.execute("behavior-stop", JSONObject().put("pkg",name).toString(), user, "en") }
                    acknowledgements.remove(name)
                    nextRead.remove(name)
                    state(name, "stopped")
                }
                knownTargets = names
                for(name in names) {
                    if(stopped || name !in targets(this@BehaviorMonitorService)) continue
                    if(android.os.SystemClock.elapsedRealtime() < (nextRead[name] ?: 0L)) continue
                    nextRead[name] = android.os.SystemClock.elapsedRealtime() + 15_000
                    if(android.os.Build.VERSION.SDK_INT < 29) { state(name,"unsupported"); continue }
                    try {
                        val route = preferences(this@BehaviorMonitorService).getString("route", "shizuku")
                        val result = if(route == "root") RootShell.behavior(this@BehaviorMonitorService, name)
                        else {
                            val service = remote
                            if(service == null) {
                                nextRead[name] = android.os.SystemClock.elapsedRealtime() + 1000
                                state(name,if(binding) "connecting" else "disconnected")
                                continue
                            }
                            service.execute("behavior-live", JSONObject().put("pkg",name)
                                .put("ack",acknowledgements[name].orEmpty()).toString(), user, "en")
                        }
                        if(result.getInt("exit") != 0 || result.getBoolean("truncated") || result.getBoolean("timedOut")) {
                            state(name, result.getString("state","error"), result.getString("output").orEmpty().take(1000))
                            continue
                        }
                        val text = result.getString("stdout", result.getString("output").orEmpty())
                        val data = JSONObject(text)
                        if(stopped || name !in targets(this@BehaviorMonitorService)) continue
                        store.importSnapshot(name, text, started)
                        // Acknowledge only after the local transaction commits; failed imports replay safely.
                        acknowledgements[name] = data.optString("ack")
                        val live = data.optString("source") == "appops_live"
                        val limited = data.optInt("dropped") > 0
                        state(name, if(limited) "limited" else if(live) "live" else "snapshot",
                            if(route == "root") "root_snapshot" else data.optString("fallback"),
                            if(live) "live" else "snapshot", true)
                        nextRead[name] = android.os.SystemClock.elapsedRealtime() +
                            if(data.optBoolean("more")) 200L else if(live) 3000L else 15000L
                    } catch(e: Exception) {
                        val cause = e.cause ?: e
                        val code = when(cause) {
                            is android.os.DeadObjectException -> "disconnected"
                            is NoSuchMethodException, is ClassNotFoundException, is UnsupportedOperationException -> "unsupported"
                            else -> "error"
                        }
                        state(name, code, cause.message.orEmpty().take(1000))
                        if(cause is android.os.DeadObjectException) main.post {
                            if(!stopped) { remote = null; binding = false; scheduleReconnect() }
                        }
                    }
                }
                if(!stopped) main.postDelayed(this, 1000)
            }
        }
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
        setAll("connecting")
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("behavior", getString(R.string.behavior_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BehaviorMonitorService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(93, Notification.Builder(this, "behavior").setSmallIcon(R.drawable.ic_behavior)
            .setContentTitle(getString(R.string.behavior_title)).setContentText(getString(R.string.behavior_notification))
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null, getString(R.string.behavior_stop_all), stop).build()).build())
        if(preferences(this).getString("route", "shizuku") != "root") {
            listening = true
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addBinderReceivedListenerSticky(binderReceived)
            bindCollector()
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
        if(listening) {
            Shizuku.removeBinderReceivedListener(binderReceived)
            Shizuku.removeBinderDeadListener(binderDead)
        }
        // The monitoring tag is distinct from management, so removal cannot stop app management.
        if(bound) runCatching { Shizuku.unbindUserService(args, connection, true) }
        remote = null
        binding = false
        executor.execute { store.close() }
        executor.shutdown()
        setAll("stopped")
        super.onDestroy()
    }
    companion object {
        @Volatile var running = false
            private set
        fun preferences(context: Context) = context.getSharedPreferences("behavior", MODE_PRIVATE)
        fun targets(context: Context): Set<String> = preferences(context).getStringSet("targets", emptySet()).orEmpty().toSet()
    }
}
