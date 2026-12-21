package com.alexatv.controller.remote

import com.alexatv.controller.controllers.ContentSearchController
import com.alexatv.controller.model.AppSlot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey

class RemoteV2ProtocolTest {

    @Test
    fun generatesValidSelfSignedX509CertificateAndRestoresCleanly() {
        val identity = SelfSignedCertGenerator.generate("AlexaTVController")
        identity.certificate.verify(identity.certificate.publicKey)
        assertTrue(identity.certificate.subjectX500Principal.name.contains("AlexaTVController"))
        assertTrue(identity.certificate.publicKey is RSAPublicKey)

        val restored = SelfSignedCertGenerator.restore(
            identity.privateKeyBase64,
            identity.certificateBase64
        )
        assertNotNull(restored)
        assertArrayEquals(identity.certificate.encoded, restored!!.certificate.encoded)
    }

    @Test
    fun computesOfficialPoloV2Sha256PairingSecretAndRejectsWrongPin() {
        val client = SelfSignedCertGenerator.generate("Client")
        val server = SelfSignedCertGenerator.generate("Server")

        val clientRsa = client.certificate.publicKey as RSAPublicKey
        val serverRsa = server.certificate.publicKey as RSAPublicKey

        val nonce = byteArrayOf(0xAB.toByte(), 0xCD.toByte())
        val expectedDigest = MessageDigest.getInstance("SHA-256").apply {
            update(SelfSignedCertGenerator.bigIntToUnsignedBytes(clientRsa.modulus))
            update(SelfSignedCertGenerator.bigIntToUnsignedBytes(clientRsa.publicExponent))
            update(SelfSignedCertGenerator.bigIntToUnsignedBytes(serverRsa.modulus))
            update(SelfSignedCertGenerator.bigIntToUnsignedBytes(serverRsa.publicExponent))
            update(nonce)
        }.digest()

        val validPin = "%02XABCD".format(expectedDigest[0].toInt() and 0xFF)
        val computed = SelfSignedCertGenerator.computeAndVerifyPairingSecret(
            client.certificate,
            server.certificate,
            validPin
        )
        assertArrayEquals(expectedDigest, computed)

        val wrongFirstByte = ((expectedDigest[0].toInt() and 0xFF) xor 0xFF)
        val badPin = "%02XABCD".format(wrongFirstByte)
        val failed = runCatching {
            SelfSignedCertGenerator.computeAndVerifyPairingSecret(
                client.certificate,
                server.certificate,
                badPin
            )
        }.isFailure
        assertTrue("Bad PIN must fail SHA-256 check byte verification", failed)
    }

    @Test
    fun stripsLeadingZeroSignByteFromBigIntegerModulus() {
        // High bit set (0x80) causes BigInteger.toByteArray() to prepend 0x00
        val value = BigInteger(1, byteArrayOf(0x80.toByte(), 0x01, 0x02))
        val unsigned = SelfSignedCertGenerator.bigIntToUnsignedBytes(value)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x01, 0x02), unsigned)
    }

    @Test
    fun encodesAndFramesRemoteV2AndPoloProtobufMessages() {
        val keyInject = RemoteProtoCodec.encodeRemoteKeyInject(keyCode = 19, direction = 3)
        val out = ByteArrayOutputStream()
        RemoteProtoCodec.writeFramedMessage(out, keyInject)
        val readBack = RemoteProtoCodec.readFramedMessage(ByteArrayInputStream(out.toByteArray()))
        assertArrayEquals(keyInject, readBack)

        val pingResp = RemoteProtoCodec.encodeRemotePingResponse(42)
        assertTrue(pingResp.isNotEmpty())

        val pairReq = RemoteProtoCodec.encodePairingRequest("Alexa TV Controller")
        val decodedOuter = RemoteProtoCodec.decodePairingOuter(pairReq)
        assertEquals(RemoteProtoCodec.PAIRING_PROTOCOL_VERSION, decodedOuter.protocolVersion)
        assertEquals(RemoteProtoCodec.PAIRING_STATUS_OK, decodedOuter.status)
    }

    @Test
    fun extractsYoutubeVideoIdAndResolvesStreamingSlots() {
        val sampleHtml = """{"contents":{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"runs":[{"text":"Test"}]}}}}"""
        assertEquals("dQw4w9WgXcQ", ContentSearchController.extractFirstYoutubeVideoId(sampleHtml))
        assertTrue(ContentSearchController.isValidYoutubeVideoId("dQw4w9WgXcQ"))
        assertEquals(AppSlot.YOUTUBE, ContentSearchController.resolveStreamingSlot(""))
        assertEquals(AppSlot.NETFLIX, ContentSearchController.resolveStreamingSlot("Netflix"))
        assertEquals(AppSlot.DISNEY, ContentSearchController.resolveStreamingSlot("Disney Plus"))
        assertEquals(AppSlot.PRIME_VIDEO, ContentSearchController.resolveStreamingSlot("Amazon Prime Video"))
        assertEquals(AppSlot.SPOTIFY, ContentSearchController.resolveStreamingSlot("Spotify"))
    }
}
