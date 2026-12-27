package io.github.kouzakiumi.dsh_pocket

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import io.github.kouzakiumi.dsh_pocket.diagnostics.CrashEvidence
import io.github.kouzakiumi.dsh_pocket.islands.IslandWebViews
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebViews
import io.github.kouzakiumi.dsh_pocket.settings.VoicePlatform
import io.github.kouzakiumi.dsh_pocket.speech.PocketVoicePlatform
import io.github.kouzakiumi.dsh_pocket.phone.AppVisibility
import io.github.kouzakiumi.dsh_pocket.phone.PhoneControl
import io.github.kouzakiumi.dsh_pocket.phone.PocketPhoneSettingsHost
import io.github.kouzakiumi.dsh_pocket.phone.PocketPhoneSkills
import io.github.kouzakiumi.dsh_pocket.settings.PermissionLocalHost
import io.github.kouzakiumi.dsh_pocket.phone.background.BackgroundControl
import io.github.kouzakiumi.dsh_pocket.mlkit.MlKitRuntime
import io.github.kouzakiumi.dsh_pocket.qr.QrRuntime
import io.github.kouzakiumi.dsh_pocket.runtime.AndroidBackgroundProtection
import io.github.kouzakiumi.dsh_pocket.runtime.LaunchStart
import io.github.kouzakiumi.dsh_pocket.shell.ManagedEngineHost
import io.github.kouzakiumi.dsh_pocket.shell.LauncherIconHost
import io.github.kouzakiumi.dsh_pocket.shell.DeviceSettingsHost
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import io.github.kouzakiumi.dsh_pocket.shell.StandaloneChatHost

class PocketApplication : Application(), StandaloneChatHost, VoicePlatform by PocketVoicePlatform(),
    io.github.kouzakiumi.dsh_pocket.shell.PocketUpdateHost {
    override val pocketUpdateInstaller by lazy {
        io.github.kouzakiumi.dsh_pocket.update.AndroidPocketUpdateInstaller(this)
    }

    override fun saveLegacyDownload(input: java.io.InputStream, directory: java.io.File, name: String) =
        io.github.kouzakiumi.dsh_pocket.files.LegacyDownloads.copy(input, directory, name)

    override fun visualTimer(id: String, at: Long?, channel: String, title: String, text: String,
                             publicText: String, sessionId: String, host: String?) {
        val alarms = io.github.kouzakiumi.dsh_pocket.notify.TimerAlarm
        if (at == null) alarms.cancel(this, id)
        else alarms.schedule(this, id, at, channel, title, text, publicText, sessionId, host)
    }

    override val workOnly = BuildConfig.ROOT_RELEASE
    override val setupAccess: io.github.kouzakiumi.dsh_pocket.shell.SetupAccessHost by lazy { PocketSetupAccess(this) }
    override val localGit by lazy {
        io.github.kouzakiumi.dsh_pocket.settings.PocketGitBinding(this) { credential ->
            io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController.get(this).pocketGithub.setAccount(credential)
        }
    }
    override val managedEngine: ManagedEngineHost by lazy { PocketEngineSettings(this) }
    override val deviceSettings: DeviceSettingsHost by lazy { PocketDeviceSettings(this) }
    override val launcherIcons: LauncherIconHost by lazy { PocketLauncherIcons(this) }
    private val phone by lazy { PocketPhoneSettingsHost(this) }
    override fun phoneSettings() = phone
    override val phoneSkills by lazy { PocketPhoneSkills(this) }
    override val localPermissions: PermissionLocalHost get() = PocketPermissionLocalHost(this)
    override fun personalization(): io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost =
        PocketPersonalizationHost(this)
    override val launcher = MainActivity::class.java

    override fun onCreate() {
        super.onCreate()
        CrashEvidence.install(this)
        AppVisibility.register(this)
        if (android.os.Build.VERSION.SDK_INT < 28 || Application.getProcessName() == packageName) launcherIcons.install()
        QrRuntime.install(MlKitRuntime::initialize)
        PluginWebHost.views = object : PluginWebViews {
            override val pluginMedia by lazy { io.github.kouzakiumi.dsh_pocket.nativemedia.PocketPluginMedia(this@PocketApplication) }
            override val pluginFileBudget: (Int, Int, Int) -> io.github.kouzakiumi.dsh_pocket.settings.PluginFileBudget =
                { count, bytes, total -> io.github.kouzakiumi.dsh_pocket.nativefiles.SelectedFileBudget(count, bytes, total) }
            override fun acceptsDocument(uri: android.net.Uri) =
                io.github.kouzakiumi.dsh_pocket.web.WebFilePolicy.isExternalContent(uri.toString(), packageName)
            override fun acceptedTypes(raw: List<String>) =
                io.github.kouzakiumi.dsh_pocket.web.WebFilePolicy.acceptTypes(raw) {
                    android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it)
                }
            override fun setDark(webView: WebView, dark: Boolean) = IslandWebViews.setDark(webView, dark)
            override fun setTextZoom(webView: WebView, percent: Int) = IslandWebViews.setTextZoom(webView, percent)
            override fun guard(webView: WebView, onGone: (Boolean) -> Unit) = IslandWebViews.guard(webView, onGone)
            override fun destroy(webView: WebView) = IslandWebViews.destroy(webView)
        }
    }
}

class MainActivity : NativeMainActivity() {
    private val promptOwner = Any()

    internal fun attachPhonePrompts(control: PhoneControl) {
        if (isDestroyed || isFinishing || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        if (PhoneControl.peek() !== control) return
        control.prompts.attachActivity(promptOwner, this)
        control.onAppVisibilityChanged(resumed = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val source = intent
        LaunchStart.onActivityCreate(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openPrompt(source)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openPrompt(intent)
    }

    private fun openPrompt(source: Intent?) {
        if (source == null || source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // A live, in-process prompt and matching nonce are both required. A cold external
        // intent cannot create a prompt, recover a decision or authorize a phone operation.
        val control = PhoneControl.peek() ?: return
        control.prompts.attachActivity(promptOwner, this)
        runCatching { control.prompts.handleOpenIntent(source) }
    }

    override fun onStart() {
        super.onStart()
        AndroidBackgroundProtection.get(this).setAppVisible(true)
    }

    override fun onResume() {
        super.onResume()
        io.github.kouzakiumi.dsh_pocket.launch.LaunchThemeSync.syncAsync(this)
        inForeground = true
        val control = PhoneControl.peek()
        BackgroundControl.peek()?.let { (control?.background ?: it).restoreKeptChannel() }
        control?.prompts?.attachActivity(promptOwner, this)
        control?.onAppVisibilityChanged(resumed = true)
    }

    override fun onPause() {
        inForeground = false
        PhoneControl.peek()?.onAppVisibilityChanged(resumed = false)
        super.onPause()
    }

    override fun onStop() {
        AndroidBackgroundProtection.get(this).setAppVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        PhoneControl.peek()?.prompts?.detachOwner(promptOwner)
        super.onDestroy()
    }

    companion object {
        @Volatile var inForeground: Boolean = false
            private set
    }
}
