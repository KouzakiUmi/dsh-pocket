package io.github.kouzakiumi.dsh_pocket.phone

import android.app.Activity
import android.content.Context
import android.net.Uri
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.phoneui.*
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Local self-checks keep the same foreground and ownership requirements as the Android service. */
internal class PocketPhoneChecks(private val app: Context) : PhoneChecksHost {
    private val phone get() = PhoneControl.get(app)
    @Volatile private var owner = Any()

    override suspend fun read() = withContext(Dispatchers.IO) { decodePhone<PhoneCheck>(phone.selfCheck.status()) }

    override suspend fun start(activity: Activity, profile: String) = withContext(Dispatchers.Main.immediate) {
        val selected = requireNotNull(PhoneSelfCheckReport.Profile.parse(profile))
        val client = owner
        val host = WeakReference(activity)
        val current = { owner === client }
        require(AppVisibility.isResumed(activity))
        decodePhone<PhoneCheck>(phone.selfCheck.start(client, current, selected) {
            host.get()?.takeIf { current() && AppVisibility.isResumed(it) }
        })
    }

    override suspend fun cancel(handle: String) = withContext(Dispatchers.Main.immediate) {
        decodePhone<PhoneCheck>(phone.selfCheck.cancel(handle))
    }

    override suspend fun startTrace(activity: Activity) = withContext(Dispatchers.Main.immediate) {
        val client = owner
        val host = WeakReference(activity)
        val live = { owner === client && host.get()?.let(AppVisibility::isResumed) == true }
        require(live() && phone.isEnabled())
        decodePhone<TraceStart>(phone.startTraceSelfCheck(client, live)).also {
            check(it.v == 1 && (!it.accepted || !it.handle.isNullOrEmpty()))
        }
    }

    override suspend fun trace(handle: String): TraceTiming = suspendCancellableCoroutine { pending ->
        val ctrl = phone
        ctrl.traceIo.execute {
            pending.resumeWith(runCatching {
                decodePhone<TraceTiming>(checkNotNull(ctrl.traceSelfCheck.read(handle))).also {
                    check(it.handle == handle)
                }
            })
        }
    }

    override suspend fun cancelTrace(handle: String) = phone.traceSelfCheck.cancel(owner, handle)

    override suspend fun save(uri: String, report: PhoneCheck, strings: L10n) = withContext(Dispatchers.IO) {
        val target = Uri.parse(uri)
        require(target.scheme == "content")
        val bytes = report.report(strings).toByteArray()
        require(bytes.size <= 128 * 1024)
        checkNotNull(app.contentResolver.openOutputStream(target, "wt")).use { it.write(bytes) }
    }

    override fun stop() {
        val client = owner
        owner = Any()
        PhoneControl.peek()?.stopSelfChecks(client)
    }
}
