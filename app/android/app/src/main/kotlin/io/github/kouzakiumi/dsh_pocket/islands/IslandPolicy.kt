package io.github.kouzakiumi.dsh_pocket.islands

/** Display and memory limits for embedded WebViews. */
object IslandPolicy {
    /** `ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW`: from here up the host can drop hidden pages. */
    const val TRIM_LOW = 10

    /** `TRIM_MEMORY_COMPLETE` (deprecated as a constant, still sent): what `onLowMemory` maps to. */
    const val TRIM_COMPLETE = 80

    /** Android's text zoom range for a WebView, percent. */
    fun textZoom(percent: Int): Int = percent.coerceIn(50, 300)

    /** UI_HIDDEN is a lifecycle signal, not evidence of memory pressure. */
    fun forwardsTrim(level: Int): Boolean = level >= TRIM_LOW && level != 20
}
