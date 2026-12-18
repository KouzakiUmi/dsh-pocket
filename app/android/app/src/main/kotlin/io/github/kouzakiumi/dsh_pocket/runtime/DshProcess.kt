package io.github.kouzakiumi.dsh_pocket.runtime

import android.content.Context
import android.os.Process as AndroidProcess
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import io.github.kouzakiumi.dsh_pocket.phone.PhoneGuest
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Runs `dsh web` through proot, the optional direct glibc planner or the optional
 * tawcroot launcher, using the same composed manifest configuration. Reports ready
 * after the token and socket.
 */
class DshProcess(
    private val context: Context,
    private val manifest: RuntimeManifest,
    private val rootfs: File,
    private val listener: Listener,
) {
    interface Listener {
        /** Raw display line and a separate copy with streamed private-key bodies removed. */
        fun onLog(line: String, stream: String, storageLine: String = line)
        fun onReady(source: DshProcess, baseUrl: String, token: String)
        fun onExit(source: DshProcess, code: Int, expected: Boolean)
        /** Called under the process monitor: enqueue owner updates without waiting for its lock. */
        fun onStartupFailure(source: DshProcess)
        /** The start is busy turning PRoot's fake hard links into real files (true), or done (false). */
        fun onTidying(active: Boolean) {}
    }

    @Volatile private var process: Process? = null
    @Volatile private var stopping = false
    @Volatile private var expectedExit = false
    @Volatile private var readyReported = false
    @Volatile private var runGeneration = 0L
    private val startupSignal = CountDownLatch(1)
    @Volatile private var waiter: Thread? = null
    @Volatile private var stopper: Thread? = null
    // Share captured identities across launcher replacement within this app
    // process. Both capture and cleanup use the shared state's monitor.
    private val cleanupState by lazy {
        RuntimeProcessOwnership.cleanupState(rootfs.canonicalPath, AndroidProcess.myUid())
    }
    private val cleanupKnown get() = cleanupState.known
    var port: Int = DEFAULT_PORT
        private set

    @Volatile var startupError: String? = null
        private set

    @Volatile var startupTokenTimedOut: Boolean = false
        private set

    /** The launch command got the phone-control overlay (see [PhoneGuest.launchArg]). */
    var phoneMounted: Boolean = false
        private set

    /** Actual method for this process, fixed before it can be spawned. Safe mode stays proot. */
    var direct: Boolean = false
        private set

    /** This process runs under tawcroot ([TawcrootLaunch]); fixed before it can be spawned. */
    var tawc: Boolean = false
        private set

    /** True only once tawcroot-specific launch setup (dev-view or process spawn) begins. */
    @Volatile var tawcLaunchAttempted: Boolean = false
        private set

    @Volatile private var rootSession: PersonalRootSession? = null
    @Volatile private var ownedStop: OwnedEngineStop? = null
    val rootManaged: Boolean get() = rootSession != null
    val rootCleanupConfirmed: Boolean get() = rootSession?.cleanupConfirmed == true

    val launchDiagnostics = LaunchDiagnostics()
    val executionMode: String? get() = launchDiagnostics.currentMode(process?.isAlive == true)

    var directFallbackReason: String? = null
        private set

    /**
     * [binds] are extra proot `-b host:guest` mounts, inserted before the guest command.
     * [safe] boots the rescue profile instead of `web` (see [SafeMode.profileArg]).
     */
    fun start(guestEnv: Map<String, String>, binds: List<String> = emptyList(), safe: Boolean = false, phone: Boolean = false, directEngine: Boolean = false, directFailed: Boolean = false, searchOverlay: Boolean = false, authOverlay: Boolean = false, speechOverlay: Boolean = false, tawcEngine: Boolean = false, tawcFailed: Boolean = false, personalRoot: Boolean = false, onLaunchMethod: ((Boolean) -> Unit)? = null) {
        check(process == null) { "already started" }
        PersonalRootSession.requireIdle(File(context.filesDir, "runtime"))
        check(!personalRoot || !safe) { "personal root requires the normal profile" }
        // Personal Root owns the direct-chroot path; tawcroot remains the normal Direct option.
        val tawcWanted = tawcEngine && !safe && !personalRoot
        val tawcMissing = if (tawcWanted) TawcrootLaunch.unavailable(context.applicationInfo.nativeLibraryDir, android.os.Build.VERSION.SDK_INT) else null
        val tawcReady = tawcWanted && !tawcFailed && tawcMissing == null
        var selection = if (personalRoot) DirectLaunch.select(rootfs, requested = true, safe = false, failed = false)
            else if (tawcReady) DirectLaunch.select(rootfs, requested = true, safe = false)
            else DirectLaunch.select(rootfs, directEngine, safe, directFailed)
        // Only PRoot's fake hard links stand in the way: tidy them once no runtime process is left.
        val tidy = selection.fallbackReason == DirectLaunch.INCOMPATIBLE
        val cleanup = if (personalRoot) {
            val snapshot = processSnapshot()
            check(snapshot.observed && RuntimeProcessOwnership.owned(snapshot.records,
                setOf(rootfs.absolutePath, rootfs.canonicalPath), AndroidProcess.myPid(), cleanupKnown).isEmpty()) {
                "an existing runtime must be stopped before a root session"
            }
            CleanupResult(true, false)
        } else reapStrays(allowObservationGap = !selection.direct && !tidy)
        if (tidy && cleanup.complete) selection = tidyLinks(binds, personalRoot)
        check(!personalRoot || selection.direct) {
            "personal root direct preparation failed: ${selection.fallbackReason ?: "directNotSelected"}"
        }
        tawc = tawcReady && selection.direct && !personalRoot
        direct = selection.direct && !tawcReady
        directFallbackReason = selection.fallbackReason ?: when {
            personalRoot -> null
            tawcWanted && tawcFailed -> TawcrootLaunch.FAILED
            tawcMissing != null -> tawcMissing
            (directEngine || tawcEngine) && safe -> "safeRecovery"
            else -> null
        }
        val launchMode = if (personalRoot) "direct-chroot" else if (tawc) "tawcroot" else if (direct) "direct" else "proot"
        launchDiagnostics.selected(launchMode, directFallbackReason)
        check(!cleanup.ownedRemaining) { "runtime cleanup incomplete; stop the engine and retry" }
        if (!cleanup.complete) listener.onLog("[dsh-app] starting with incomplete process observation; no captured runtime identities remain", "system")
        if (!personalRoot) {
            val pidFile = File(rootfs, "tmp/dsh-web.pid")
            pidFile.delete() // never reuse a previous App-managed run's PID
            check(!java.nio.file.Files.exists(pidFile.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "cannot remove stale runtime pid file" }
        }
        port = pickPort()
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        if (cleanup.canPruneTemp) {
            val reclaimed = ProotTempFiles.prune(tmp) { pid -> processReader.uid(pid) == null }
            if (reclaimed.removed > 0) listener.onLog("[dsh-app] reclaimed ${reclaimed.removed} stale proot temporary directories", "system")
            if (reclaimed.incomplete) listener.onLog("[dsh-app] proot temporary cleanup incomplete; retained entries for a later start", "system")
        }
        val builder = prepareBuilder(guestEnv, binds, safe, phone, tmp, searchOverlay, authOverlay, speechOverlay,
            chroot = personalRoot, tidyTawcroot = true)

        readyReported = false
        val generation = synchronized(this) { ++runGeneration }
        if (directFallbackReason == DirectLaunch.INCOMPATIBLE) listener.onLog("[dsh-app] direct fallback: proot hard-link backing files need compatible launch; user preference and data retained", "system")
        if (directFallbackReason == DirectLaunch.FAILED) listener.onLog("[dsh-app] direct fallback: direct launch failed before with this runtime; turn Direct on again to retry", "system")
        if (directFallbackReason == TawcrootLaunch.FAILED) listener.onLog("[dsh-app] tawcroot fallback: tawcroot failed to start before with this runtime; turn tawcroot on again to retry", "system")
        listener.onLog("[dsh-app] launch method: ${if (personalRoot) "direct-chroot" else if (tawc) "tawcroot" else if (direct) "direct-glibc" else "proot"}${if ((directEngine || tawcEngine) && safe) " (safe recovery)" else ""}", "system")
        if (personalRoot) listener.onLog("[dsh-app] launching personal root session", "system")
        else listener.onLog("[dsh-app] launching ${builder.command().joinToString(" ") { redact(it) }}", "system")
        // stop() came in while this was being prepared: don't launch at all.
        if (stopping) {
            listener.onExit(this, 0, true)
            return
        }
        onLaunchMethod?.invoke(direct)
        val launcher = if (personalRoot) {
            val control = if (authOverlay) OwnedEngineStop.open() else null
            val env = builder.environment().toMutableMap().also { it.remove(OwnedEngineStop.ENV) }
            if (control != null) env[OwnedEngineStop.ENV] = control.address
            try {
                rootSession = PersonalRootSession.prepare(File(context.filesDir, "runtime"), rootfs, AndroidProcess.myUid(),
                    DirectLaunch.Plan(builder.command().toList(), env, builder.directory()!!,
                        chroot = true, chrootStorage = binds.any { it.endsWith(":${PhoneStorage.GUEST_PATH}") }),
                    context.filesDir)
                ownedStop = control
            } catch (e: Throwable) { control?.close(); throw e }
            rootSession!!.builder
        } else builder
        if (tawc) tawcLaunchAttempted = true
        val p = try { launcher.start() } catch (error: Throwable) { ownedStop?.close(); rootSession?.notSpawned(); throw error }
        process = p
        launchDiagnostics.spawned()
        val out = pump(p, generation, p.inputStream.bufferedReader(), "stdout")
        val err = pump(p, generation, p.errorStream.bufferedReader(), "stderr")
        waiter = thread(name = "dsh-wait", isDaemon = true) {
            val code = waitForRealExit(p)
            ownedStop?.close()
            startupSignal.countDown()
            // The fatal message is usually the last output: let the pumps drain it before reporting.
            try {
                out.join(2000)
                err.join(2000)
            } catch (_: InterruptedException) {
            }
            // Report after a running stop() has finished: its killStrays() must not hit the next launch.
            val stopThread = synchronized(this) {
                process = null
                stopper
            }
            beforeReportingExit(rootManaged) { stopThread?.join() }
            // An unexpected parent exit can leave tracees behind too. Keep the
            // controller's ownership until this UID sweep has finished.
            if (rootManaged) rootSession!!.exited(code)
            else if (stopThread == null) killStrays()
            listener.onExit(this, code, expectedExit)
        }
        // The port deadline starts only after a token. A stuck loader/Node can emit nothing.
        thread(name = "dsh-start-deadline", isDaemon = true) {
            if (startupSignal.await(NativeStartupReadiness.TOKEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return@thread
            synchronized(this) {
                // Token detection and stop share this lock; a late deadline cannot retire either.
                if (process === p && p.isAlive && generation == runGeneration && !readyReported && !stopping) {
                    startupTokenTimedOut = true
                    failStart(NativeStartupReadiness.tokenTimeoutMessage())
                }
            }
        }
        if (stopping) stop()
    }

    /**
     * Composes one launch from the manifest, the requested overlays and [guestEnv]:
     * the guest environment, the host environment, and for [direct] the explicit
     * glibc plan. Reads [port] and [direct] and records [phoneMounted]; never spawns.
     */
    private fun prepareBuilder(
        guestEnv: Map<String, String>,
        binds: List<String>,
        safe: Boolean,
        phone: Boolean,
        tmp: File,
        searchOverlay: Boolean,
        authOverlay: Boolean,
        speechOverlay: Boolean,
        chroot: Boolean = false,
        tidyTawcroot: Boolean = false,
    ): ProcessBuilder {
        val rootPath = rootfs.canonicalPath
        val launchPlan = NativeGuestLaunch.plan(NativeGuestLaunch.Request(
            variables = mapOf(
                "{NATIVE_LIB_DIR}" to context.applicationInfo.nativeLibraryDir,
                "{ROOTFS}" to rootPath,
                "{TMP}" to tmp.absolutePath,
                "{FILES_DIR}" to context.filesDir.absolutePath,
                "{PORT}" to port.toString(),
            ),
            sameBind = DirectLaunch.samePathBind(rootfs),
            launchArgv = DirectLaunch.prootArguments(rootfs, manifest.launchArgv, direct),
            binds = binds,
            rootPath = rootPath,
            guestEnv = guestEnv,
            direct = direct,
            safe = safe,
            phone = phone,
            phoneMounted = phoneMounted,
            rootRelease = io.github.kouzakiumi.dsh_pocket.BuildConfig.ROOT_RELEASE,
            // Opt-in is read at launch, including cold starts before Flutter attaches.
            companionOptIn = {
                runCatching {
                    context.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
                        .getBoolean("flutter.pocket.show.companion", false)
                }.getOrDefault(false)
            },
            searchOverlay = searchOverlay,
            searchFilePresent = { SessionSearchGuest.file(rootfs).isFile },
            authOverlay = authOverlay,
            authFilePresent = { AppAuthGuest.file(rootfs).isFile },
            speechOverlay = speechOverlay,
            speechFilePresent = { SpeechGuest.file(rootfs).isFile },
            // PRoot's Node resolves through glibc, which fails A with a refused AAAA (#152): add Direct's resolver.
            prootNodeOptions = DirectLaunch::prootNodeOptions,
            launchEnv = manifest.launchEnv,
            hostDirectory = context.filesDir.absolutePath,
            tmpDirectory = tmp.absolutePath,
            androidRoot = System.getenv("ANDROID_ROOT"),
            androidData = System.getenv("ANDROID_DATA"),
            overlay = NativeGuestLaunch.Overlay(
                profile = { arg -> SafeMode.profileArg(arg, safe) },
                phone = PhoneGuest::launchArg,
                search = SessionSearchGuest::launchArg,
                auth = AppAuthGuest::launchArg,
                speech = SpeechGuest::launchArg,
                localWeb = LocalWebDefaults::launchArg,
                prepareLocalWeb = { launch ->
                    try {
                        Alpha4BundledSkills.prepare(rootfs, launch, manifest.dshVersion) {
                            context.assets.open("alpha4/office/SKILL.md").use { it.readBytes() }
                        }
                    } catch (_: IOException) {
                        listener.onLog("[dsh-app] mobile skill update unavailable for this launch", "system")
                        launch
                    }
                },
            ),
        ))
        phoneMounted = launchPlan.phoneMounted
        val argv = launchPlan.argv

        val builder = ProcessBuilder(argv).directory(context.filesDir)
        val env = builder.environment()
        env.clear()
        env.putAll(launchPlan.hostEnv)
        val tawcPlan = if (!tawc) null else try {
            TawcrootLaunch.prepare(rootfs.canonicalPath, context.applicationInfo.nativeLibraryDir, argv, env.toMap())
        } catch (e: TawcrootLaunch.Unsupported) {
            listener.onLog("[dsh-app] tawcroot fallback: ${e.message}; compatible launch this time", "system")
            tawc = false
            directFallbackReason = TawcrootLaunch.UNSUPPORTED
            launchDiagnostics.selected("proot", directFallbackReason)
            null
        }
        // tawcroot's stored hard links are only readable under tawcroot: make them files first.
        if (!tawc && TawcrootLinks.pending(rootfs)) {
            check(tidyTawcroot) { "runtime cleanup incomplete; stop the engine and retry" }
            untangleTawcroot()
        }
        if (direct) {
            val plan = DirectLaunch.prepare(rootfs, manifest.abi, argv, env.toMap(), chroot = chroot)
            builder.command(plan.argv).directory(plan.cwd)
            env.clear()
            env.putAll(plan.environment)
        }
        if (!direct && tawcPlan == null && !chroot) {
            val native = NativeProotLaunch.plan(argv, safe, fallback = directFallbackReason != null) {
                NativeProotLaunch.bundled(rootfs)
            }
            if (native != null) {
                builder.command(native)
                listener.onLog("[dsh-app] PRoot web: native argv, no guest shell", "system")
            }
        }
        if (tawcPlan != null) {
            tawcLaunchAttempted = true
            TawcrootLaunch.writeDevView(tawcPlan.devView)
            tawcLaunchAttempted = false
            builder.command(tawcPlan.argv).directory(File(tawcPlan.cwd))
            env.clear()
            env.putAll(tawcPlan.environment)
        }
        return builder
    }

    /**
     * Exports the direct launch plan for a caller that has already confirmed this
     * runtime is idle, using the same composition as [start]. It only composes: it
     * never spawns, reaps strays, writes the pid file, tidies PRoot links, prunes
     * temporary directories or picks a port. A non-direct selection is an error,
     * never a silent fallback to PRoot.
     */
    internal fun prepareDirectPlanForRoot(
        guestEnv: Map<String, String>,
        port: Int,
        binds: List<String> = emptyList(),
        phone: Boolean = false,
        searchOverlay: Boolean = false,
        authOverlay: Boolean = false,
        speechOverlay: Boolean = false,
    ): DirectLaunch.Plan {
        check(process == null) { "already started" }
        require(port in 1..65535) { "invalid port" }
        val selection = DirectLaunch.select(rootfs, requested = true, safe = false, failed = false)
        check(selection.direct) { "direct plan unavailable for this runtime" }
        this.port = port
        direct = true
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val builder = prepareBuilder(guestEnv, binds, safe = false, phone = phone, tmp = tmp,
            searchOverlay = searchOverlay, authOverlay = authOverlay, speechOverlay = speechOverlay, chroot = true)
        return DirectLaunch.Plan(builder.command().toList(), builder.environment().toMap(), builder.directory()!!,
            chroot = true, chrootStorage = binds.any { it.endsWith(":${PhoneStorage.GUEST_PATH}") })
    }

    /**
     * Direct was asked for and PRoot's fake hard links are the only obstacle: make
     * them real files ([L2sMigration]). Short of room or on an error this start stays
     * on PRoot with every name intact, and the next start carries on from there.
     */
    private fun tidyLinks(binds: List<String>, personalRoot: Boolean = false): DirectLaunch.Selection {
        val started = System.nanoTime()
        // Every bind a PRoot launch may have used: this one's, plus the rootfs alias of earlier ones.
        val guestBinds = L2sMigration.bindTargets(
            DirectLaunch.prootArguments(rootfs, manifest.launchArgv, direct = false),
            binds + DirectLaunch.samePathBind(rootfs),
        )
        // Earlier root sessions can leave files the App domain cannot touch (label sweep runs
        // at session end, but older sessions and manual root work predate it). One root repair
        // retry is only meaningful for the personal root path, which owns su.
        var repairAttempted = false
        val result = try {
            val migrate = { L2sMigration(rootfs, ::syncFilesystems, guestBinds = guestBinds).run(onSlow = { listener.onTidying(true) }) }
            try {
                migrate()
            } catch (first: AccessDeniedException) {
                if (!personalRoot || repairAttempted) throw first
                repairAttempted = true
                listener.onLog("[dsh-app] personal root: label repair after denied access (${first.file}) then retry", "system")
                if (!SELinuxLabelRepair.run(context.filesDir)) throw first
                migrate()
            }
        } catch (e: Exception) {
            val outcome = if (personalRoot) "Root launch stopped; the next start continues preparation" else "compatible launch this time, the next start continues"
            listener.onLog("[dsh-app] ${if (personalRoot) "personal root" else "direct fallback"}: tidying PRoot links stopped (${e.javaClass.simpleName}: ${e.message}); $outcome", "system")
            return DirectLaunch.Selection(false, DirectLaunch.MIGRATION_FAILED)
        } finally {
            listener.onTidying(false)
        }
        if (result is L2sMigration.Result.NotEnoughSpace) {
            val outcome = if (personalRoot) "Root launch stopped" else "compatible launch this time"
            listener.onLog("[dsh-app] ${if (personalRoot) "personal root" else "direct fallback"}: tidying PRoot links needs ${result.need shr 20} MB plus ${L2sMigration.MARGIN shr 20} MB spare, ${result.free shr 20} MB free; $outcome", "system")
            return DirectLaunch.Selection(false, DirectLaunch.NOT_ENOUGH_SPACE)
        }
        listener.onLog("[dsh-app] direct: moved ${(result as L2sMigration.Result.Done).links} PRoot links to real files in ${(System.nanoTime() - started) / 1_000_000} ms", "system")
        val reason = DirectLaunch.compatibilityReason(rootfs)
        return DirectLaunch.Selection(reason == null, reason)
    }

    /**
     * PRoot or Direct is next and tawcroot left emulated hard links: turn them into
     * files ([TawcrootLinks]). Without room this start fails with what to do; nothing
     * is lost, tawcroot can still read every name.
     */
    private fun untangleTawcroot() {
        val started = System.nanoTime()
        val result = try {
            TawcrootLinks(rootfs, ::syncFilesystems).run(onSlow = { listener.onTidying(true) })
        } finally {
            listener.onTidying(false)
        }
        if (result is TawcrootLinks.Result.NotEnoughSpace) {
            throw IllegalStateException("files from the tawcroot launch need ${result.need shr 20} MB plus " +
                "${L2sMigration.MARGIN shr 20} MB spare to switch back, ${result.free shr 20} MB free; free up space or turn tawcroot on again")
        }
        val done = result as TawcrootLinks.Result.Done
        listener.onLog("[dsh-app] tawcroot: turned ${done.names} linked names into files in ${(System.nanoTime() - started) / 1_000_000} ms", "system")
        if (done.unseen) {
            listener.onLog(
                "[dsh-app] tawcroot: conversion incomplete (${done.unreadableDirs} unreadable path(s), ${done.missingObjects} missing object(s)); kept link store so data can still be recovered",
                "system",
            )
        }
    }

    /** Waits for cleanup and exit reporting; zero waits until completion. */
    fun awaitExit(millis: Long = 0): Boolean {
        // The waiter joins the stopper before reporting exit. Startup can fail
        // after spawning but before allocating it, so await the stopper then.
        val ending = waiter ?: stopper
        ending?.join(millis)
        return ending?.isAlive != true
    }

    /** Preserve a startup failure through cleanup and the service's later STOP. */
    @Synchronized fun failStart(message: String) {
        if (stopping) {
            // STOP may have preceded spawn, then setup failed before start's final stop().
            // Preserve its expected-exit/error facts while cleaning any process now present.
            stop(expected = false)
            return
        }
        startupError = message
        listener.onLog("[dsh-app] start failed: $message", "system")
        listener.onStartupFailure(this)
        stop(expected = false)
    }

    /**
     * proot ignores SIGTERM, so stop DSH itself first (pid file written by the launch
     * command), then SIGQUIT proot, which kills every remaining tracee.
     */
    @Synchronized fun stop(expected: Boolean = true) {
        stopping = true
        startupSignal.countDown()
        if (expected) expectedExit = true
        if (stopper != null) return
        val p = process ?: return
        stopper = thread(name = "dsh-stop", isDaemon = true) {
            if (rootManaged) {
                // Do not leave the only physical stop signal behind a possibly wedged su stdin. Let the
                // exact Node receive its own normal SIGTERM and its 5s disposer before the group fallback.
                // Only the native supervisor's exit and marker can subsequently release ownership.
                val acknowledged = ownedStop?.request() == true
                listener.onLog(if (acknowledged) "[dsh-app] engine accepted graceful stop; waiting for supervisor" else
                    "[dsh-app] private engine stop not confirmed; requesting supervisor stop", "system")
                if (acknowledged && waitExit(p, 5_500)) return@thread
                try { rootSession!!.requestStop(p) } catch (_: Exception) { /* EOF also requests native cleanup. */ }
                // Progress only. A full label sweep alone can use 8 s, in addition to group cleanup.
                // The sole authoritative transition is the waiter's exit + marker check, not this timer.
                if (!waitExit(p, 8000)) listener.onLog("[dsh-app] root shutdown still in progress; waiting for supervisor exit", "system")
                return@thread
            }
            try {
                val node = if (p.isAlive) guestRecord() else null
                val proot = if (direct || tawc) null else node?.let { child -> processSnapshot().records.firstOrNull { it.pid == child.parent && it.proot } }
                if (node != null) signalOwned(node, OsConstants.SIGTERM)
                else if ((direct || tawc) && p.isAlive) p.destroy() // loader/preload may fail before writing its pid file
                if (!waitExit(p, 5000) && proot != null) signalOwned(proot, OsConstants.SIGQUIT)
                // Tawcroot needs no extra QUIT grace; retain PRoot and Direct's existing wait.
                if (!tawc) waitExit(p, 2000)
            } finally {
                try {
                    if (p.isAlive) p.destroyForcibly()
                } finally {
                    // Reap tracees before waiting: an OEM Process.waitFor may not
                    // return until they exit. The waiter still retains this owner.
                    killStrays()
                    p.waitFor()
                }
            }
        }
    }

    private fun waitExit(p: Process, millis: Long): Boolean {
        val deadline = System.nanoTime() + millis * 1_000_000L
        while (p.isAlive && System.nanoTime() < deadline) Thread.sleep(100)
        return !p.isAlive
    }

    /** Guest `dsh web` identity, retained through the final pre-signal PID-reuse check. */
    @Synchronized private fun guestRecord(): RuntimeProcessRecord? = synchronized(cleanupState) {
        captureGuestRecord()
    }

    private fun captureGuestRecord(): RuntimeProcessRecord? {
        return try {
            val pid = File(rootfs, "tmp/dsh-web.pid").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: return null
            val records = processSnapshot().records
            val owned = RuntimeProcessOwnership.owned(records, setOf(rootfs.absolutePath, rootfs.canonicalPath), AndroidProcess.myPid())
            owned.forEach { cleanupKnown[it.pid] = it.started }
            val record = owned.firstOrNull { it.pid == pid } ?: return null
            if (record.argv.any { it.contains("/opt/node") || it.contains("dsh") }) record else null
        } catch (_: Exception) {
            null
        }
    }

    private fun signalOwned(record: RuntimeProcessRecord, value: Int) = runCatching {
        val current = RuntimeProcessOwnership.stat(File("/proc/${record.pid}/stat").readText())
        if (current?.second == record.started && Os.stat("/proc/${record.pid}").st_uid == AndroidProcess.myUid()) {
            Os.kill(record.pid, value)
        }
    }

    private fun pump(owner: Process, generation: Long, reader: java.io.BufferedReader, stream: String) = thread(name = "dsh-$stream", isDaemon = true) {
        val redactor = LogRedactor()
        try {
            reader.useLines { lines ->
                lines.forEach { line ->
                    if (!readyReported) detectToken(line, owner, generation)
                    // Raw login output stays on the private pipe, never the ordinary disk log.
                    val publicLine = if (rootManaged) NativeStartupReadiness.redactToken(line) else line
                    listener.onLog(publicLine, stream, redactor.line(publicLine))
                }
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized private fun detectToken(line: String, owner: Process, generation: Long) {
        // A token line from a stopped or replaced run must never mark another process ready.
        if (readyReported || stopping || process !== owner || generation != runGeneration || !owner.isAlive) return
        val token = NativeStartupReadiness.tokenFromLine(line) ?: return
        readyReported = true
        startupSignal.countDown()
        val launchPort = port
        val base = NativeStartupReadiness.baseUrl(launchPort)
        thread(name = "dsh-ready", isDaemon = true) {
            fun current(): Boolean = synchronized(this@DshProcess) {
                process === owner && owner.isAlive && generation == runGeneration && !stopping && startupError == null
            }
            fun failPortTimeout() {
                synchronized(this@DshProcess) {
                    if (process === owner && owner.isAlive && generation == runGeneration && !stopping && startupError == null) {
                        failStart(NativeStartupReadiness.portTimeoutMessage(launchPort))
                    }
                }
            }
            val probe = NativeStartupReadiness.Probe()
            probe.start(System.nanoTime())
            while (true) {
                val decision = probe.poll(System.nanoTime(), current())
                when (decision.action) {
                    NativeStartupReadiness.ProbeAction.STALE -> return@thread
                    NativeStartupReadiness.ProbeAction.TIMED_OUT -> {
                        failPortTimeout()
                        return@thread
                    }
                    NativeStartupReadiness.ProbeAction.WAIT -> {
                        try {
                            Thread.sleep(decision.waitMs)
                        } catch (_: InterruptedException) {
                            return@thread
                        }
                    }
                    NativeStartupReadiness.ProbeAction.PROBE -> {
                        if (!current()) return@thread
                        val connected = canConnect(launchPort)
                        val after = probe.afterProbe(System.nanoTime(), connected, current())
                        when (after.action) {
                            NativeStartupReadiness.ProbeAction.STALE -> return@thread
                            NativeStartupReadiness.ProbeAction.TIMED_OUT -> {
                                failPortTimeout()
                                return@thread
                            }
                            NativeStartupReadiness.ProbeAction.READY -> {
                                if (current()) listener.onReady(this@DshProcess, base, token)
                                return@thread
                            }
                            NativeStartupReadiness.ProbeAction.WAIT -> Unit
                            NativeStartupReadiness.ProbeAction.PROBE -> Unit
                        }
                    }
                    NativeStartupReadiness.ProbeAction.READY -> return@thread
                }
            }
        }
    }

    /** Reads only this app's uid. Environment values are used for ownership, never logged. */
    private val processReader = object : RuntimeProcessReader {
        override fun pids(): List<Int> = (File("/proc").listFiles() ?: throw IOException("cannot enumerate /proc"))
            .mapNotNull { it.name.toIntOrNull() }
        override fun uid(pid: Int): Int? = try {
            Os.stat("/proc/$pid").st_uid
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT || error.errno == OsConstants.ESRCH) null else throw error
        } catch (_: NoSuchFileException) { null }
        private fun text(pid: Int, name: String): String = Files.readAllBytes(File("/proc/$pid/$name").toPath()).toString(Charsets.UTF_8)
        override fun stat(pid: Int): String = text(pid, "stat")
        override fun command(pid: Int): String = text(pid, "cmdline")
        override fun environment(pid: Int): String = text(pid, "environ")
        override fun cwd(pid: Int): String = Os.readlink("/proc/$pid/cwd")
    }

    private fun processSnapshot(known: Set<Int> = emptySet()): RuntimeProcessSnapshot =
        RuntimeProcessOwnership.scan(processReader, AndroidProcess.myUid(), AndroidProcess.myPid(), known)

    private fun remember(snapshot: RuntimeProcessSnapshot) {
        snapshot.retired.forEach { cleanupKnown.remove(it) }
        for (record in snapshot.records) {
            if (cleanupKnown[record.pid]?.let { it != record.started } == true) cleanupKnown.remove(record.pid)
        }
    }

    /** Reap a captured process tree before releasing #17 ownership to another launch. */
    @Synchronized fun killStrays(): Boolean = reapStrays().complete

    internal data class CleanupResult(val complete: Boolean, val ownedRemaining: Boolean, val canPruneTemp: Boolean = false)

    /** Unknown ambient processes are not proof of ownership. Startup may
     * continue after reaping every captured identity, while
     * killStrays itself still reports the observation as incomplete. */
    @Synchronized internal fun reapStrays(allowObservationGap: Boolean = false): CleanupResult = synchronized(cleanupState) {
        PersonalRootSession.requireIdle(File(context.filesDir, "runtime"))
        reapStraysLocked(allowObservationGap)
    }

    private fun reapStraysLocked(allowObservationGap: Boolean): CleanupResult {
        val myPid = AndroidProcess.myPid()
        val roots = setOf(rootfs.absolutePath, rootfs.canonicalPath)
        val deadline = System.nanoTime() + 2_000_000_000L
        var first = true
        while (true) {
            // A persisted bare PID can be reused by a hidden, unrelated process.
            // Only captured identities supplement the current /proc enumeration.
            val snapshot = processSnapshot(cleanupKnown.keys)
            remember(snapshot)
            val owned = RuntimeProcessOwnership.owned(snapshot.records, roots, myPid, cleanupKnown)
            owned.forEach { cleanupKnown[it.pid] = it.started }
            val ownedRemaining = owned.isNotEmpty() || cleanupKnown.isNotEmpty()
            if (!ownedRemaining && snapshot.observed) {
                // This cache is shared across rootfs instances. Another engine may still use its glue.
                val temp = File(context.cacheDir, "proot-tmp").absolutePath
                val idle = snapshot.records.none { it.proot || it.marker != null || RuntimeProcessOwnership.within(it.cwd, temp) }
                return CleanupResult(true, false, canPruneTemp = idle)
            }
            owned.filter { it.proot }.forEach { signalOwned(it, if (first) OsConstants.SIGQUIT else OsConstants.SIGKILL) }
            owned.filterNot { it.proot }.forEach { signalOwned(it, OsConstants.SIGKILL) }
            first = false
            if ((!ownedRemaining && allowObservationGap) || System.nanoTime() >= deadline) {
                listener.onLog("[dsh-app] cleanup incomplete: ${owned.size} owned process(es) remain; " +
                    "${snapshot.uncertain.size} process observation(s) unavailable" +
                    if (snapshot.enumerationFailed) "; /proc enumeration unavailable" else "", "system")
                return CleanupResult(false, ownedRemaining)
            }
            Thread.sleep(25)
        }
    }

    private fun redact(arg: String): String {
        val eq = arg.indexOf('=')
        if (eq <= 0) return arg
        val key = arg.substring(0, eq)
        return if (SECRET_KEY.containsMatchIn(key)) "$key=***" else arg
    }

    companion object {
        const val DEFAULT_PORT = 3080
        private val SECRET_KEY = Regex("(?i)(key|token|secret|password)")

        fun canConnect(port: Int): Boolean = try {
            Socket().use { it.connect(InetSocketAddress(NativeStartupReadiness.PROBE_HOST, port), 500); true }
        } catch (_: Exception) {
            false
        }

        fun pickPort(): Int {
            for (candidate in DEFAULT_PORT..DEFAULT_PORT + 20) {
                try {
                    ServerSocket(candidate, 1, InetAddress.getByName("127.0.0.1")).close()
                    return candidate
                } catch (_: Exception) {
                }
            }
            return ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }
    }
}

/** One sync(2): finished copies and renames are on disk before anything depends on them. */
internal fun syncFilesystems() {
    val sync = ProcessBuilder("/system/bin/sync").redirectErrorStream(true).start()
    sync.inputStream.use { it.readBytes() }
    val code = sync.waitFor()
    if (code != 0) throw IOException("sync exited with $code")
}
