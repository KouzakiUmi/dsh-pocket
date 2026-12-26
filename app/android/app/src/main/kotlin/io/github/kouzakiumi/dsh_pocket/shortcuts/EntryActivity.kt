package io.github.kouzakiumi.dsh_pocket.shortcuts

import android.content.Context
import android.content.Intent
import io.github.kouzakiumi.dsh_pocket.MainActivity
import io.github.kouzakiumi.dsh_pocket.shell.nativeChatIntent

/** Native destination for shared phone-service callbacks. No exported chat extras. */
internal object EntryActivity {
    fun openApp(context: Context): Intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun openChat(context: Context, sessionId: String, host: String?, draftId: String? = null): Intent {
        val owner = when (host) {
            null -> if (draftId != null) "local:local" else return openApp(context)
            "local" -> "local:local"
            else -> host
        }
        return nativeChatIntent(context, owner, sessionId) ?: openApp(context)
    }
}
