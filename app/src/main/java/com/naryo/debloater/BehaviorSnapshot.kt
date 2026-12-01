package com.naryo.debloater

import android.app.AppOpsManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Reads timestamps retained by Android. A snapshot is never treated as a complete audit log. */
object BehaviorSnapshot {
    fun read(context: Context, name: String, user: Int = android.os.Process.myUserHandle().hashCode()): String {
        require(packageNamePattern.matches(name))
        check(android.os.Build.VERSION.SDK_INT >= 29) { "Android 10+ required" }
        val manager = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val api = AppOpsManager::class.java.getMethod("getPackagesForOps", Array<String>::class.java)
        val rows = api.invoke(manager, null as Any?) as? List<*> ?: emptyList<Any>()
        val events = JSONArray()
        for (row in rows.filterNotNull()) {
            val type = row.javaClass
            if (type.getMethod("getPackageName").invoke(row) != name) continue
            val uid = type.getMethod("getUid").invoke(row) as Int
            if (uid / 100000 != user) continue
            val ops = type.getMethod("getOps").invoke(row) as List<*>
            for (entry in ops.filterNotNull()) {
                val t = entry.javaClass
                val op = t.getMethod("getOpStr").invoke(entry) as String
                fun time(method: String): Long = (t.getMethod(method, Int::class.javaPrimitiveType)
                    .invoke(entry, 1) as Number).toLong() // OP_FLAG_SELF, exclude proxy attribution.
                val fg = time("getLastAccessForegroundTime")
                val bg = time("getLastAccessBackgroundTime")
                val denied = time("getLastRejectTime")
                fun add(at: Long, background: Boolean, rejected: Boolean) {
                    if (at > 0) events.put(JSONObject().put("pkg", name).put("uid", uid)
                        .put("op", op).put("at", at).put("background", background)
                        .put("denied", rejected))
                }
                add(fg, false, false)
                if (bg != fg) add(bg, true, false)
                add(denied, false, true)
            }
        }
        return JSONObject().put("events", events).put("source", "appops_snapshot")
            .put("at", System.currentTimeMillis()).toString()
    }
}

/** Entry point for the already authorized Root route. No network listener or exported IPC. */
object BehaviorSnapshotMain {
    @JvmStatic fun main(args: Array<String>) {
        try {
            android.os.Looper.prepareMainLooper()
            val thread = Class.forName("android.app.ActivityThread")
            val instance = thread.getDeclaredMethod("systemMain").invoke(null)
            val context = thread.getDeclaredMethod("getSystemContext").invoke(instance) as Context
            println(BehaviorSnapshot.read(context, args[0], args[1].toInt()))
        } catch (e: Throwable) {
            System.err.println(e.cause?.message ?: e.message ?: e.javaClass.simpleName)
            kotlin.system.exitProcess(1)
        }
    }
}
