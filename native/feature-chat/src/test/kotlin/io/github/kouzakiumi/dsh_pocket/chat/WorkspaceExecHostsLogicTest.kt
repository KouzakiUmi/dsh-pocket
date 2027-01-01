package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkspaceExecHostsLogicTest {
    @Test fun hiddenDirectoriesAreExcludedUntilRequested() {
        val level = ExecHostDirectoryLevel("/remote", "/", "/home", emptyList(), listOf(
            ExecHostDirectory(".cache", "/remote/.cache", true), ExecHostDirectory("project", "/remote/project")
        ), false)
        assertEquals(listOf("project"), shownExecDirectories(level, false).map { it.name })
        assertEquals(2, shownExecDirectories(level, true).size)
    }

    @Test fun emptyDirectoryListRemainsEmpty() {
        val level = ExecHostDirectoryLevel("/remote", "/", "/home", emptyList(), emptyList(), false)
        assertTrue(shownExecDirectories(level, false).isEmpty())
    }
}
