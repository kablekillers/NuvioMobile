package com.nuvio.app.features.tvremote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class TvProtoTest {
    @Test
    fun keyPressRoundTripsThroughTheFraming() {
        // remote_key_inject { key_code = DPAD_CENTER (23), direction = SHORT (3) }
        val payload = ProtoWriter().message(10) { int(1, 23); int(2, 3) }.toByteArray()
        assertContentEquals(byteArrayOf(0x52, 0x04, 0x08, 0x17, 0x10, 0x03), payload)
        val out = ByteArrayOutputStream()
        ProtoWriter.writeFramed(out, payload)
        val back = ProtoMessage(ProtoWriter.readFramed(ByteArrayInputStream(out.toByteArray())))
        val inject = back.message(10)!!
        assertEquals(23L, inject.long(1))
        assertEquals(3L, inject.long(2))
    }

    @Test
    fun largeVarintsAndNestedStrings() {
        val bytes = ProtoWriter().int(1, 2).int(2, 200).message(10) { string(1, "com.kablekillers.mobile") }.toByteArray()
        val message = ProtoMessage(bytes)
        assertEquals(2L, message.long(1))
        assertEquals(200L, message.long(2))
        assertEquals("com.kablekillers.mobile", (message.message(10)!!.fields[1]!!.first() as ByteArray).decodeToString())
    }

    @Test
    fun googleTvKeyCodes() {
        assertEquals(23, GoogleTvRemoteClient.keyCode(TvKey.Ok))
        assertEquals(4, GoogleTvRemoteClient.keyCode(TvKey.Back))
        assertEquals(85, GoogleTvRemoteClient.keyCode(TvKey.PlayPause))
    }
}
