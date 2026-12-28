package com.openair.acp

import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AcpDialectTest {
    @Test
    fun `detects v1 initialize response`() {
        val resp = JsonParser.parseString(
            """{
                "protocolVersion": 1,
                "agentInfo": {"name": "agy", "version": "1.5.32"},
                "agentCapabilities": {
                    "loadSession": true,
                    "promptCapabilities": {"image": true}
                }
            }""",
        ).asJsonObject
        val neg = Negotiated.fromInitialize(resp)
        assertEquals(1, neg.generation)
        assertEquals("agy", neg.agentName)
        assertEquals("1.5.32", neg.agentVersion)
        assertTrue(neg.loadSession)
        assertFalse(neg.resumeInsteadOfLoad)
        assertTrue(neg.supportsImage)
    }

    @Test
    fun `detects v2 initialize response by info object`() {
        val resp = JsonParser.parseString(
            """{
                "protocolVersion": 2,
                "info": {"name": "@agentclientprotocol/claude-agent-acp", "version": "0.97.0"},
                "capabilities": {
                    "session": {
                        "prompt": {"image": {}},
                        "fork": {},
                        "mcp": {"http": {}, "stdio": {}}
                    }
                },
                "authMethods": [{"methodId": "oauth", "name": "OAuth"}]
            }""",
        ).asJsonObject
        val neg = Negotiated.fromInitialize(resp)
        assertEquals(2, neg.generation)
        assertEquals("0.97.0", neg.agentVersion)
        assertTrue(neg.loadSession)
        assertTrue(neg.supportsFork)
        assertTrue(neg.supportsImage)
        assertEquals("oauth", neg.authMethods.first().str("id"))
    }

    @Test
    fun `converts v2 permission request to v1 toolCall shape`() {
        val v2 = JsonParser.parseString(
            """{
                "title": "Run cmake --build",
                "subject": {
                    "type": "tool_call",
                    "toolCall": {"toolCallId": "tc-1", "kind": "execute", "rawInput": {"command": "cmake --build build"}}
                },
                "options": [{"optionId": "allow", "name": "Allow once", "kind": "allow_once"}]
            }""",
        ).asJsonObject
        val v1 = AcpDialect.v1PermissionRequest(v2)
        val toolCall = v1.obj("toolCall")!!
        assertEquals("Run cmake --build", toolCall.str("title"))
        assertEquals("tc-1", toolCall.str("toolCallId"))
        assertEquals("cmake --build build", toolCall.obj("rawInput")?.str("command"))
    }

    @Test
    fun `detects auth required errors`() {
        assertTrue(JsonRpcException.isAuthRequired(JsonRpcException.AUTH_REQUIRED, "nope"))
        assertTrue(JsonRpcException.isAuthRequired(-32001, "User is not logged in"))
        assertFalse(JsonRpcException.isAuthRequired(-32603, "Disk full"))
    }
}
