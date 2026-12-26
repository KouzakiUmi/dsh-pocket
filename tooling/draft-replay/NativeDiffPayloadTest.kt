package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.*
import org.junit.Test

class NativeDiffPayloadTest {
    private val colorKeys = listOf(
        "surface", "primary", "active", "activeText", "well", "text", "number",
        "hunkBg", "hunkFg", "addBg", "addFg", "delBg", "delFg", "muted",
    )

    private fun row(kind: String = "context", text: String = "line", oldNo: Int? = 1, newNo: Int? = 1): List<Any?> =
        listOf(kind, text, oldNo, newNo)

    private fun colors() = colorKeys.mapIndexed { index, key -> key to if (index % 2 == 0) index else index.toLong() }.toMap()

    private fun file() = mapOf(
        "name" to "a.kt", "directory" to "src", "facts" to "one", "semantics" to "same",
        "complete" to true, "change" to "+1",
    )

    private fun payload(
        files: List<Any?> = listOf(file()), colors: Map<String, Any?> = colors(),
    ) = mapOf(
        "index" to 0, "wrap" to true, "title" to "Diff", "summary" to "One file",
        "back" to "Back", "copyPatch" to "Copy patch", "copyPath" to "Copy path",
        "wrapLabel" to "Wrap", "noWrapLabel" to "No wrap", "empty" to "Nothing",
        "colors" to colors, "files" to files,
    )

    private fun rejected(value: Any?) = assertNull(NativeDiffPayload.parse(value))

    private fun batch(rows: List<Any?>, last: Boolean = true) =
        mapOf("index" to 0, "revision" to 3, "rows" to rows, "last" to last)

    @Test fun parsesCatalogAndNullableLineNumbers() {
        val parsed = checkNotNull(NativeDiffPayload.parse(payload(files = List(129) { file() })))
        assertEquals(0, parsed.index)
        assertTrue(parsed.wrap)
        assertEquals(129, parsed.files.size)
        assertTrue(parsed.files[0].complete)
        val stream = NativeDiffRows(0, 3)
        assertTrue(stream.append(batch(listOf(row()), last = false)))
        assertFalse(stream.complete)
        assertTrue(stream.append(batch(listOf(row("hunk", "@@", null, null)))))
        assertEquals(listOf(NativeDiffRow("context", "line", 1, 1), NativeDiffRow("hunk", "@@", null, null)), stream.rows)
        assertTrue(stream.complete)
        assertFalse(stream.append(batch(listOf(row()))))
    }

    @Test fun rejectsEveryMalformedPageInsteadOfKeepingPartialFiles() {
        val bad = mutableListOf<Any?>(
            null, emptyList<Any>(), payload() - "title", payload() + ("index" to 0L), payload() + ("wrap" to 1),
            payload() + ("index" to 1), payload() + ("index" to -1),
            payload(colors = colors() - "surface"), payload(colors = colors() + ("surface" to "bad")),
            payload(files = emptyList()),
        )
        for (key in listOf("title", "summary", "back", "copyPatch", "copyPath", "wrapLabel", "noWrapLabel", "empty")) {
            bad += payload() + (key to "")
        }
        for (invalid in listOf(
            emptyMap<String, Any?>(), file() + ("name" to ""), file() + ("semantics" to ""),
            file() + ("directory" to 1), file() + ("facts" to false), file() + ("complete" to 1),

        )) bad += payload(files = listOf(file(), invalid))
        bad.forEach { rejected(it) }
    }

    @Test fun rejectsBadRowsAndStaleBatchesAtomically() {
        val stream = NativeDiffRows(0, 3)
        val good = batch(listOf(row()))
        assertFalse(stream.append(good + ("index" to 1)))
        assertFalse(stream.append(good + ("revision" to 1)))
        assertFalse(stream.append(good - "last"))
        assertFalse(stream.append(batch(emptyList(), last = false)))
        for (invalid in listOf(
            listOf("context", "x", 1), listOf("context", "x", 1, 1, 1),
            listOf("bad", "x", 1, 1), listOf(1, "x", 1, 1), listOf("context", 1, 1, 1),
            listOf("context", "x", -1, 1), listOf("context", "x", 1, -1),
            listOf("context", "x", 1L, 1), listOf("context", "x", 1, "1"),
        )) assertFalse(stream.append(batch(listOf(row(), invalid))))
        assertTrue(stream.rows.isEmpty())
        assertTrue(stream.append(batch(emptyList())))
    }

    @Test fun limitsApplyToEachBatchInsteadOfTheChangeSet() {
        val stream = NativeDiffRows(0, 3)
        val maxLine = "🌙".repeat(8000)
        assertFalse(stream.append(batch(listOf(row(text = maxLine + "x")))))
        assertFalse(stream.append(batch(List(5) { row(text = maxLine) })))
        assertFalse(stream.append(batch(List(513) { row() })))
        repeat(25) {
            assertTrue(stream.append(batch(List(512) { row() }, last = false)))
        }
        assertTrue(stream.append(batch(List(4) { row(text = maxLine) })))
        assertEquals(12804, stream.rows.size)
    }
}
