package com.naryo.debloater

/** Reject unknown layouts instead of silently attributing access to the wrong app. */
internal data class LiveNote(val op: Any, val uid: Int, val pkg: String?, val flags: Int?, val mode: Int) {
    companion object {
        fun parse(args: Array<out Any?>): LiveNote {
            require(args.size == 4 || args.size == 6 || args.size == 7) { "Unsupported AppOps callback layout" }
            val op = requireNotNull(args[0])
            require(op is Int || op is String)
            return LiveNote(op, args[1] as Int, args[2] as String?,
                if(args.size == 4) null else args[args.size-2] as Int, args.last() as Int)
        }
    }
}
