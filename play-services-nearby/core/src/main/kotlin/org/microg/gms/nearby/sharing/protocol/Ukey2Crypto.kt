/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.microg.gms.nearby.sharing.proto.DeviceToDeviceMessage
import org.microg.gms.nearby.sharing.proto.EcP256PublicKey
import org.microg.gms.nearby.sharing.proto.EncScheme
import org.microg.gms.nearby.sharing.proto.GcmMetadata
import org.microg.gms.nearby.sharing.proto.GcmMetadataType
import org.microg.gms.nearby.sharing.proto.GenericPublicKey
import org.microg.gms.nearby.sharing.proto.Header
import org.microg.gms.nearby.sharing.proto.HeaderAndBody
import org.microg.gms.nearby.sharing.proto.PublicKeyType
import org.microg.gms.nearby.sharing.proto.SecureMessage
import org.microg.gms.nearby.sharing.proto.SigScheme
import org.microg.gms.nearby.sharing.proto.Ukey2ClientFinished
import org.microg.gms.nearby.sharing.proto.Ukey2ClientInit
import org.microg.gms.nearby.sharing.proto.Ukey2HandshakeCipher
import org.microg.gms.nearby.sharing.proto.Ukey2Message
import org.microg.gms.nearby.sharing.proto.Ukey2ServerInit
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

class Ukey2ProtocolException(message: String, cause: Throwable? = null) :
    GeneralSecurityException(message, cause)

object HkdfSha256 {
    private const val HASH_LEN = 32

    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int): ByteArray {
        require(length in 0..(255 * HASH_LEN)) { "Invalid HKDF output length: $length" }
        val actualSalt = if (salt == null || salt.isEmpty()) ByteArray(HASH_LEN) else salt
        val prk = hmacSha256(actualSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val toCopy = minOf(HASH_LEN, length - offset)
            System.arraycopy(t, 0, out, offset, toCopy)
            offset += toCopy
            counter++
        }
        return out
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha512(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(data)
}

object P256KeyCodec {
    private val P = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val A = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFC", 16)
    private val B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)

    val curveSpec: ECParameterSpec by lazy {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        (kpg.generateKeyPair().public as ECPublicKey).params
    }

    fun generateKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        return kpg.generateKeyPair()
    }

    fun encodeGenericPublicKey(publicKey: ECPublicKey): ByteArray {
        val w = publicKey.w
        validatePointOnCurve(w.affineX, w.affineY)
        val generic = GenericPublicKey(
            type = PublicKeyType.EC_P256,
            ec_p256_public_key = EcP256PublicKey(
                // UKEY2 / SecureMessage encodes signed two's-complement BigInteger bytes.
                x = w.affineX.toByteArray().toByteString(),
                y = w.affineY.toByteArray().toByteString(),
            )
        )
        return GenericPublicKey.ADAPTER.encode(generic)
    }

    fun decodeGenericPublicKey(encoded: ByteArray): ECPublicKey {
        val generic = try {
            GenericPublicKey.ADAPTER.decode(encoded)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed GenericPublicKey", e)
        }
        if (generic.type != PublicKeyType.EC_P256 || generic.ec_p256_public_key == null) {
            throw Ukey2ProtocolException("Unsupported GenericPublicKey type: ${generic.type}")
        }
        val ec = generic.ec_p256_public_key
        val xBytes = ec.x.toByteArray()
        val yBytes = ec.y.toByteArray()
        if (xBytes.isEmpty() || yBytes.isEmpty() || xBytes.size > 33 || yBytes.size > 33) {
            throw Ukey2ProtocolException("Invalid P-256 coordinate length")
        }
        val x = BigInteger(xBytes)
        val y = BigInteger(yBytes)
        validatePointOnCurve(x, y)
        val spec = ECPublicKeySpec(ECPoint(x, y), curveSpec)
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }

    fun validatePointOnCurve(x: BigInteger, y: BigInteger) {
        if (x <= BigInteger.ZERO || x >= P || y <= BigInteger.ZERO || y >= P) {
            throw Ukey2ProtocolException("EC P-256 coordinates out of field range")
        }
        val field = curveSpec.curve.field as ECFieldFp
        if (field.p != P) {
            throw Ukey2ProtocolException("Unexpected P-256 prime parameter")
        }
        val lhs = y.multiply(y).mod(P)
        val rhs = x.modPow(BigInteger.valueOf(3), P)
            .add(A.multiply(x))
            .add(B)
            .mod(P)
        if (lhs != rhs) {
            throw Ukey2ProtocolException("Point does not lie on secp256r1 curve")
        }
    }

    fun computeEcdhSha256(localKeyPair: KeyPair, peerPublicKey: ECPublicKey): ByteArray {
        validatePointOnCurve(peerPublicKey.w.affineX, peerPublicKey.w.affineY)
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localKeyPair.private)
        ka.doPhase(peerPublicKey, true)
        val rawSecret = ka.generateSecret()
        return HkdfSha256.sha256(rawSecret)
    }
}

object QuickSharePinDeriver {
    private const val MODULO = 9973
    private const val BASE_MULTIPLIER = 31

    /**
     * Exact implementation of Google Nearby Sharing `TokenToFourDigitString`:
     * treats auth token bytes as signed 8-bit values modulo 9973.
     */
    fun fromAuthToken(token: ByteArray): String {
        var hash = 0
        var multiplier = 1
        for (b in token) {
            val signedByte = b.toInt() // preserves sign (-128..127)
            hash = (hash + signedByte * multiplier) % MODULO
            multiplier = (multiplier * BASE_MULTIPLIER) % MODULO
        }
        return String.format(Locale.US, "%04d", abs(hash))
    }
}

data class Ukey2HandshakeResult(
    val authString: ByteArray,
    val pinCode: String,
    val secureContext: D2DSecureContext,
)

class D2DSecureContext(
    private val encodeMasterKey: ByteArray,
    private val decodeMasterKey: ByteArray,
) {
    private val encodeAesKey = HkdfSha256.derive(
        ikm = encodeMasterKey,
        salt = HkdfSha256.sha256("SecureMessage".toByteArray(Charsets.UTF_8)),
        info = "ENC:2".toByteArray(Charsets.UTF_8),
        length = 32
    )
    private val encodeMacKey = HkdfSha256.derive(
        ikm = encodeMasterKey,
        salt = HkdfSha256.sha256("SecureMessage".toByteArray(Charsets.UTF_8)),
        info = "SIG:1".toByteArray(Charsets.UTF_8),
        length = 32
    )
    private val decodeAesKey = HkdfSha256.derive(
        ikm = decodeMasterKey,
        salt = HkdfSha256.sha256("SecureMessage".toByteArray(Charsets.UTF_8)),
        info = "ENC:2".toByteArray(Charsets.UTF_8),
        length = 32
    )
    private val decodeMacKey = HkdfSha256.derive(
        ikm = decodeMasterKey,
        salt = HkdfSha256.sha256("SecureMessage".toByteArray(Charsets.UTF_8)),
        info = "SIG:1".toByteArray(Charsets.UTF_8),
        length = 32
    )

    private val sendLock = Any()
    private val receiveLock = Any()
    private var encodeSequenceNumber = 0
    private var decodeSequenceNumber = 0
    private val secureRandom = SecureRandom()

    private val gcmMetadataBytes: ByteArray by lazy {
        GcmMetadata.ADAPTER.encode(
            GcmMetadata(
                type = GcmMetadataType.DEVICE_TO_DEVICE_MESSAGE,
                version = 1,
            )
        )
    }

    fun encodeMessageToPeer(payload: ByteArray): ByteArray = synchronized(sendLock) {
        encodeSequenceNumber += 1
        val d2d = DeviceToDeviceMessage(
            message = payload.toByteString(),
            sequence_number = encodeSequenceNumber,
        )
        val d2dBytes = DeviceToDeviceMessage.ADAPTER.encode(d2d)

        val iv = ByteArray(16).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encodeAesKey, "AES"), IvParameterSpec(iv))
        val ciphertext = cipher.doFinal(d2dBytes)

        val header = Header(
            signature_scheme = SigScheme.HMAC_SHA256,
            encryption_scheme = EncScheme.AES_256_CBC,
            iv = iv.toByteString(),
            public_metadata = gcmMetadataBytes.toByteString(),
            associated_data_length = 0,
        )
        val headerAndBody = HeaderAndBody(
            header_ = header,
            body = ciphertext.toByteString(),
        )
        val headerAndBodyBytes = HeaderAndBody.ADAPTER.encode(headerAndBody)
        val signature = HkdfSha256.hmacSha256(encodeMacKey, headerAndBodyBytes)

        return SecureMessage.ADAPTER.encode(
            SecureMessage(
                header_and_body = headerAndBodyBytes.toByteString(),
                signature = signature.toByteString(),
            )
        )
    }

    fun decodeMessageFromPeer(secureMessageBytes: ByteArray): ByteArray = synchronized(receiveLock) {
        val secureMsg = try {
            SecureMessage.ADAPTER.decode(secureMessageBytes)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Invalid SecureMessage protobuf", e)
        }
        val hbBytes = secureMsg.header_and_body.toByteArray()
        val expectedSig = HkdfSha256.hmacSha256(decodeMacKey, hbBytes)
        if (!MessageDigest.isEqual(expectedSig, secureMsg.signature.toByteArray())) {
            throw Ukey2ProtocolException("SecureMessage HMAC verification failed")
        }

        val hb = try {
            HeaderAndBody.ADAPTER.decode(hbBytes)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Invalid HeaderAndBody protobuf", e)
        }
        val header = hb.header_
        if (header.signature_scheme != SigScheme.HMAC_SHA256 ||
            header.encryption_scheme != EncScheme.AES_256_CBC
        ) {
            throw Ukey2ProtocolException("Unsupported SecureMessage schemes")
        }
        if ((header.associated_data_length ?: 0) != 0) {
            throw Ukey2ProtocolException("Unexpected associated_data_length")
        }
        val metadataBytes = header.public_metadata?.toByteArray()
            ?: throw Ukey2ProtocolException("Missing GcmMetadata in SecureMessage header")
        val metadata = try {
            GcmMetadata.ADAPTER.decode(metadataBytes)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed GcmMetadata", e)
        }
        if (metadata.type != GcmMetadataType.DEVICE_TO_DEVICE_MESSAGE || (metadata.version ?: 0) < 1) {
            throw Ukey2ProtocolException("Invalid GcmMetadata type or version")
        }

        val iv = header.iv?.toByteArray()
        if (iv == null || iv.size != 16) {
            throw Ukey2ProtocolException("Invalid AES-CBC IV")
        }

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(decodeAesKey, "AES"), IvParameterSpec(iv))
        val d2dBytes = try {
            cipher.doFinal(hb.body.toByteArray())
        } catch (e: Exception) {
            throw Ukey2ProtocolException("AES-256-CBC decryption failed", e)
        }

        val d2d = try {
            DeviceToDeviceMessage.ADAPTER.decode(d2dBytes)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed DeviceToDeviceMessage", e)
        }
        decodeSequenceNumber += 1
        if (d2d.sequence_number != decodeSequenceNumber) {
            decodeSequenceNumber -= 1
            throw Ukey2ProtocolException(
                "Out-of-order D2D sequence number: got ${d2d.sequence_number}, expected ${decodeSequenceNumber + 1}"
            )
        }
        return d2d.message?.toByteArray() ?: ByteArray(0)
    }

    companion object {
        fun fromNextSecret(nextSecret: ByteArray, isClient: Boolean): D2DSecureContext {
            val d2dSalt = HkdfSha256.sha256("D2D".toByteArray(Charsets.UTF_8))
            val clientKey = HkdfSha256.derive(
                ikm = nextSecret,
                salt = d2dSalt,
                info = "client".toByteArray(Charsets.UTF_8),
                length = 32
            )
            val serverKey = HkdfSha256.derive(
                ikm = nextSecret,
                salt = d2dSalt,
                info = "server".toByteArray(Charsets.UTF_8),
                length = 32
            )
            return if (isClient) {
                D2DSecureContext(encodeMasterKey = clientKey, decodeMasterKey = serverKey)
            } else {
                D2DSecureContext(encodeMasterKey = serverKey, decodeMasterKey = clientKey)
            }
        }
    }
}

class Ukey2ClientSession {
    private val random = SecureRandom()
    private val keyPair: KeyPair = P256KeyCodec.generateKeyPair()
    private val clientFinishedOuterBytes: ByteArray
    private var rawClientInitOuterBytes: ByteArray? = null

    init {
        val pubKeyBytes = P256KeyCodec.encodeGenericPublicKey(keyPair.public as ECPublicKey)
        val clientFinished = Ukey2ClientFinished(public_key = pubKeyBytes.toByteString())
        val outer = Ukey2Message(
            message_type = Ukey2Message.Type.CLIENT_FINISH,
            message_data = Ukey2ClientFinished.ADAPTER.encode(clientFinished).toByteString(),
        )
        clientFinishedOuterBytes = Ukey2Message.ADAPTER.encode(outer)
    }

    fun createClientInit(): ByteArray {
        val nonce = ByteArray(32).also { random.nextBytes(it) }
        val commitment = HkdfSha256.sha512(clientFinishedOuterBytes)
        val init = Ukey2ClientInit(
            version = 1,
            random = nonce.toByteString(),
            cipher_commitments = listOf(
                Ukey2ClientInit.CipherCommitment(
                    handshake_cipher = Ukey2HandshakeCipher.P256_SHA512,
                    commitment = commitment.toByteString(),
                )
            ),
            next_protocol = QuickShareConstants.UKEY2_NEXT_PROTOCOL,
        )
        val outer = Ukey2Message(
            message_type = Ukey2Message.Type.CLIENT_INIT,
            message_data = Ukey2ClientInit.ADAPTER.encode(init).toByteString(),
        )
        val encoded = Ukey2Message.ADAPTER.encode(outer)
        rawClientInitOuterBytes = encoded
        return encoded
    }

    fun processServerInitAndCreateClientFinish(rawServerInitOuter: ByteArray): Pair<ByteArray, Ukey2HandshakeResult> {
        val clientInitBytes = rawClientInitOuterBytes
            ?: throw Ukey2ProtocolException("createClientInit must be called before processing ServerInit")

        val outer = try {
            Ukey2Message.ADAPTER.decode(rawServerInitOuter)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2Message for ServerInit", e)
        }
        if (outer.message_type != Ukey2Message.Type.SERVER_INIT || outer.message_data == null) {
            throw Ukey2ProtocolException("Expected SERVER_INIT message, got ${outer.message_type}")
        }
        val serverInit = try {
            Ukey2ServerInit.ADAPTER.decode(outer.message_data)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2ServerInit", e)
        }
        if (serverInit.version != 1) {
            throw Ukey2ProtocolException("Unsupported UKEY2 ServerInit version: ${serverInit.version}")
        }
        if ((serverInit.random?.size ?: 0) != 32) {
            throw Ukey2ProtocolException("UKEY2 ServerInit random must be 32 bytes")
        }
        if (serverInit.handshake_cipher != Ukey2HandshakeCipher.P256_SHA512) {
            throw Ukey2ProtocolException("Unsupported UKEY2 cipher: ${serverInit.handshake_cipher}")
        }
        val serverPubBytes = serverInit.public_key?.toByteArray()
            ?: throw Ukey2ProtocolException("Missing server public key")
        val serverPubKey = P256KeyCodec.decodeGenericPublicKey(serverPubBytes)

        val dhs = P256KeyCodec.computeEcdhSha256(keyPair, serverPubKey)
        val result = deriveHandshakeResult(
            dhs = dhs,
            rawClientInitOuter = clientInitBytes,
            rawServerInitOuter = rawServerInitOuter,
            isClient = true,
        )
        return clientFinishedOuterBytes to result
    }
}

class Ukey2ServerSession {
    private val random = SecureRandom()
    private val keyPair: KeyPair = P256KeyCodec.generateKeyPair()
    private var rawClientInitOuterBytes: ByteArray? = null
    private var rawServerInitOuterBytes: ByteArray? = null
    private var expectedCommitment: ByteArray? = null

    fun processClientInitAndCreateServerInit(rawClientInitOuter: ByteArray): ByteArray {
        val outer = try {
            Ukey2Message.ADAPTER.decode(rawClientInitOuter)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2Message for ClientInit", e)
        }
        if (outer.message_type != Ukey2Message.Type.CLIENT_INIT || outer.message_data == null) {
            throw Ukey2ProtocolException("Expected CLIENT_INIT message, got ${outer.message_type}")
        }
        val clientInit = try {
            Ukey2ClientInit.ADAPTER.decode(outer.message_data)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2ClientInit", e)
        }
        if (clientInit.version != 1) {
            throw Ukey2ProtocolException("Unsupported UKEY2 ClientInit version: ${clientInit.version}")
        }
        if ((clientInit.random?.size ?: 0) != 32) {
            throw Ukey2ProtocolException("UKEY2 ClientInit random must be 32 bytes")
        }
        if (!clientInit.next_protocol.isNullOrEmpty() &&
            clientInit.next_protocol != QuickShareConstants.UKEY2_NEXT_PROTOCOL
        ) {
            throw Ukey2ProtocolException("Unsupported next_protocol: ${clientInit.next_protocol}")
        }
        val p256Commitment = clientInit.cipher_commitments.firstOrNull {
            it.handshake_cipher == Ukey2HandshakeCipher.P256_SHA512
        }?.commitment?.toByteArray()
            ?: throw Ukey2ProtocolException("Missing P256_SHA512 commitment")
        if (p256Commitment.size != 64) {
            throw Ukey2ProtocolException("Invalid SHA-512 commitment length")
        }

        val nonce = ByteArray(32).also { random.nextBytes(it) }
        val pubBytes = P256KeyCodec.encodeGenericPublicKey(keyPair.public as ECPublicKey)
        val serverInit = Ukey2ServerInit(
            version = 1,
            random = nonce.toByteString(),
            handshake_cipher = Ukey2HandshakeCipher.P256_SHA512,
            public_key = pubBytes.toByteString(),
        )
        val serverOuter = Ukey2Message.ADAPTER.encode(
            Ukey2Message(
                message_type = Ukey2Message.Type.SERVER_INIT,
                message_data = Ukey2ServerInit.ADAPTER.encode(serverInit).toByteString(),
            )
        )
        rawClientInitOuterBytes = rawClientInitOuter
        rawServerInitOuterBytes = serverOuter
        expectedCommitment = p256Commitment
        return serverOuter
    }

    fun processClientFinish(rawClientFinishedOuter: ByteArray): Ukey2HandshakeResult {
        val clientInitBytes = rawClientInitOuterBytes
            ?: throw Ukey2ProtocolException("ClientInit not processed yet")
        val serverInitBytes = rawServerInitOuterBytes
            ?: throw Ukey2ProtocolException("ServerInit not generated yet")
        val commitment = expectedCommitment
            ?: throw Ukey2ProtocolException("Missing expected ClientFinished commitment")

        val actualHash = HkdfSha256.sha512(rawClientFinishedOuter)
        if (!MessageDigest.isEqual(commitment, actualHash)) {
            throw Ukey2ProtocolException("UKEY2 ClientFinished SHA-512 commitment mismatch")
        }

        val outer = try {
            Ukey2Message.ADAPTER.decode(rawClientFinishedOuter)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2Message for ClientFinished", e)
        }
        if (outer.message_type != Ukey2Message.Type.CLIENT_FINISH || outer.message_data == null) {
            throw Ukey2ProtocolException("Expected CLIENT_FINISH message, got ${outer.message_type}")
        }
        val finished = try {
            Ukey2ClientFinished.ADAPTER.decode(outer.message_data)
        } catch (e: Exception) {
            throw Ukey2ProtocolException("Malformed Ukey2ClientFinished", e)
        }
        val clientPubBytes = finished.public_key?.toByteArray()
            ?: throw Ukey2ProtocolException("Missing client public key in ClientFinished")
        val clientPubKey = P256KeyCodec.decodeGenericPublicKey(clientPubBytes)

        val dhs = P256KeyCodec.computeEcdhSha256(keyPair, clientPubKey)
        return deriveHandshakeResult(
            dhs = dhs,
            rawClientInitOuter = clientInitBytes,
            rawServerInitOuter = serverInitBytes,
            isClient = false,
        )
    }
}

private fun deriveHandshakeResult(
    dhs: ByteArray,
    rawClientInitOuter: ByteArray,
    rawServerInitOuter: ByteArray,
    isClient: Boolean,
): Ukey2HandshakeResult {
    val transcript = ByteArrayOutputStream(rawClientInitOuter.size + rawServerInitOuter.size).apply {
        write(rawClientInitOuter)
        write(rawServerInitOuter)
    }.toByteArray()

    val authString = HkdfSha256.derive(
        ikm = dhs,
        salt = "UKEY2 v1 auth".toByteArray(Charsets.UTF_8),
        info = transcript,
        length = 32,
    )
    val nextSecret = HkdfSha256.derive(
        ikm = dhs,
        salt = "UKEY2 v1 next".toByteArray(Charsets.UTF_8),
        info = transcript,
        length = 32,
    )
    return Ukey2HandshakeResult(
        authString = authString,
        pinCode = QuickSharePinDeriver.fromAuthToken(authString),
        secureContext = D2DSecureContext.fromNextSecret(nextSecret, isClient = isClient),
    )
}
