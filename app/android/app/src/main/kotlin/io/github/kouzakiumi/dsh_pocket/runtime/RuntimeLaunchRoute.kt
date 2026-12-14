package io.github.kouzakiumi.dsh_pocket.runtime

/** Ownership is selected once per request, independently of the profile's failure policy. */
internal object RuntimeLaunchRoute {
    fun rootEnabled(saved: Boolean?): Boolean = saved ?: false

    // The existing rescue profile requires PRoot. This is a profile choice, never a Root failure fallback.
    fun personalRoot(enabled: Boolean, safe: Boolean): Boolean = enabled && !safe
}
