package com.shilapi.xcertplay

/** Flyme swaps the top and bottom bars while the projection activity comes to the front. */
internal object FlymeProjectionWindow {
    fun height(width: Int, measured: Int, hideTop: Boolean, hideBottom: Boolean,
               stableTop: Int, stableBottom: Int): Int {
        if (width != 1920) return measured
        val top = stableTop.takeIf { it > 0 } ?: 72
        val bottom = stableBottom.takeIf { it > 0 } ?: 112
        val reserved = 1080 - measured
        if (reserved != 0 && reserved != top && reserved != bottom && reserved != top + bottom) return measured
        return 1080 - (if (hideTop) 0 else top) - (if (hideBottom) 0 else bottom)
    }
}
