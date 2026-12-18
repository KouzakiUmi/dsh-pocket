package io.github.kouzakiumi.dsh_pocket.runtime

/** Shared preparation for PRoot and the engines that translate its guest command.
 * Only manifest values are templates. Never interpolate user-provided environment
 * values or reinterpret a literal extra mount as an argument template. */
class NativeGuestTemplate(private val variables: Map<String, String>) {
    data class Launch(val argv: List<String>, val hostExtras: Map<String, String>)

    fun expand(value: String): String {
        if ('{' !in value) return value
        return variables.entries.fold(value) { text, (key, replacement) -> text.replace(key, replacement) }
    }

    fun assemble(
        template: List<String>,
        binds: List<String>,
        sameBind: String,
        guest: Map<String, String>,
        overlay: (String) -> String,
    ): Launch {
        check(template.isNotEmpty()) { "runtime manifest has no launch.argv" }
        val result = ArrayList<String>(template.size + 2 * binds.size + guest.size)
        var guestPlaced = false
        var bindsPlaced = false
        for (arg in template) {
            if (!bindsPlaced && arg == "/usr/bin/env") {
                val seen = HashSet<String>()
                for (bind in binds) {
                    if (!seen.add(bind) || expand(bind) == sameBind) continue
                    result.add("-b")
                    result.add(bind)
                }
                bindsPlaced = true
            }
            if (arg == "{GUEST_ENV}") {
                for ((key, value) in guest) result.add("$key=$value")
                guestPlaced = true
            } else {
                // Only the profile placeholder and the legacy entry can take
                // app overlays. Avoid scanning every path and env var per patch.
                val candidate = if ("{DSH_PROFILE_ARGS}" in arg || "/usr/local/bin/dsh web " in arg)
                    overlay(arg) else arg
                result.add(expand(candidate))
            }
        }
        return Launch(result, if (guestPlaced) emptyMap() else guest)
    }
}
