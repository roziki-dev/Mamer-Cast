package com.mamercast.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastQrPayloadTest {

    @Test
    fun encodesAndParsesValidQrPayload() {
        val raw = CastQrPayload.encode(host = "192.168.1.42", port = 19500, name = "Living Room TV")
        val parsed = CastQrPayload.parse(raw)

        assertEquals(CastEndpoint(host = "192.168.1.42", port = 19500, name = "Living Room TV"), parsed)
    }

    @Test
    fun rejectsInvalidQrPayloads() {
        assertNull(CastQrPayload.parse("https://example.com"))
        assertNull(CastQrPayload.parse("mamercast://connect?host=192.168.1.10&port=99999"))
        assertNull(CastQrPayload.parse("mamercast://connect?port=19500"))
        assertNull(CastQrPayload.parse(""))
    }
}
