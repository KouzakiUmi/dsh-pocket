package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComposerKeyModelTest {
    private val valid = mapOf(
        "revision" to 2,
        "mode" to "send",
        "icon" to 0xe001,
        "iconSize" to 20.0,
        "label" to "发送",
        "enabled" to true,
        "busy" to false,
        "fill" to 0xff336699L,
        "fg" to -1,
        "shape" to "squircle",
        "options" to false,
        "outline" to 0,
        "outlineWidth" to 0.0,
    )

    @Test fun parsesPresentationAndStateWithoutAnOperationPayload() {
        val model = requireNotNull(ComposerKeyModel.parse(valid))
        assertEquals("send", model.mode)
        assertEquals(0xff336699.toInt(), model.fill)
        assertEquals("发送", model.label)
    }

    @Test fun rejectsMalformedOrImpossibleStates() {
        for (bad in listOf(
            "revision" to 0,
            "mode" to "unknown",
            "mode" to "hiveAttach",
            "icon" to 0,
            "label" to " ",
            "enabled" to "true",
            "busy" to true,
            "shape" to "bevel",
            "options" to "bad",
            "outlineWidth" to 4.0,
        )) assertNull(ComposerKeyModel.parse(valid + bad))
    }
}
