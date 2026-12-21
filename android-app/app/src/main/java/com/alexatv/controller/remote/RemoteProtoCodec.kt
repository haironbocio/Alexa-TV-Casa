package com.alexatv.controller.remote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Codificador/decodificador Protobuf ligero (wire format oficial con prefijo varint de longitud)
 * para Android TV Remote Protocol v2:
 * - polo.proto (puerto 6467 — emparejamiento)
 * - remotemessage.proto (puerto 6466 — control remoto nativo)
 */
object RemoteProtoCodec {

    // Estados de polo.proto OuterMessage
    const val PAIRING_PROTOCOL_VERSION = 2
    const val PAIRING_STATUS_OK = 200
    const val ENCODING_TYPE_HEXADECIMAL = 3
    const val ROLE_TYPE_INPUT = 1

    // Features bitmask de remotemessage.proto RemoteConfigure.code1
    const val FEATURE_PING = 1 shl 0
    const val FEATURE_KEY = 1 shl 1
    const val FEATURE_IME = 1 shl 2
    const val FEATURE_VOICE = 1 shl 3
    const val FEATURE_POWER = 1 shl 5
    const val FEATURE_VOLUME = 1 shl 6
    const val FEATURE_APP_LINK = 1 shl 9

    const val DEFAULT_CLIENT_FEATURES =
        FEATURE_PING or FEATURE_KEY or FEATURE_POWER or FEATURE_VOLUME or FEATURE_APP_LINK

    // RemoteDirection enum
    const val DIRECTION_START_LONG = 1
    const val DIRECTION_END_LONG = 2
    const val DIRECTION_SHORT = 3

    // --- Wire framing (length-delimited varint) ---

    fun writeFramedMessage(out: OutputStream, payload: ByteArray) {
        val header = ByteArrayOutputStream()
        writeVarint(header, payload.size.toLong())
        out.write(header.toByteArray())
        out.write(payload)
        out.flush()
    }

    fun readFramedMessage(input: InputStream): ByteArray {
        val length = readVarintFromStream(input)
        if (length < 0 || length > 1024 * 1024) {
            throw IllegalStateException("Longitud de mensaje Protobuf inválida: $length")
        }
        val buf = ByteArray(length.toInt())
        var offset = 0
        while (offset < buf.size) {
            val read = input.read(buf, offset, buf.size - offset)
            if (read == -1) throw EOFException("Conexión cerrada durante lectura de trama Protobuf")
            offset += read
        }
        return buf
    }

    // --- Polo Pairing (puerto 6467) ---

    fun encodePairingRequest(clientName: String, serviceName: String = "atvremote"): ByteArray {
        val req = ByteArrayOutputStream().apply {
            writeStringField(1, serviceName)
            writeStringField(2, clientName)
        }.toByteArray()
        return encodePairingOuter(fieldNumber = 10, body = req)
    }

    fun encodePairingOptions(): ByteArray {
        val encoding = ByteArrayOutputStream().apply {
            writeVarintField(1, ENCODING_TYPE_HEXADECIMAL.toLong())
            writeVarintField(2, 6L)
        }.toByteArray()
        val options = ByteArrayOutputStream().apply {
            writeBytesField(1, encoding) // input_encodings
            writeVarintField(3, ROLE_TYPE_INPUT.toLong()) // preferred_role
        }.toByteArray()
        return encodePairingOuter(fieldNumber = 20, body = options)
    }

    fun encodePairingConfiguration(): ByteArray {
        val encoding = ByteArrayOutputStream().apply {
            writeVarintField(1, ENCODING_TYPE_HEXADECIMAL.toLong())
            writeVarintField(2, 6L)
        }.toByteArray()
        val config = ByteArrayOutputStream().apply {
            writeBytesField(1, encoding) // encoding
            writeVarintField(2, ROLE_TYPE_INPUT.toLong()) // client_role
        }.toByteArray()
        return encodePairingOuter(fieldNumber = 30, body = config)
    }

    fun encodePairingSecret(secretDigest: ByteArray): ByteArray {
        val secret = ByteArrayOutputStream().apply {
            writeBytesField(1, secretDigest)
        }.toByteArray()
        return encodePairingOuter(fieldNumber = 40, body = secret)
    }

    private fun encodePairingOuter(fieldNumber: Int, body: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            writeVarintField(1, PAIRING_PROTOCOL_VERSION.toLong())
            writeVarintField(2, PAIRING_STATUS_OK.toLong())
            writeBytesField(fieldNumber, body)
        }.toByteArray()
    }

    data class PairingOuterFrame(
        val protocolVersion: Int,
        val status: Int,
        val hasPairingRequestAck: Boolean,
        val hasOptions: Boolean,
        val hasConfigurationAck: Boolean,
        val hasSecretAck: Boolean
    )

    fun decodePairingOuter(raw: ByteArray): PairingOuterFrame {
        var version = 0
        var status = 0
        var hasReqAck = false
        var hasOptions = false
        var hasConfigAck = false
        var hasSecretAck = false

        for (field in parseFields(raw)) {
            when (field.fieldNumber) {
                1 -> version = field.varintValue.toInt()
                2 -> status = field.varintValue.toInt()
                11 -> hasReqAck = true
                20 -> hasOptions = true
                31 -> hasConfigAck = true
                41 -> hasSecretAck = true
            }
        }
        return PairingOuterFrame(
            protocolVersion = version,
            status = status,
            hasPairingRequestAck = hasReqAck,
            hasOptions = hasOptions,
            hasConfigurationAck = hasConfigAck,
            hasSecretAck = hasSecretAck
        )
    }

    // --- Remote Control (puerto 6466) ---

    fun encodeRemoteConfigure(
        activeFeatures: Int,
        packageName: String = "atvremote",
        appVersion: String = "2.0.0"
    ): ByteArray {
        val deviceInfo = ByteArrayOutputStream().apply {
            writeVarintField(3, 1L) // unknown1 = 1
            writeStringField(4, "1") // unknown2 = "1"
            writeStringField(5, packageName)
            writeStringField(6, appVersion)
        }.toByteArray()
        val configure = ByteArrayOutputStream().apply {
            writeVarintField(1, activeFeatures.toLong())
            writeBytesField(2, deviceInfo)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(1, configure)
        }.toByteArray()
    }

    fun encodeRemoteSetActive(activeFeatures: Int): ByteArray {
        val activeMsg = ByteArrayOutputStream().apply {
            writeVarintField(1, activeFeatures.toLong())
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(2, activeMsg)
        }.toByteArray()
    }

    fun encodeRemotePingResponse(val1: Int): ByteArray {
        val pingResp = ByteArrayOutputStream().apply {
            if (val1 != 0) writeVarintField(1, val1.toLong())
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(9, pingResp)
        }.toByteArray()
    }

    fun encodeRemoteKeyInject(keyCode: Int, direction: Int = DIRECTION_SHORT): ByteArray {
        val inject = ByteArrayOutputStream().apply {
            writeVarintField(1, keyCode.toLong())
            writeVarintField(2, direction.toLong())
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(10, inject)
        }.toByteArray()
    }

    fun encodeRemoteAppLinkLaunch(appLink: String): ByteArray {
        val launch = ByteArrayOutputStream().apply {
            writeStringField(1, appLink)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(90, launch)
        }.toByteArray()
    }

    sealed class RemoteServerFrame {
        data class Configure(val supportedFeatures: Int) : RemoteServerFrame()
        data class SetActive(val active: Int) : RemoteServerFrame()
        data class PingRequest(val val1: Int) : RemoteServerFrame()
        data class Start(val started: Boolean) : RemoteServerFrame()
        data class VolumeLevel(val level: Int, val max: Int, val muted: Boolean) : RemoteServerFrame()
        data class Error(val value: Boolean) : RemoteServerFrame()
        data object Unknown : RemoteServerFrame()
    }

    fun decodeRemoteMessage(raw: ByteArray): RemoteServerFrame {
        for (field in parseFields(raw)) {
            when (field.fieldNumber) {
                1 -> {
                    val sub = parseFields(field.bytesValue)
                    val code1 = sub.firstOrNull { it.fieldNumber == 1 }?.varintValue?.toInt() ?: 0
                    return RemoteServerFrame.Configure(code1)
                }
                2 -> {
                    val sub = parseFields(field.bytesValue)
                    val active = sub.firstOrNull { it.fieldNumber == 1 }?.varintValue?.toInt() ?: 0
                    return RemoteServerFrame.SetActive(active)
                }
                3 -> {
                    val sub = parseFields(field.bytesValue)
                    val errVal = sub.firstOrNull { it.fieldNumber == 1 }?.varintValue != 0L
                    return RemoteServerFrame.Error(errVal)
                }
                8 -> {
                    val sub = parseFields(field.bytesValue)
                    val val1 = sub.firstOrNull { it.fieldNumber == 1 }?.varintValue?.toInt() ?: 0
                    return RemoteServerFrame.PingRequest(val1)
                }
                40 -> {
                    val sub = parseFields(field.bytesValue)
                    val started = sub.firstOrNull { it.fieldNumber == 1 }?.varintValue != 0L
                    return RemoteServerFrame.Start(started)
                }
                50 -> {
                    val sub = parseFields(field.bytesValue)
                    val max = sub.firstOrNull { it.fieldNumber == 6 }?.varintValue?.toInt() ?: 0
                    val level = sub.firstOrNull { it.fieldNumber == 7 }?.varintValue?.toInt() ?: 0
                    val muted = sub.firstOrNull { it.fieldNumber == 8 }?.varintValue != 0L
                    return RemoteServerFrame.VolumeLevel(level, max, muted)
                }
            }
        }
        return RemoteServerFrame.Unknown
    }

    // --- Primitivas Protobuf Wire ---

    private data class WireField(
        val fieldNumber: Int,
        val wireType: Int,
        val varintValue: Long = 0L,
        val bytesValue: ByteArray = ByteArray(0)
    )

    private fun parseFields(data: ByteArray): List<WireField> {
        val result = mutableListOf<WireField>()
        var pos = 0
        while (pos < data.size) {
            val (tag, nextPos) = readVarintFromArray(data, pos)
            pos = nextPos
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            when (wireType) {
                0 -> { // Varint
                    val (v, p2) = readVarintFromArray(data, pos)
                    pos = p2
                    result += WireField(fieldNumber, wireType, varintValue = v)
                }
                1 -> { // 64-bit
                    if (pos + 8 > data.size) break
                    pos += 8
                    result += WireField(fieldNumber, wireType)
                }
                2 -> { // Length-delimited
                    val (len, p2) = readVarintFromArray(data, pos)
                    pos = p2
                    val intLen = len.toInt()
                    if (intLen < 0 || pos + intLen > data.size) break
                    val slice = data.copyOfRange(pos, pos + intLen)
                    pos += intLen
                    result += WireField(fieldNumber, wireType, bytesValue = slice)
                }
                5 -> { // 32-bit
                    if (pos + 4 > data.size) break
                    pos += 4
                    result += WireField(fieldNumber, wireType)
                }
                else -> break
            }
        }
        return result
    }

    private fun ByteArrayOutputStream.writeVarintField(fieldNumber: Int, value: Long) {
        writeVarint(this, ((fieldNumber shl 3) or 0).toLong())
        writeVarint(this, value)
    }

    private fun ByteArrayOutputStream.writeStringField(fieldNumber: Int, value: String) {
        writeBytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun ByteArrayOutputStream.writeBytesField(fieldNumber: Int, value: ByteArray) {
        writeVarint(this, ((fieldNumber shl 3) or 2).toLong())
        writeVarint(this, value.size.toLong())
        write(value)
    }

    internal fun writeVarint(out: OutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    private fun readVarintFromStream(input: InputStream): Long {
        var shift = 0
        var result = 0L
        while (shift < 64) {
            val b = input.read()
            if (b == -1) throw EOFException("Fin de stream leyendo varint")
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw IllegalStateException("Varint malformado (>64 bits)")
    }

    private fun readVarintFromArray(data: ByteArray, startPos: Int): Pair<Long, Int> {
        var pos = startPos
        var shift = 0
        var result = 0L
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return result to pos
            shift += 7
        }
        throw IllegalStateException("Varint incompleto en buffer Protobuf")
    }
}
