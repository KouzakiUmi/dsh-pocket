package io.github.kouzakiumi.dsh_pocket.runtime

/**
 * Pure planning for one shared guest launch (PRoot, Direct and tawcroot):
 * effective guest environment, template expansion, binds, host environment and the
 * ordered app overlays. Android/engine-specific side effects are supplied as hooks.
 *
 * Preserve the historical order: safe profile selection, phone, search, auth,
 * speech, local web defaults, then the mobile skill hook. Never interprets
 * user-provided environment values as templates.
 */
object NativeGuestLaunch {
    data class Overlay(
        val profile: (String) -> String?,
        val phone: (String) -> String?,
        val search: (String) -> String?,
        val auth: (String) -> String?,
        val speech: (String) -> String?,
        val localWeb: (String) -> String?,
        val prepareLocalWeb: (String) -> String,
    )

    data class Request(
        val variables: Map<String, String>,
        val launchArgv: List<String>,
        val binds: List<String>,
        val sameBind: String,
        val rootPath: String,
        val guestEnv: Map<String, String>,
        val direct: Boolean,
        val safe: Boolean,
        val phone: Boolean,
        val phoneMounted: Boolean = false,
        val rootRelease: Boolean,
        val companionOptIn: () -> Boolean,
        val searchOverlay: Boolean,
        val searchFilePresent: () -> Boolean,
        val authOverlay: Boolean,
        val authFilePresent: () -> Boolean,
        val speechOverlay: Boolean,
        val speechFilePresent: () -> Boolean,
        val prootNodeOptions: (String?) -> String,
        val launchEnv: Map<String, String>,
        val hostDirectory: String,
        val tmpDirectory: String,
        val androidRoot: String?,
        val androidData: String?,
        val overlay: Overlay,
    )

    data class Plan(
        val argv: List<String>,
        val hostEnv: Map<String, String>,
        val hostExtras: Map<String, String>,
        val guestEnv: Map<String, String>,
        val phoneMounted: Boolean,
    )

    /**
     * Guest environment as `env -i` sees it: caller values first, then runtime
     * identity, PRoot resolver options, and the optional companion suppression.
     */
    fun guestEnvironment(
        guestEnv: Map<String, String>,
        rootPath: String,
        direct: Boolean,
        rootRelease: Boolean,
        safe: Boolean,
        companionOptIn: () -> Boolean,
        prootNodeOptions: (String?) -> String,
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>(guestEnv)
        result["DSH_GO_RUNTIME_ROOT"] = rootPath
        result["DSH_GO_STARTUP_TIMING"] = "1"
        if (!direct) result["NODE_OPTIONS"] = prootNodeOptions(guestEnv["NODE_OPTIONS"])
        if (rootRelease && (safe || !companionOptIn())) result["DSH_ROOT_NO_COMPANION"] = "1"
        return result
    }

    fun plan(request: Request): Plan {
        val template = NativeGuestTemplate(request.variables)
        val guestEnv = guestEnvironment(
            request.guestEnv,
            request.rootPath,
            request.direct,
            request.rootRelease,
            request.safe,
            request.companionOptIn,
            request.prootNodeOptions,
        )

        var profileSelected = false
        var mounted = request.phoneMounted
        var personalWebPending = !request.safe && request.rootRelease
        // Only overlays successfully prepared for this launch; cleanup may leave an old file behind.
        // Also require the file in place (a missing --patch file stops DSH).
        var searchPending = !request.safe && request.searchOverlay && request.searchFilePresent()
        // Subscription sign-in: the same rule for the auth bridge overlay.
        var authPending = !request.safe && request.authOverlay && request.authFilePresent()
        // On-device voice input: the recognizer's phone settings, same rule.
        var speechPending = !request.safe && request.speechOverlay && request.speechFilePresent()

        val launch = template.assemble(
            request.launchArgv, request.binds, request.sameBind, guestEnv,
        ) { arg ->
            val selected = request.overlay.profile(arg)
            if (selected != null) profileSelected = true
            // Phone control: add its --patch overlay to `dsh web` (never in safe mode).
            val withPhone = if (request.phone && !request.safe && !mounted) request.overlay.phone(selected ?: arg) else null
            if (withPhone != null) mounted = true
            val withSearch = if (searchPending) request.overlay.search(withPhone ?: selected ?: arg) else null
            if (withSearch != null) searchPending = false
            val withAuth = if (authPending) request.overlay.auth(withSearch ?: withPhone ?: selected ?: arg) else null
            if (withAuth != null) authPending = false
            val withSpeech = if (speechPending) request.overlay.speech(withAuth ?: withSearch ?: withPhone ?: selected ?: arg) else null
            if (withSpeech != null) speechPending = false
            val candidate = withSpeech ?: withAuth ?: withSearch ?: withPhone ?: selected ?: arg
            val withLocalWeb = if (personalWebPending) request.overlay.localWeb(candidate) else null
            if (withLocalWeb != null) personalWebPending = false
            if (withLocalWeb != null) request.overlay.prepareLocalWeb(withLocalWeb) else candidate
        }
        check(!request.safe || profileSelected) { "safe mode: this runtime's launch command has no `dsh web` to replace" }
        check(!personalWebPending) { "unable to apply local web defaults to this runtime" }

        val hostEnv = LinkedHashMap<String, String>()
        hostEnv["PATH"] = "/system/bin:/system/xbin"
        hostEnv["HOME"] = request.hostDirectory
        hostEnv["TMPDIR"] = request.tmpDirectory
        hostEnv["ANDROID_ROOT"] = request.androidRoot ?: "/system"
        hostEnv["ANDROID_DATA"] = request.androidData ?: "/data"
        hostEnv["PROOT_TMP_DIR"] = request.tmpDirectory
        request.launchEnv.forEach { (key, value) -> hostEnv[key] = template.expand(value) }
        hostEnv.putAll(launch.hostExtras)

        return Plan(
            argv = launch.argv,
            hostEnv = hostEnv,
            hostExtras = launch.hostExtras,
            guestEnv = guestEnv,
            phoneMounted = mounted,
        )
    }
}
