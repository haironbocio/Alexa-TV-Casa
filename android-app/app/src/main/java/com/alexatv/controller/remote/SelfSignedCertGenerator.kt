package com.alexatv.controller.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

data class ClientIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    val privateKeyBase64: String,
    val certificateBase64: String
)

/**
 * Genera y reconstruye una identidad RSA-2048 + certificado X.509 v3 autofirmado en Kotlin puro
 * (sin depender de BouncyCastle ni de implementaciones inconsistentes de Hardware Keystore en TV Box AOSP).
 * También calcula el hash SHA-256 oficial del protocolo Google TV Pairing (Polo v2).
 */
object SelfSignedCertGenerator {

    private val OID_SHA256_WITH_RSA = intArrayOf(1, 2, 840, 113549, 1, 1, 11)
    private val OID_COMMON_NAME = intArrayOf(2, 5, 4, 3)
    private val OID_BASIC_CONSTRAINTS = intArrayOf(2, 5, 29, 19)

    fun generate(commonName: String = "AlexaTVController"): ClientIdentity {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair: KeyPair = kpg.generateKeyPair()

        val certDer = buildSelfSignedX509Der(keyPair, commonName)
        val cert = parseX509(certDer)

        return ClientIdentity(
            privateKey = keyPair.private,
            certificate = cert,
            privateKeyBase64 = Base64.getEncoder().encodeToString(keyPair.private.encoded),
            certificateBase64 = Base64.getEncoder().encodeToString(certDer)
        )
    }

    fun restore(privateKeyBase64: String, certificateBase64: String): ClientIdentity? {
        return runCatching {
            val privBytes = Base64.getDecoder().decode(privateKeyBase64)
            val certBytes = Base64.getDecoder().decode(certificateBase64)
            val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val cert = parseX509(certBytes)
            ClientIdentity(
                privateKey = privateKey,
                certificate = cert,
                privateKeyBase64 = privateKeyBase64,
                certificateBase64 = certificateBase64
            )
        }.getOrNull()
    }

    fun parseX509(derBytes: ByteArray): X509Certificate {
        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(derBytes)) as X509Certificate
    }

    /**
     * Construye un SSLContext mTLS usando un X509ExtendedKeyManager que SIEMPRE presenta el
     * certificado cliente autofirmado (equivalente a OpenSSL load_cert_chain) sin filtrarlo por
     * el campo issuers del CertificateRequest del servidor en el puerto 6466.
     */
    fun createLocalMtlsContext(
        identity: ClientIdentity,
        onServerCertCaptured: ((X509Certificate) -> Unit)? = null
    ): SSLContext {
        val alwaysSendClientKeyManager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> =
                arrayOf("client")

            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String = "client"

            override fun chooseEngineClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String = "client"

            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = null

            override fun getCertificateChain(alias: String?): Array<X509Certificate> =
                arrayOf(identity.certificate)

            override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
        }

        val capturingTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                if (leaf != null) {
                    onServerCertCaptured?.invoke(leaf)
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        return SSLContext.getInstance("TLS").apply {
            init(
                arrayOf<KeyManager>(alwaysSendClientKeyManager),
                arrayOf<TrustManager>(capturingTrustManager),
                SecureRandom()
            )
        }
    }

    /**
     * Calcula el secreto SHA-256 del protocolo Polo v2 (Android TV Remote v2):
     * SHA256(clientModulus || clientExponent || serverModulus || serverExponent || pinBytes[1..2])
     * y verifica que digest[0] == pinBytes[0].
     */
    fun computeAndVerifyPairingSecret(
        clientCert: X509Certificate,
        serverCert: X509Certificate,
        hexPin: String
    ): ByteArray {
        val cleanPin = hexPin.trim().uppercase(Locale.US)
        require(cleanPin.length == 6 && cleanPin.all { it in "0123456789ABCDEF" }) {
            "El PIN debe tener exactamente 6 caracteres hexadecimales (0-9, A-F)."
        }

        val clientRsa = clientCert.publicKey as? RSAPublicKey
            ?: throw IllegalStateException("El certificado cliente no contiene clave pública RSA.")
        val serverRsa = serverCert.publicKey as? RSAPublicKey
            ?: throw IllegalStateException("El certificado del TV no contiene clave pública RSA.")

        val pinBytes = hexToBytes(cleanPin)
        val expectedCheckByte = pinBytes[0]
        val nonceBytes = pinBytes.copyOfRange(1, 3)

        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(bigIntToUnsignedBytes(clientRsa.modulus))
            update(bigIntToUnsignedBytes(clientRsa.publicExponent))
            update(bigIntToUnsignedBytes(serverRsa.modulus))
            update(bigIntToUnsignedBytes(serverRsa.publicExponent))
            update(nonceBytes)
        }.digest()

        if (digest[0] != expectedCheckByte) {
            throw IllegalArgumentException(
                "El PIN '$cleanPin' no coincide con la verificación criptográfica del televisor."
            )
        }
        return digest
    }

    internal fun bigIntToUnsignedBytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return if (raw.size > 1 && raw[0] == 0.toByte()) {
            raw.copyOfRange(1, raw.size)
        } else {
            raw
        }
    }

    internal fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Cadena hexadecimal de longitud impar" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Carácter hexadecimal inválido en '$hex'" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun buildSelfSignedX509Der(keyPair: KeyPair, commonName: String): ByteArray {
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)
        val now = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        now.add(Calendar.DAY_OF_YEAR, -1)
        val notBefore = now.time
        val later = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        later.add(Calendar.YEAR, 20)
        val notAfter = later.time

        val algId = derSequence(derOid(OID_SHA256_WITH_RSA), derNull())
        val name = derSequence(
            derSet(
                derSequence(
                    derOid(OID_COMMON_NAME),
                    derUtf8String(commonName)
                )
            )
        )
        val validity = derSequence(
            derUtcTime(notBefore),
            derUtcTime(notAfter)
        )
        // [0] EXPLICIT INTEGER 2 (X.509 v3)
        val versionField = derExplicitTag(0, derInteger(BigInteger.valueOf(2)))
        // [3] EXPLICIT Extensions { BasicConstraints(CA=TRUE, pathLen=0) }
        val basicConstraintsValue = derSequence(byteArrayOf(0x01, 0x01, 0xFF.toByte()), derInteger(BigInteger.ZERO))
        val basicConstraintsExt = derSequence(
            derOid(OID_BASIC_CONSTRAINTS),
            derOctetString(basicConstraintsValue)
        )
        val extensionsField = derExplicitTag(3, derSequence(basicConstraintsExt))

        val tbsCertificate = derSequence(
            versionField,
            derInteger(serial),
            algId,
            name,
            validity,
            name,
            keyPair.public.encoded, // Ya es un SubjectPublicKeyInfo DER válido
            extensionsField
        )

        val signer = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbsCertificate)
        }
        val signatureBytes = signer.sign()

        return derSequence(
            tbsCertificate,
            algId,
            derBitString(signatureBytes)
        )
    }

    private fun derSequence(vararg items: ByteArray): ByteArray = derConstructed(0x30, items)
    private fun derSet(vararg items: ByteArray): ByteArray = derConstructed(0x31, items)
    private fun derExplicitTag(tagNum: Int, content: ByteArray): ByteArray =
        derConstructed(0xA0 or tagNum, arrayOf(content))

    private fun derConstructed(tag: Int, items: Array<out ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        items.forEach { body.write(it) }
        return derWrap(tag, body.toByteArray())
    }

    private fun derInteger(value: BigInteger): ByteArray = derWrap(0x02, value.toByteArray())

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derUtf8String(text: String): ByteArray = derWrap(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derOctetString(bytes: ByteArray): ByteArray = derWrap(0x04, bytes)

    private fun derBitString(bytes: ByteArray): ByteArray {
        val payload = ByteArray(bytes.size + 1)
        payload[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, payload, 1, bytes.size)
        return derWrap(0x03, payload)
    }

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derWrap(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        require(arcs.size >= 2)
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = IntArray(5)
            var len = 0
            stack[len++] = v and 0x7F
            v = v ushr 7
            while (v > 0) {
                stack[len++] = (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (j in len - 1 downTo 0) {
                out.write(stack[j])
            }
        }
        return derWrap(0x06, out.toByteArray())
    }

    private fun derWrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 65536 -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }
}
