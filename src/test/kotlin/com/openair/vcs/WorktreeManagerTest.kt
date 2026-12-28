package com.openair.vcs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorktreeManagerTest {
    @Test
    fun `validates safe relative paths`() {
        assertEquals("src/main.cpp", WorktreeManager.safeRelative("src\\main.cpp"))
        assertEquals("CMakeLists.txt", WorktreeManager.safeRelative(" CMakeLists.txt "))
        assertNull(WorktreeManager.safeRelative("../secret"))
        assertNull(WorktreeManager.safeRelative("/etc/passwd"))
        assertNull(WorktreeManager.safeRelative("   "))
    }
}
