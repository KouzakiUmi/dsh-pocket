package io.github.kouzakiumi.dsh_pocket.runtime

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuestTmpGenerationTest {
    @get:Rule val fixture = TemporaryFolder()
    private val root get() = fixture.root.toPath()
    private val store get() = Files.createDirectories(root.resolve("var/tmp/dsh-go-boots"))
    private val cache get() = Files.createDirectories(root.resolve("cache"))
    private fun retire(previous: Int, owned: Boolean = true): Path? =
        GuestTmpGeneration.detachPrevious(root, previous, 42, cache) { owned }

    @Test fun onlyTheReplacedBootMovesOutOfTheGuest() {
        val old = Files.createDirectory(store.resolve("boot-38"))
        old.resolve("data").toFile().writeText("temporary")
        val kept = listOf("boot-37", "boot-039", "boot-42", "boot-43", "unrelated")
            .map { Files.createDirectory(store.resolve(it)) }
        assertNull(retire(38, owned = false))
        assertNull(retire(42)) // restarting the app or engine in the same phone boot
        assertNull(retire(43))
        assumeNotNull(Files.readAttributes(old, BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey())
        val retired = requireNotNull(retire(38))
        assertEquals(cache, retired.parent)
        assertEquals("temporary", retired.resolve("data").toFile().readText())
        assertFalse(Files.exists(old, NOFOLLOW_LINKS))
        assertTrue(kept.all { Files.exists(it, NOFOLLOW_LINKS) })
        assertNull(retire(38))
    }

    @Test fun regularFilesAreNotBootDirectories() {
        val path = Files.createFile(store.resolve("boot-41"))
        assertNull(retire(41))
        assertTrue(Files.exists(path))
    }

    @Test fun linksCannotRetireTheWorkspaceOrItsContents() {
        assumeFalse("Windows host requires symlink privilege", java.io.File.separatorChar == '\\')
        val workspace = Files.createDirectory(root.resolve("work"))
        val kept = Files.createFile(workspace.resolve("keep"))
        val bad = Files.createSymbolicLink(store.resolve("boot-40"), workspace)
        assertNull(retire(40))
        assertTrue(Files.isSymbolicLink(bad))
        val old = Files.createDirectory(store.resolve("boot-41"))
        Files.createSymbolicLink(old.resolve("nested"), workspace)
        Files.createSymbolicLink(old.resolve("dangling"), workspace.resolve("absent"))
        val retired = requireNotNull(retire(41))
        retired.toFile().deleteRecursivelySafely()
        assertFalse(Files.exists(retired, NOFOLLOW_LINKS))
        assertTrue(Files.exists(kept))
    }
}
