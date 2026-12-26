package io.github.kouzakiumi.dsh_pocket.links

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.github.kouzakiumi.dsh_pocket.MainActivity

/** Only the phone-control overlay uses this private entry. External links go to MainActivity. */
class LinkTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState != null || intent.action != Intent.ACTION_VIEW ||
                intent.dataString != "dshgo://open/phone-unlocks") return
            startActivity(Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = this@LinkTrampolineActivity.intent.data
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            })
        } catch (_: RuntimeException) {
            // The foreground activity may have gone away during a package update.
        } finally {
            finish()
        }
    }
}
