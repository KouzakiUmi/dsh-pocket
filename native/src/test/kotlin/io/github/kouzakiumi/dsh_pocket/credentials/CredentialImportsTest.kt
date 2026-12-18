package io.github.kouzakiumi.dsh_pocket.credentials

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class CredentialImportsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyNamesAndDestinationInTicket() {
        val home = temp.newFolder()
        val vault = CredentialImports(home)
        home.resolve(".credentials.yaml").writeText("""
            ignored: true
            refs:
              EXAMPLE_API_KEY: test-private-value
              'another.key': "other-private-value"
              CHANNEL_OLD_TOKEN: ignored
              ACCOUNT_OAUTH: ignored
              WORK_PASSWORD: ignored
              NO_VALUE:
                OTHER_KEY: ignored
            other:
              WRONG: ignored
        """.trimIndent())
        assertEquals(listOf("EXAMPLE_API_KEY", "another.key"), vault.names())
        val urls = mapOf("openai" to "https://example.org/v1")
        val token = vault.approve("EXAMPLE_API_KEY", "test", urls)
        assertTrue(token.matches(Regex("[a-f0-9]{32}")))
        val data = home.resolve("dsh-go/agents/.import-$token.json").readText()
        assertFalse(data.contains("private-value"))
        assertEquals("EXAMPLE_API_KEY", JSONObject(data).getString("ref"))
        assertEquals(urls["openai"], JSONObject(data).getJSONObject("endpoints").getString("openai"))
        assertThrows(IllegalArgumentException::class.java) { vault.approve("WORK_PASSWORD", "test", urls) }
        assertThrows(IllegalArgumentException::class.java) { vault.approve("EXAMPLE_API_KEY", "test", mapOf("openai" to "http://example.org")) }
    }

    @Test fun refusesSymlinkedCredentialStore() {
        val home = temp.newFolder()
        val other = temp.newFile()
        other.writeText("refs:\n  EXAMPLE_API_KEY: hidden\n")
        Files.createSymbolicLink(home.resolve(".credentials.yaml").toPath(), other.toPath())
        assertTrue(CredentialImports(home).names().isEmpty())
    }
}
