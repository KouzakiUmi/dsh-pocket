package io.github.kouzakiumi.dsh_pocket.phone

import android.app.Activity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillReplayApps
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillReplaySelections
import io.github.kouzakiumi.dsh_pocket.runtime.PhoneSkillBundleReader
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.shell.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Same attachment lifetime and two reads as 2.3.25 PhonePlugin.inspectSkillReplay/prepareSkillReplay.
 * The session shell only sees a description, PM choice and opaque one-shot reference. */
internal suspend fun inspectPocketRoute(
    activity: Activity, sessionId: String, name: String,
): PhoneRouteReview? {
    if (!isPhoneRoute(name) || !AppVisibility.isResumed(activity)) return null
    val owner = activity as? LifecycleOwner ?: return null
    val app = activity.applicationContext
    val runtime = RuntimeController.get(app)
    val origin = runtime.capturePhoneSkillOrigin() ?: return null
    val control = PhoneControl.get(app)
    val drafts = control.skillDrafts
    val epoch = drafts.currentEpoch()
    val client = drafts.attachClient()
    val registry = control.skillReplaySelections
    val lifecycle = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            registry.retireClient(client)
            drafts.retireClient(client)
        }
    }
    owner.lifecycle.addObserver(lifecycle)
    fun release() {
        owner.lifecycle.removeObserver(lifecycle)
        lifecycle.onDestroy(owner)
    }
    fun current() = drafts.clientCurrent(client) && drafts.currentEpoch() == epoch &&
        runtime.phoneSkillOriginCurrent(origin)
    fun live() = current() && AppVisibility.isResumed(activity)
    suspend fun read(revision: String?) = suspendCancellableCoroutine<PhoneSkillBundleReader.Read> { pending ->
        runtime.readPhoneSkillBundle(origin, name, revision, PhoneSkillReplayApps.descriptors) { pending.resume(it) }
    } as? PhoneSkillBundleReader.Read.Accepted

    var delivered = false
    try {
        val first = read(null) ?: return null
        val choices = withContext(Dispatchers.IO) { PhoneSkillReplayApps.choices(app, first.route.descriptorId) }
        val summary = PhoneSkillReplayApps.summary(first.route) ?: return null
        if (choices.isEmpty() || !live()) return null
        val revision = first.route.revision
        val apps = choices.map { RouteTarget(it.label, it.app.packageName) }
        val review = PhoneRouteReview(summary, revision, apps, ::live, ::release) prepare@{ target ->
            val selected = choices.getOrNull(apps.indexOfFirst { it === target }) ?: return@prepare null
            if (!live()) return@prepare null
            val request = PhoneSkillReplaySelections.Request.parse(mapOf(
                "skillId" to name, "sessionId" to sessionId, "revision" to revision,
                "parameters" to mapOf("values" to emptyMap<String, Any>(),
                    "appSlots" to mapOf("app1" to mapOf("packageName" to selected.app.packageName,
                        "uid" to selected.app.uid))),
            )) ?: return@prepare null
            val read = read(revision) ?: return@prepare null
            if (read.routeSha256 != first.routeSha256 || read.skillSha256 != first.skillSha256 ||
                read.draftRevision != first.draftRevision || SkillReplaySupport.screen(read.route) == null) return@prepare null
            val installed = withContext(Dispatchers.IO) {
                PhoneSkillReplayApps.choices(app, read.route.descriptorId).singleOrNull { it.app == selected.app }
            } ?: return@prepare null
            if (!live()) return@prepare null
            val pending = registry.prepare(client, epoch, ::current, request, read, installed.app) ?: return@prepare null
            PreparedPhoneRoute(pending.invocation, { live() && registry.find(pending.invocation) === pending }) {
                if (registry.discard(client, pending.invocation)) release()
            }
        }
        delivered = true
        return review
    } finally {
        if (!delivered) release()
    }
}
