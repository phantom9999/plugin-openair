package com.openair.ide.editor

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import javax.swing.Icon

object OpenAirFileType : FileType {
    override fun getName(): String = "OpenAir Chat"
    override fun getDescription(): String = "OpenAir coding agent session tab"
    override fun getDefaultExtension(): String = "openair"
    override fun getIcon(): Icon = AllIcons.Toolwindows.ToolWindowMessages
    override fun isBinary(): Boolean = false
    override fun isReadOnly(): Boolean = true
    override fun getCharset(file: VirtualFile, content: ByteArray): String = "UTF-8"
}

class OpenAirVirtualFile private constructor(
    val key: String,
    val isNewTask: Boolean,
    val taskId: String?,
    val providerId: String?,
    @Volatile var displayTitle: String,
) : LightVirtualFile(displayTitle, OpenAirFileType, "") {

    init {
        isWritable = false
    }

    override fun getName(): String = displayTitle

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpenAirVirtualFile) return false
        return key == other.key
    }

    override fun hashCode(): Int = key.hashCode()

    companion object {
        fun newTask(): OpenAirVirtualFile = OpenAirVirtualFile(
            key = "new-task",
            isNewTask = true,
            taskId = null,
            providerId = null,
            displayTitle = "New Task",
        )

        fun session(taskId: String, title: String, providerId: String? = "claude-acp"): OpenAirVirtualFile =
            OpenAirVirtualFile(
                key = "session:$taskId",
                isNewTask = false,
                taskId = taskId,
                providerId = providerId,
                displayTitle = title,
            )
    }
}
