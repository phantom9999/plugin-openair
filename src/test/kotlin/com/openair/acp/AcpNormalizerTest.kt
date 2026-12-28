package com.openair.acp

import com.google.gson.JsonParser
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AcpNormalizerTest {
    @Test
    fun `drops user_message and state_update`() {
        val norm = AcpNormalizer()
        val user = JsonParser.parseString("""{"sessionUpdate":"user_message","content":{"text":"hi"}}""").asJsonObject
        val state = JsonParser.parseString("""{"sessionUpdate":"state_update","state":"running"}""").asJsonObject
        assertTrue(norm.normalize("s1", user).isEmpty())
        assertTrue(norm.normalize("s1", state).isEmpty())
    }

    @Test
    fun `deduplicates agent_message tail after chunks`() {
        val norm = AcpNormalizer()
        val c1 = JsonParser.parseString(
            """{"sessionUpdate":"agent_message_chunk","messageId":"m1","content":{"type":"text","text":"Hello "}}""",
        ).asJsonObject
        val full = JsonParser.parseString(
            """{"sessionUpdate":"agent_message","messageId":"m1","content":[{"type":"text","text":"Hello world"}]}""",
        ).asJsonObject

        val r1 = norm.normalize("s1", c1)
        assertEquals(1, r1.size)
        assertEquals("Hello ", r1[0].obj("content")?.str("text"))

        val r2 = norm.normalize("s1", full)
        assertEquals(1, r2.size)
        assertEquals("agent_message_chunk", r2[0].str("sessionUpdate"))
        assertEquals("world", r2[0].obj("content")?.str("text"))
    }

    @Test
    fun `promotes first tool_call_update to tool_call and streams terminal output`() {
        val norm = AcpNormalizer()
        val firstTool = JsonParser.parseString(
            """{"sessionUpdate":"tool_call_update","toolCallId":"t1","name":"Bash","content":[{"type":"terminal","terminalId":"term-1"}]}""",
        ).asJsonObject
        val out1 = norm.normalize("s1", firstTool)
        assertEquals("tool_call", out1[0].str("sessionUpdate"))
        assertEquals("Bash", out1[0].str("title"))

        val b64 = Base64.getEncoder().encodeToString("build ok\n".toByteArray(Charsets.UTF_8))
        val termChunk = JsonParser.parseString(
            """{"sessionUpdate":"terminal_output_chunk","terminalId":"term-1","data":"$b64"}""",
        ).asJsonObject
        val out2 = norm.normalize("s1", termChunk)
        assertEquals(1, out2.size)
        assertEquals("tool_call_update", out2[0].str("sessionUpdate"))
        assertEquals("t1", out2[0].str("toolCallId"))
        val text = out2[0].arr("content")?.get(0)?.asJsonObject?.obj("content")?.str("text")
        assertEquals("build ok\n", text)
    }

    @Test
    fun `normalizes plan_update and plan_removed`() {
        val norm = AcpNormalizer()
        val plan = JsonParser.parseString(
            """{"sessionUpdate":"plan_update","plan":{"type":"items","planId":"p1","entries":[{"content":"Step 1","status":"in_progress"}]}}""",
        ).asJsonObject
        val out1 = norm.normalize("s1", plan)
        assertEquals("plan", out1[0].str("sessionUpdate"))
        assertEquals(1, out1[0].arr("entries")?.size())

        val remove = JsonParser.parseString("""{"sessionUpdate":"plan_removed","planId":"p1"}""").asJsonObject
        val out2 = norm.normalize("s1", remove)
        assertEquals("plan", out2[0].str("sessionUpdate"))
        assertEquals(0, out2[0].arr("entries")?.size())
    }

    @Test
    fun `normalizes v2 diff without git b prefix and preserves unifiedDiff`() {
        val norm = AcpNormalizer()
        val update = JsonParser.parseString(
            """{
                "sessionUpdate": "tool_call_update",
                "toolCallId": "edit-1",
                "name": "Edit",
                "content": [{
                    "type": "diff",
                    "changes": [{"path": "/repo/CMakeLists.txt"}],
                    "patch": {
                        "text": "--- CMakeLists.txt\n+++ CMakeLists.txt\n@@ -1,1 +1,1 @@\n-set(CMAKE_CXX_STANDARD 17)\n+set(CMAKE_CXX_STANDARD 14)"
                    }
                }]
            }""",
        ).asJsonObject
        val out = norm.normalize("s1", update)
        val diff = out[0].arr("content")?.get(0)?.asJsonObject!!
        assertEquals("/repo/CMakeLists.txt", diff.str("path"))
        assertEquals("set(CMAKE_CXX_STANDARD 17)", diff.str("oldText"))
        assertEquals("set(CMAKE_CXX_STANDARD 14)", diff.str("newText"))
        assertTrue(diff.str("unifiedDiff")!!.contains("+set(CMAKE_CXX_STANDARD 14)"))
    }
}
