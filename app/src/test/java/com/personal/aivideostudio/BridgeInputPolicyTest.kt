package com.personal.aivideostudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeInputPolicyTest {
    @Test fun acceptsValidProjectJson() {
        BridgeInputPolicy.validateProjectJson("""{"title":"Test project","clips":[{"subtitle":"Urdu text"}]}""")
    }

    @Test fun rejectsEmptyOrInvalidJson() {
        assertFalse(runCatching { BridgeInputPolicy.validateProjectJson("") }.isSuccess)
        assertFalse(runCatching { BridgeInputPolicy.validateProjectJson("not-json") }.isSuccess)
    }

    @Test fun rejectsOversizedProjectPayload() {
        val payload = "{\"text\":\"" + "x".repeat(20 * 1024 * 1024) + "\"}"
        assertFalse(runCatching { BridgeInputPolicy.validateProjectJson(payload) }.isSuccess)
    }

    @Test fun validatesRequestIds() {
        assertTrue(BridgeInputPolicy.isSafeRequestId("request-123_abc"))
        assertFalse(BridgeInputPolicy.isSafeRequestId("bad id;alert(1)"))
    }

    @Test fun sanitizesMimeAndFileNames() {
        assertEquals("video/mp4", BridgeInputPolicy.safeMimeType("video/mp4"))
        assertEquals("video/mp4", BridgeInputPolicy.safeMimeType("video/mp4;codecs=avc1"))
        assertEquals("application/octet-stream", BridgeInputPolicy.safeMimeType("javascript:alert(1)"))
        assertEquals("safe_name.mp4", BridgeInputPolicy.safeFileName("../safe_name.mp4"))
    }
}
