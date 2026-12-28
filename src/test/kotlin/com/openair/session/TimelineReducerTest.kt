package com.openair.session

import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimelineReducerTest {
    @Test
    fun `merges consecutive agent and thought chunks and respects seal`() {
        val r = TimelineReducer()
        r.apply(JsonParser.parseString("""{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"Think "}}""").asJsonObject)
        r.apply(JsonParser.parseString("""{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"more"}}""").asJsonObject)
        r.apply(JsonParser.parseString("""{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Hi "}}""").asJsonObject)
        r.apply(JsonParser.parseString("""{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"there"}}""").asJsonObject)
        r.seal()
        r.apply(JsonParser.parseString("""{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Next"}}""").asJsonObject)

        val entries = r.snapshot()
        assertEquals(3, entries.size)
        assertEquals("thought", entries[0].type)
        assertEquals("Think more", entries[0].text)
        assertEquals("Hi there", entries[1].text)
        assertEquals("Next", entries[2].text)
    }

    @Test
    fun `infers tool kind from rawInput and extracts diff counts`() {
        val r = TimelineReducer()
        r.apply(
            JsonParser.parseString(
                """{
                    "sessionUpdate": "tool_call",
                    "toolCallId": "tc-1",
                    "title": "edit_file",
                    "kind": "other",
                    "status": "in_progress",
                    "rawInput": {"file_path": "src/main.cpp", "new_string": "int x = 1;"}
                }""",
            ).asJsonObject,
        )
        r.apply(
            JsonParser.parseString(
                """{
                    "sessionUpdate": "tool_call_update",
                    "toolCallId": "tc-1",
                    "status": "completed",
                    "content": [{
                        "type": "diff",
                        "path": "src/main.cpp",
                        "oldText": "int x = 0;\nreturn x;",
                        "newText": "int x = 1;\nreturn x;"
                    }]
                }""",
            ).asJsonObject,
        )

        val tool = r.snapshot().single()
        assertEquals("edit", tool.kind)
        assertEquals("main.cpp", tool.title)
        assertEquals(AgentToolStatus.COMPLETED, tool.status)
        assertEquals(listOf("src/main.cpp"), tool.locations)
        val diff = tool.diffs!!.single()
        assertEquals(1, diff.added)
        assertEquals(1, diff.removed)
    }

    @Test
    fun `tracks and resolves permission requests`() {
        val r = TimelineReducer()
        r.pushPermission(
            permissionId = 7,
            title = "Run tests",
            command = "ctest --output-on-failure",
            options = listOf(AgentPermissionOption("allow", "Allow once", "allow_once")),
        )
        assertTrue(r.resolvePermission(7, "Allow once"))
        val p = r.snapshot().single()
        assertEquals("permission", p.type)
        assertEquals("Allow once", p.chosen)
    }

    @Test
    fun `truncates oversized tool output keeping tail`() {
        val big = "a".repeat(TimelineReducer.MAX_OUTPUT + 500) + "TAIL_END"
        val out = TimelineReducer.truncateTail(big, TimelineReducer.MAX_OUTPUT)
        assertTrue(out.endsWith("TAIL_END"))
        assertTrue(out.startsWith("…(truncated)\n"))
    }

    @Test
    fun `handles subagent upsert elicitation and rollback truncate`() {
        val r = TimelineReducer()
        r.pushUser("first prompt")
        r.upsertSubagent(
            "sub-1",
            JsonParser.parseString(
                """{"title":"Explore","description":"Scan src/","state":{"state":"running"}}""",
            ).asJsonObject,
        )
        r.updateSubagentStats("sub-1", toolsCount = 3, activity = "Read CMakeLists.txt", reply = "Done")
        r.upsertSubagent(
            "sub-1",
            JsonParser.parseString("""{"state":{"state":"idle","stopReason":"end_turn"}}""").asJsonObject,
        )
        val sub = r.snapshot()[1]
        assertEquals("subagent", sub.type)
        assertEquals("done", sub.subagentStatus)
        assertEquals(3, sub.toolsCount)
        assertEquals("Read CMakeLists.txt", sub.activity)

        r.pushElicitation(9, "Pick target", emptyList(), null)
        assertTrue(r.resolveElicitation(9, "Submitted"))
        assertEquals("Submitted", r.snapshot()[2].chosen)

        val removedText = r.truncateBefore(0)
        assertEquals("first prompt", removedText)
        assertEquals(0, r.snapshot().size)
    }

    @Test
    fun `does not emit phantom minus one for empty diff and falls back to rawInput`() {
        val r = TimelineReducer()
        r.apply(
            JsonParser.parseString(
                """{
                    "sessionUpdate": "tool_call",
                    "toolCallId": "tc-empty",
                    "title": "Edit CMakeLists.txt",
                    "kind": "edit",
                    "status": "completed",
                    "rawInput": {
                        "file_path": "/repo/CMakeLists.txt",
                        "old_string": "set(CMAKE_CXX_STANDARD 17)",
                        "new_string": "set(CMAKE_CXX_STANDARD 14)"
                    },
                    "content": [{
                        "type": "diff",
                        "path": "/repo/CMakeLists.txt",
                        "oldText": "",
                        "newText": ""
                    }]
                }""",
            ).asJsonObject,
        )
        val diff = r.snapshot().single().diffs!!.single()
        assertEquals(1, diff.added)
        assertEquals(1, diff.removed)
        assertTrue(diff.patch!!.contains("-set(CMAKE_CXX_STANDARD 17)"))
        assertTrue(diff.patch!!.contains("+set(CMAKE_CXX_STANDARD 14)"))
    }
}
