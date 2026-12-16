package io.github.kouzakiumi.dsh_pocket.notify

import io.github.kouzakiumi.dsh_pocket.R

/** A transparent glass glyph per live state. Its alpha silhouette also works on tinted chips. */
internal object WorkMark {
    fun islandRes(c: LiveContent, locked: Boolean = false): Int = when (c.kind) {
        LiveContent.Kind.WAITING -> R.drawable.island_wait
        LiveContent.Kind.DONE -> R.drawable.island_done
        LiveContent.Kind.FAILED -> R.drawable.island_failed
        LiveContent.Kind.PHONE -> if (c.phonePaused) R.drawable.island_pause else R.drawable.island_phone
        LiveContent.Kind.RUNNING -> if (locked) R.drawable.island_work else when (c.phase ?: c.mood) {
            "think", "thinking", "connect" -> R.drawable.island_think
            "read", "search" -> R.drawable.island_search
            "team", "juggling" -> R.drawable.island_team
            "plan" -> R.drawable.island_plan
            "compact", "sweeping" -> R.drawable.island_compact
            "reply" -> R.drawable.island_reply
            "shell" -> R.drawable.island_shell
            "edit" -> R.drawable.island_edit
            "retry" -> R.drawable.island_retry
            "stop" -> R.drawable.island_stop
            else -> R.drawable.island_work
        }
    }
}
