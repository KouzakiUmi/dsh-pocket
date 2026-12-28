package io.github.kouzakiumi.dsh_pocket.chat

import kotlin.math.roundToInt

/** Both chat surfaces use the space left after reserving the session list. */
enum class DetailPresentation { Page, Sheet, Panel }

fun detailPresentation(width: Float, height: Float): DetailPresentation = when {
    height < 480 || width < 600 -> DetailPresentation.Page
    width < 840 -> DetailPresentation.Sheet
    else -> DetailPresentation.Panel
}

fun panelWidth(width: Float) = ((width * .3f / 4).roundToInt() * 4).coerceIn(360, 420)
