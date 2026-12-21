package com.alexatv.controller.network

import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolCodecTest {

    @Test
    fun buildsSecureWssUrlAndRejectsInsecureHttp() {
        assertEquals(
            "wss://tv.example.com/ws/device/tvr3-01",
            ProtocolCodec.buildWebSocketUrl("https://tv.example.com/", "tvr3-01")
        )
        assertNull(ProtocolCodec.buildWebSocketUrl("http://tv.example.com", "tvr3-01"))
        assertNull(ProtocolCodec.buildWebSocketUrl("https://tv.example.com", ""))
    }

    @Test
    fun decodesCommandFrameAndEncodesAckCompatibleWithFastApi() {
        val incoming = """
            {
              "type": "command",
              "command_id": "cmd-abc-123",
              "command": "OPEN_YOUTUBE",
              "source": "Alexa",
              "payload": {"locale": "es-ES"}
            }
        """.trimIndent()

        val frame = ProtocolCodec.decodeServerFrame(incoming)
        assertTrue(frame is ServerWsFrame.Command)
        val cmdFrame = frame as ServerWsFrame.Command
        assertEquals("cmd-abc-123", cmdFrame.commandId)
        assertEquals("OPEN_YOUTUBE", cmdFrame.command)
        assertEquals("Alexa", cmdFrame.source)
        assertEquals("es-ES", cmdFrame.payload["locale"])

        val ackJson = ProtocolCodec.encodeAck(
            commandId = cmdFrame.commandId,
            result = CommandExecutionResult(
                command = "OPEN_YOUTUBE",
                status = CommandStatus.OK,
                message = "Abriendo YouTube en el televisor",
                detail = "Intent lanzado"
            )
        )
        val parsedAck = JSONObject(ackJson)
        assertEquals("ack", parsedAck.getString("type"))
        assertEquals("cmd-abc-123", parsedAck.getString("command_id"))
        assertEquals("OK", parsedAck.getString("status"))
        assertTrue(parsedAck.getBoolean("success"))
    }
}
