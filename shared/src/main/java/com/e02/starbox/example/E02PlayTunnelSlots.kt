package com.e02.starbox.example

/** Retains the ready tunnel and at most one replacement. Use under the wireless resource lock. */
internal class E02PlayTunnelSlots<T : Any> {
    var active: T? = null
        private set
    var pending: T? = null
        private set

    fun offer(tunnel: T): T? {
        val obsolete = pending
        pending = tunnel
        return obsolete
    }

    fun promote(tunnel: T): T? {
        check(pending === tunnel)
        val previous = active
        active = tunnel
        pending = null
        return previous
    }

    /** True only when this tunnel was owned and no other tunnel is still available. */
    fun retire(tunnel: T): Boolean {
        when {
            active === tunnel -> active = null
            pending === tunnel -> pending = null
            else -> return false
        }
        return active == null && pending == null
    }

    fun drain(): List<T> {
        val owned = listOfNotNull(active, pending)
        active = null
        pending = null
        return owned
    }
}
