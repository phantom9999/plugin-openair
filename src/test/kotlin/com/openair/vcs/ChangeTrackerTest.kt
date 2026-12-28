package com.openair.vcs

import com.openair.session.AgentEntry
import com.openair.session.AgentToolDiff
import com.openair.session.AgentToolStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChangeTrackerTest {
    @Test
    fun `aggregates tool diffs and tracks snapshots`() {
        val tempDir = Files.createTempDirectory("openair-change-tracker")
        try {
            val file = tempDir.resolve("src/main.cpp")
            Files.createDirectories(file.parent)
            Files.writeString(file, "int main() { return 0; }\n")

            val tracker = ChangeTracker()
            tracker.recordBeforeIfAbsent(tempDir, "src/main.cpp")
            Files.writeString(file, "int main() { return 1; }\n")

            val entries = listOf(
                AgentEntry(
                    type = "tool",
                    id = "t1",
                    kind = "edit",
                    status = AgentToolStatus.COMPLETED,
                    locations = listOf("src/main.cpp"),
                    diffs = listOf(AgentToolDiff("src/main.cpp", added = 1, removed = 1)),
                ),
            )
            val changes = tracker.listChanges(tempDir, entries)
            assertEquals(1, changes.size)
            assertEquals("src/main.cpp", changes[0].path)
            assertEquals("modified", changes[0].status)
            assertEquals(1, changes[0].added)
            assertEquals(1, changes[0].removed)
            assertTrue(changes[0].canRollback)

            val snap = tracker.getSnapshot(tempDir, "src/main.cpp")!!
            assertTrue(NativeDiffOpener.rollbackFile(tempDir, "src/main.cpp", snap))
            assertEquals("int main() { return 0; }\n", Files.readString(file))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `marks new files as added and deletes on rollback`() {
        val tempDir = Files.createTempDirectory("openair-change-new")
        try {
            val tracker = ChangeTracker()
            tracker.recordBeforeIfAbsent(tempDir, "new.hpp")
            val newFile = tempDir.resolve("new.hpp")
            Files.writeString(newFile, "#pragma once\n")

            val changes = tracker.listChanges(tempDir, emptyList())
            assertEquals(1, changes.size)
            assertEquals("added", changes[0].status)

            val snap = tracker.getSnapshot(tempDir, "new.hpp")!!
            assertTrue(NativeDiffOpener.rollbackFile(tempDir, "new.hpp", snap))
            assertFalse(Files.exists(newFile))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
