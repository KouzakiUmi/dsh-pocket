package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.*
import org.junit.Test

class NativeSettingsPageModelTest {
    private val uploads = mapOf(
        "id" to "ui-conversation:maxConcurrentFileUploads", "kind" to "number",
        "enabled" to true, "title" to "并行上传", "integer" to true,
        "min" to 1, "max" to 10, "value" to "2",
    )
    private val group = mapOf("id" to "engine-1", "rows" to listOf(uploads))
    private val page = mapOf(
        "title" to "界面", "backLabel" to "返回", "viewEpoch" to 1,
        "bg" to 0xffffffffL, "card" to 0xffaaaaaaL, "fg" to 0xff112233L,
        "muted" to 0x99ffffffL, "accent" to 0xff223344L, "divider" to 0x11223344,
        "groups" to listOf(mapOf("id" to "slim_mode", "panel" to mapOf("loaded" to false)), group),
    )

    @Test fun embeddedPanelsAndHostFieldsShareOnePage() {
        val parsed = checkNotNull(NativeSettingsPageModel.parse(page))
        assertEquals(-1, parsed.bg)
        assertTrue(parsed.groups.first().isPanel)
        val row = checkNotNull(NativeSettingsRowModel.parse(parsed.groups.last().rows.single()))
        assertTrue(row.isValidNumber("1"))
        assertTrue(row.isValidNumber("10"))
        for (invalid in listOf("0", "11", "2.5", "NaN", "")) assertFalse(row.isValidNumber(invalid))
    }

    @Test fun ambiguousActionIdsAndMixedPanelGroupsAreRejected() {
        val duplicate = listOf(group, group + ("id" to "other"))
        assertNull(NativeSettingsPageModel.parse(page + ("groups" to duplicate)))
        val mixed = group + ("panel" to mapOf("enabled" to true))
        assertNull(NativeSettingsPageModel.parse(page + ("groups" to listOf(mixed))))
        assertNull(NativeSettingsRowModel.parse(uploads + ("kind" to "unknown")))
    }
}
