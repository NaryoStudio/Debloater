package com.naryo.debloater

/** Shizuku caches connections by tag (or component class), not by process suffix. */
internal object UserServiceIdentity {
    const val VERSION = 13
    @JvmStatic fun management(user: Int): String {
        require(user >= 0)
        return "com.naryo.debloater.management.u$user"
    }
    @JvmStatic fun monitoring(user: Int): String {
        require(user >= 0)
        return "com.naryo.debloater.monitoring.u$user"
    }
}

/** A crashed user service must not trigger an unlimited bind/replace loop. */
internal class ServiceRetryPolicy {
    private var failures = 0
    private var connectedAt = -1L
    fun connected(now: Long) { connectedAt = now }
    fun reset() { failures = 0; connectedAt = -1L }
    fun nextDelay(now: Long): Long? {
        if(connectedAt >= 0 && now - connectedAt >= 30_000L) failures = 0
        connectedAt = -1L
        val delays = longArrayOf(1000L,2000L,4000L)
        if(failures >= delays.size) return null
        return delays[failures++]
    }
}
