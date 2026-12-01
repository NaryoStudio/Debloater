package com.naryo.debloater

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.Executor

/**
 * A bounded, acknowledged AppOps event queue inside the Shizuku user service.
 * Listener compatibility researched from Jiumi (Apache-2.0); see docs/licenses/JIUMI_NOTICE.md.
 */
internal object BehaviorLive {
    private val sessions = mutableMapOf<String, Session>()

    @Synchronized fun read(context: Context, name: String, user: Int, acknowledgement: String): String {
        require(packageNamePattern.matches(name) && user >= 0)
        val key = "$user:$name"
        val session = sessions[key] ?: run {
            check(sessions.size < 8) { "Too many monitored packages" }
            Session(context, name, user).also { sessions[key] = it }
        }
        return session.read(acknowledgement)
    }

    @Synchronized fun stop(name: String, user: Int) { sessions.remove("$user:$name")?.stop() }

    private class Session(private val context: Context, private val name: String, private val user: Int) {
        private val manager = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        private val epoch = UUID.randomUUID().toString()
        private val queue = java.util.ArrayDeque<JSONObject>()
        private val lock = Any()
        private val registrations = mutableListOf<Pair<Any, String>>()
        private var sequence = 0L
        private var dropped = 0
        @Volatile var lastRead = SystemClock.elapsedRealtime()
        @Volatile private var callbackFailed = false
        @Volatile private var closed = false
        private var fallback = ""
        private val baseline = JSONArray()
        private val since = System.currentTimeMillis()

        init {
            try {
                if (android.os.Build.VERSION.SDK_INT < 30) throw UnsupportedOperationException("Live AppOps requires Android 11+")
                check(context.checkSelfPermission("android.permission.WATCH_APPOPS") == PackageManager.PERMISSION_GRANTED) {
                    "WATCH_APPOPS unavailable"
                }
                val ops = AppOpsManager::class.java.fields.filter { it.name.startsWith("OPSTR_") && it.type == String::class.java }
                    .mapNotNull { runCatching { it.get(null) as? String }.getOrNull() }.distinct()
                    .filter { runCatching { code(it) >= 0 }.getOrDefault(false) }
                check(ops.isNotEmpty()) { "No supported AppOps" }
                val notedType = Class.forName("android.app.AppOpsManager\$OnOpNotedListener")
                val noted = listener(notedType) { method, args ->
                    if (method != "onOpNoted") return@listener
                    val call = LiveNote.parse(args)
                    if (call.flags != null && call.flags and 1 == 0) return@listener
                    val op = if (call.op is String) call.op else AppOpsManager::class.java
                        .getMethod("opToPublicName", Int::class.javaPrimitiveType).invoke(null, call.op) as String
                    append(op, call.uid, call.pkg, call.mode != 0, "noted")
                }
                val start = AppOpsManager::class.java.methods.first {
                    it.name == "startWatchingNoted" && it.parameterTypes.size == 2 && it.parameterTypes[1] == notedType
                }
                val values: Any = if (start.parameterTypes[0] == IntArray::class.java) ops.map { code(it) }.toIntArray() else ops.toTypedArray()
                start.invoke(manager, values, noted)
                registrations += noted to "stopWatchingNoted"

                val activeType = AppOpsManager.OnOpActiveChangedListener::class.java
                val active = listener(activeType) { method, args ->
                    if (method != "onOpActiveChanged") return@listener
                    if (args.firstOrNull { it is Boolean } != true) return@listener
                    append(args[0] as String, args[1] as Int, args[2] as? String, false, "active_start")
                }
                AppOpsManager::class.java.getMethod("startWatchingActive", Array<String>::class.java, Executor::class.java, activeType)
                    .invoke(manager, ops.toTypedArray(), Executor { it.run() }, active)
                registrations += active to "stopWatchingActive"

                // Import only records older than listener registration, avoiding overlap with live events.
                runCatching { JSONObject(BehaviorSnapshot.read(context, name, user)).getJSONArray("events") }.onSuccess { rows ->
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (row.getLong("at") < since) baseline.put(row.put("retained", true))
                    }
                }
            } catch (error: Exception) {
                fallback = (error.cause?.message ?: error.message ?: error.javaClass.simpleName).take(600)
                unregister()
            }
        }

        private fun code(op: String): Int = AppOpsManager::class.java
            .getMethod("strOpToOp", String::class.java).invoke(null, op) as Int

        private fun listener(type: Class<*>, callback: (String, Array<out Any?>) -> Unit): Any =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.getOrNull(0)
                    "toString" -> "DebloaterAppOps"
                    else -> {
                        if (method.returnType == Void.TYPE && args != null && !closed) {
                            try { callback(method.name, args) } catch (_: Exception) { callbackFailed = true }
                        }
                        null
                    }
                }
            }

        private fun append(op: String, uid: Int, pkg: String?, denied: Boolean, kind: String) {
            if (closed || pkg != name || uid / 100000 != user) return
            synchronized(lock) {
                if (closed) return
                val seq = ++sequence
                if (queue.size >= 2048) { queue.removeFirst(); dropped++ }
                queue.addLast(JSONObject().put("pkg", name).put("uid", uid).put("op", op)
                    .put("at", System.currentTimeMillis()).put("background", false).put("stateKnown", false)
                    .put("denied", denied).put("source", "live").put("kind", kind)
                    .put("eventKey", "$epoch:$seq").put("seq", seq))
            }
        }

        fun read(acknowledgement: String): String {
            lastRead = SystemClock.elapsedRealtime()
            if (callbackFailed || registrations.size != 2) {
                unregister()
                return JSONObject(BehaviorSnapshot.read(context, name, user))
                    .put("fallback", fallback.ifBlank { "Listener callback unsupported" }).toString()
            }
            synchronized(lock) {
                val prefix = "$epoch:"
                if (acknowledgement.startsWith(prefix)) {
                    val ack = acknowledgement.removePrefix(prefix).toLongOrNull()
                    if (ack != null && ack <= sequence) {
                        while (queue.isNotEmpty() && queue.first().getLong("seq") <= ack) queue.removeFirst()
                    }
                }
                val events = JSONArray()
                for (i in 0 until baseline.length()) events.put(baseline.getJSONObject(i))
                var last = 0L
                for (e in queue.take(256)) { events.put(e); last = e.getLong("seq") }
                return JSONObject().put("events", events).put("source", "appops_live")
                    .put("ack", if(last > 0) "$epoch:$last" else acknowledgement)
                    .put("dropped", dropped).put("more", queue.size > 256).toString()
            }
        }

        private fun unregister() {
            closed = true
            for ((listener, method) in registrations) runCatching {
                val type = listener.javaClass.interfaces.first()
                AppOpsManager::class.java.getMethod(method, type).invoke(manager, listener)
            }
            registrations.clear()
        }
        fun stop() { closed = true; unregister(); synchronized(lock) { queue.clear() } }
    }
}
