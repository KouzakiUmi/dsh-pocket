package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.platform.phone.LocalSkillOutcome
import io.github.kouzakiumi.dsh_pocket.core.platform.phone.LocalSkillState
import java.io.ByteArrayInputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PhoneSkillModelsTest {
    @Test fun untouchedFieldsAreNotSentBackOverConcurrentEdits() {
        val before = SkillEdit("Example", "About", "When", SkillSections("a", "b\nc", "d", "e", "f"))
        val after = before.copy(display = "New ", sections = before.sections.copy(steps = "b\r\nc", success = " ok "))
        assertEquals(SkillDelta("New", null, null, mapOf("success" to "ok")), after.delta(before))
        assertTrue(before.copy(display = "Other").delta(before).sectionEdits.isEmpty())
    }

    @Test fun importChecksActualLengthEvenWhenProviderUnderReportsAndRequiresStrictUtf8() {
        fun problem(bytes: ByteArray) = assertThrows(SkillProblem::class.java) {
            readSkillMarkdown("EXAMPLE.MD", 1) { ByteArrayInputStream(bytes) }
        }.code
        assertEquals("bytes", problem(ByteArray(96 * 1024 + 1)))
        assertEquals("codeUnits", problem(ByteArray(32 * 1024 + 1) { 65 }))
        assertEquals("encoding", problem(byteArrayOf(0xc2.toByte())))
        assertEquals("example", readSkillMarkdown("Example.MD", null) { "\uFEFFexample".byteInputStream() })
        assertEquals("extension", assertThrows(SkillProblem::class.java) {
            readSkillMarkdown("bad.md.txt", null) { error("must not read") }
        }.code)
    }

    @Test fun serviceListingAlsoProjectsToSharedSkillsTabWithoutLosingDraftIdentity() {
        val base = """"name":"phone-demo","display":"Demo","description":"Example","whenToUse":"Day","apps":["a.b"]"""
        val response = """{"learn":false,"skills":[{$base,"state":"active","recent":["ok","miss","void"]}],
            "drafts":[{$base,"id":"draft","kind":"update","target":"phone-demo","body":"only on phone",
            "sections":{"entry":"a","steps":"b","pitfalls":"c","success":"d","handoff":"e"}}],
            "legacy":[],"archived":["phone-old"]}"""
        val catalog = Json { ignoreUnknownKeys = true }.decodeFromString<SkillCatalog>(response)
        assertEquals("b", catalog.drafts.single().sections?.steps)
        val result = catalog.listing()
        assertFalse(result.learn)
        assertEquals(LocalSkillState.Active, result.skills.single().state)
        assertEquals(LocalSkillOutcome.Unscored, result.skills.single().recent.last())
        assertEquals("draft", result.drafts.single().id)
        assertTrue(result.drafts.single().isUpdate)
        assertEquals("phone-old", result.archived.single())
    }
}
