/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.microg.gms.nearby.proto.securemessage.EcP256PublicKey
import org.microg.gms.nearby.proto.securemessage.EncScheme
import org.microg.gms.nearby.proto.securemessage.GenericPublicKey
import org.microg.gms.nearby.proto.securemessage.Header
import org.microg.gms.nearby.proto.securemessage.HeaderAndBody
import org.microg.gms.nearby.proto.securemessage.PublicKeyType
import org.microg.gms.nearby.proto.securemessage.SecureMessage
import org.microg.gms.nearby.proto.securemessage.SigScheme
import org.microg.gms.nearby.proto.ukey2.DeviceToDeviceMessage
import org.microg.gms.nearby.proto.ukey2.GcmMetadata
import org.microg.gms.nearby.proto.ukey2.Type
import org.microg.gms.nearby.proto.ukey2.Ukey2Alert
import org.microg.gms.nearby.proto.ukey2.Ukey2ClientFinished
import org.microg.gms.nearby.proto.ukey2.Ukey2ClientInit
import org.microg.gms.nearby.proto.ukey2.Ukey2HandshakeCipher
import org.microg.gms.nearby.proto.ukey2.Ukey2Message
import org.microg.gms.nearby.proto.ukey2.Ukey2ServerInit
import java.io.IOException
import java.math.BigInteger
import java.security.AlgorithmParameters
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
import java.security.spec.InvalidKeySpecException
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Clean-room UKEY2 (P256_SHA512) handshake state machine and D2D / SecureMessage session cipher.
 * Matches Google's google/ukey2 and google/nearby cryptographic specifications.
 */
object Ukey2Crypto {
    private const val PROTOCOL_VERSION = 1
    private const val NONCE_BYTES = 32
    private const val NEXT_PROTOCOL = "AES_256_CBC-HMAC_SHA256"
    private const val MAX_P256_TWO_COMPLEMENT_BYTES = 33
    private const val PIN_MODULO = 9973
    private const val PIN_MULTIPLIER = 31

    internal val ecP256Spec: ECParameterSpec by lazy {
        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec("secp256r1"))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    internal val ecP256Prime: BigInteger by lazy {
        (ecP256Spec.curve.field as ECFieldFp).p
    }

    fun generateP256KeyPair(random: SecureRandom = SecureRandom()): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        try {
            kpg.initialize(ECGenParameterSpec("prime256v1"), random)
        } catch (_: GeneralSecurityException) {
            kpg.initialize(ECGenParameterSpec("secp256r1"), random)
        }
        return kpg.generateKeyPair()
    }

    /**
     * Encodes an ECPublicKey using signed two's-complement coordinates (matching Java
     * PublicKeyProtoUtil.parseEcPublicKey, which calls new BigInteger(bytes)).
     */
    fun encodeGenericPublicKey(publicKey: ECPublicKey): GenericPublicKey {
        val xBytes = encodeSignedCoordinate(publicKey.w.affineX)
        val yBytes = encodeSignedCoordinate(publicKey.w.affineY)
        return GenericPublicKey(
            type = PublicKeyType.EC_P256,
            ec_p256_public_key = EcP256PublicKey(
                x = xBytes.toByteString(),
                y = yBytes.toByteString()
            )
        )
    }

    internal fun encodeSignedCoordinate(value: BigInteger): ByteArray {
        require(value.signum() >= 0) { "Negative elliptic curve coordinate" }
        val encoded = value.toByteArray()
        require(encoded.size <= MAX_P256_TWO_COMPLEMENT_BYTES) {
            "Coordinate exceeds P-256 size: ${encoded.size}"
        }
        return encoded
    }

    /**
     * Parses a GenericPublicKey and enforces NIST P-256 coordinate encoding, field bounds,
     * and curve equation membership (y^2 == x^3 + ax + b mod p) to guard against invalid-curve attacks.
     */
    fun parseAndValidateGenericPublicKey(genericKey: GenericPublicKey): ECPublicKey {
        if (genericKey.type != PublicKeyType.EC_P256) {
            throw InvalidKeySpecException("Unsupported key type: ${genericKey.type}")
        }
        val ecKey = genericKey.ec_p256_public_key
            ?: throw InvalidKeySpecException("Missing ec_p256_public_key")
        val xBytes = ecKey.x.toByteArray()
        val yBytes = ecKey.y.toByteArray()
        validateCoordinateBytes(xBytes)
        validateCoordinateBytes(yBytes)

        val x = BigInteger(xBytes)
        val y = BigInteger(yBytes)
        validateEcP256Point(x, y)

        return KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), ecP256Spec)) as ECPublicKey
    }

    private fun validateCoordinateBytes(bytes: ByteArray) {
        if (bytes.isEmpty() ||
            bytes.size > MAX_P256_TWO_COMPLEMENT_BYTES ||
            (bytes.size == MAX_P256_TWO_COMPLEMENT_BYTES && bytes[0] != 0.toByte())
        ) {
            throw InvalidKeySpecException("Invalid EC P-256 coordinate length: ${bytes.size}")
        }
    }

    internal fun validateEcP256Point(x: BigInteger, y: BigInteger) {
        if (x.signum() < 0 || y.signum() < 0) {
            throw InvalidKeySpecException("Point coordinates must be non-negative")
        }
        val p = ecP256Prime
        if (x >= p || y >= p) {
            throw InvalidKeySpecException("Point lies outside P-256 prime field")
        }
        val curve = ecP256Spec.curve
        val lhs = y.multiply(y).mod(p)
        val rhs = x.multiply(x).mod(p).add(curve.a).multiply(x).mod(p).add(curve.b).mod(p)
        if (lhs != rhs) {
            throw InvalidKeySpecException("Point does not lie on NIST P-256 curve")
        }
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }
        val extractKey = if (salt.isEmpty()) ByteArray(32) else salt
        val extractMac = Mac.getInstance("HmacSHA256")
        extractMac.init(SecretKeySpec(extractKey, "HmacSHA256"))
        val prk = extractMac.doFinal(ikm)

        val expandMac = Mac.getInstance("HmacSHA256")
        expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            expandMac.reset()
            if (t.isNotEmpty()) expandMac.update(t)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            t = expandMac.doFinal()
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, copyLen)
            offset += copyLen
            counter++
        }
        return okm
    }

    /**
     * Exact Nearby Share 4-digit PIN derivation (google/nearby sharing/share_session.cc).
     * Processes the 32-byte UKEY2 auth string with signed Java bytes modulo 9973.
     */
    fun authStringToPinCode(authString: ByteArray): String {
        var hash = 0
        var multiplier = 1
        for (b in authString) {
            hash = (hash + b.toInt() * multiplier) % PIN_MODULO
            multiplier = (multiplier * PIN_MULTIPLIER) % PIN_MODULO
        }
        return String.format(Locale.US, "%04d", abs(hash))
    }

    internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    internal fun sha512(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(bytes)

    class Ukey2AlertException(
        message: String,
        val alertBytes: ByteArray
    ) : SecurityException(message)

    class HandshakeSession private constructor(
        private val isServer: Boolean,
        private val random: SecureRandom = SecureRandom()
    ) {
        private val keyPair: KeyPair = generateP256KeyPair(random)
        private var rawClientInit: ByteArray? = null
        private var rawServerInit: ByteArray? = null
        private var rawClientFinish: ByteArray? = null
        private var clientCommitment: ByteArray? = null
        private var peerPublicKey: ECPublicKey? = null
        private var completed = false

        fun createClientInit(): ByteArray {
            check(!isServer && rawClientInit == null) { "Invalid state for createClientInit" }
            val finishedPayload = Ukey2ClientFinished(
                public_key = encodeGenericPublicKey(keyPair.public as ECPublicKey).encodeByteString()
            )
            val finishMsg = Ukey2Message(
                message_type = Ukey2Message.Type.CLIENT_FINISH,
                message_data = finishedPayload.encodeByteString()
            ).encode()
            rawClientFinish = finishMsg

            val nonce = ByteArray(NONCE_BYTES).apply { random.nextBytes(this) }
            val clientInit = Ukey2ClientInit(
                version = PROTOCOL_VERSION,
                random = nonce.toByteString(),
                cipher_commitments = listOf(
                    Ukey2ClientInit.CipherCommitment(
                        handshake_cipher = Ukey2HandshakeCipher.P256_SHA512,
                        commitment = sha512(finishMsg).toByteString()
                    )
                ),
                next_protocol = NEXT_PROTOCOL
            )
            return Ukey2Message(
                message_type = Ukey2Message.Type.CLIENT_INIT,
                message_data = clientInit.encodeByteString()
            ).encode().also { rawClientInit = it }
        }

        fun processClientInit(messageBytes: ByteArray) {
            check(isServer && rawClientInit == null) { "Invalid state for processClientInit" }
            val msg = parseUkey2Message(messageBytes, Ukey2Message.Type.CLIENT_INIT)
            val data = msg.message_data?.toByteArray()
                ?: throw alert(Ukey2Alert.AlertType.BAD_MESSAGE_DATA, "ClientInit missing data")
            val init = try {
                Ukey2ClientInit.ADAPTER.decode(data)
            } catch (e: IOException) {
                throw alert(Ukey2Alert.AlertType.BAD_MESSAGE_DATA, "Malformed ClientInit: ${e.message}")
            }
            if (init.version != PROTOCOL_VERSION) {
                throw alert(Ukey2Alert.AlertType.BAD_VERSION, "Unsupported UKEY2 version: ${init.version}")
            }
            val nonce = init.random?.toByteArray()
            if (nonce == null || nonce.size != NONCE_BYTES) {
                throw alert(Ukey2Alert.AlertType.BAD_RANDOM, "Invalid ClientInit nonce length")
            }
            if (init.next_protocol != NEXT_PROTOCOL) {
                throw alert(Ukey2Alert.AlertType.BAD_NEXT_PROTOCOL, "Unsupported next_protocol: ${init.next_protocol}")
            }
            val matching = init.cipher_commitments.firstOrNull {
                it.handshake_cipher == Ukey2HandshakeCipher.P256_SHA512 && it.commitment != null
            } ?: throw alert(Ukey2Alert.AlertType.BAD_HANDSHAKE_CIPHER, "No P256_SHA512 commitment")

            clientCommitment = matching.commitment!!.toByteArray()
            rawClientInit = messageBytes
        }

        fun createServerInit(): ByteArray {
            check(isServer && rawClientInit != null && rawServerInit == null) {
                "Invalid state for createServerInit"
            }
            val nonce = ByteArray(NONCE_BYTES).apply { random.nextBytes(this) }
            val serverInit = Ukey2ServerInit(
                version = PROTOCOL_VERSION,
                random = nonce.toByteString(),
                handshake_cipher = Ukey2HandshakeCipher.P256_SHA512,
                public_key = encodeGenericPublicKey(keyPair.public as ECPublicKey).encodeByteString()
            )
            return Ukey2Message(
                message_type = Ukey2Message.Type.SERVER_INIT,
                message_data = serverInit.encodeByteString()
            ).encode().also { rawServerInit = it }
        }

        fun processServerInit(messageBytes: ByteArray) {
            check(!isServer && rawClientInit != null && rawServerInit == null) {
                "Invalid state for processServerInit"
            }
            val msg = parseUkey2Message(messageBytes, Ukey2Message.Type.SERVER_INIT)
            val data = msg.message_data?.toByteArray()
                ?: throw alert(Ukey2Alert.AlertType.BAD_MESSAGE_DATA, "ServerInit missing data")
            val serverInit = try {
                Ukey2ServerInit.ADAPTER.decode(data)
            } catch (e: IOException) {
                throw alert(Ukey2Alert.AlertType.BAD_MESSAGE_DATA, "Malformed ServerInit: ${e.message}")
            }
            if (serverInit.version != PROTOCOL_VERSION) {
                throw alert(Ukey2Alert.AlertType.BAD_VERSION, "Unsupported ServerInit version: ${serverInit.version}")
            }
            val nonce = serverInit.random?.toByteArray()
            if (nonce == null || nonce.size != NONCE_BYTES) {
                throw alert(Ukey2Alert.AlertType.BAD_RANDOM, "Invalid ServerInit nonce")
            }
            if (serverInit.handshake_cipher != Ukey2HandshakeCipher.P256_SHA512) {
                throw alert(Ukey2Alert.AlertType.BAD_HANDSHAKE_CIPHER, "Unexpected cipher: ${serverInit.handshake_cipher}")
            }
            val pubBytes = serverInit.public_key?.toByteArray()
                ?: throw alert(Ukey2Alert.AlertType.BAD_PUBLIC_KEY, "Missing ServerInit public key")
            peerPublicKey = try {
                parseAndValidateGenericPublicKey(GenericPublicKey.ADAPTER.decode(pubBytes))
            } catch (e: Exception) {
                throw alert(Ukey2Alert.AlertType.BAD_PUBLIC_KEY, "Invalid ServerInit public key: ${e.message}")
            }
            rawServerInit = messageBytes
        }

        fun createClientFinished(): ByteArray {
            check(!isServer && rawServerInit != null) { "Invalid state for createClientFinished" }
            return rawClientFinish ?: error("ClientFinish not initialized")
        }

        fun processClientFinished(messageBytes: ByteArray) {
            check(isServer && rawServerInit != null && peerPublicKey == null) {
                "Invalid state for processClientFinished"
            }
            val expectedCommitment = clientCommitment ?: error("Missing commitment")
            val msg = try {
                Ukey2Message.ADAPTER.decode(messageBytes)
            } catch (e: IOException) {
                throw SecurityException("Malformed ClientFinished message", e)
            }
            if (msg.message_type == Ukey2Message.Type.ALERT) {
                throw SecurityException("Peer aborted handshake with UKEY2 alert")
            }
            if (msg.message_type != Ukey2Message.Type.CLIENT_FINISH) {
                throw SecurityException("Expected CLIENT_FINISH, got ${msg.message_type}")
            }
            val actualCommitment = sha512(messageBytes)
            if (!MessageDigest.isEqual(expectedCommitment, actualCommitment)) {
                throw SecurityException("UKEY2 ClientFinished commitment verification failed")
            }
            val data = msg.message_data?.toByteArray()
                ?: throw SecurityException("ClientFinished missing message_data")
            val finished = try {
                Ukey2ClientFinished.ADAPTER.decode(data)
            } catch (e: IOException) {
                throw SecurityException("Malformed ClientFinished payload", e)
            }
            val pubBytes = finished.public_key?.toByteArray()
                ?: throw SecurityException("ClientFinished missing public_key")
            peerPublicKey = try {
                parseAndValidateGenericPublicKey(GenericPublicKey.ADAPTER.decode(pubBytes))
            } catch (e: Exception) {
                throw SecurityException("Invalid ClientFinished public key", e)
            }
        }

        fun finishToSecureChannel(): D2DSecureChannel {
            check(!completed) { "UKEY2 handshake already finalized" }
            val peerPub = peerPublicKey ?: error("Peer public key not yet received")
            val cInit = rawClientInit ?: error("Missing ClientInit")
            val sInit = rawServerInit ?: error("Missing ServerInit")

            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(keyPair.private)
            ka.doPhase(peerPub, true)
            val derivedSecret = sha256(ka.generateSecret())

            val transcript = ByteArray(cInit.size + sInit.size)
            System.arraycopy(cInit, 0, transcript, 0, cInit.size)
            System.arraycopy(sInit, 0, transcript, cInit.size, sInit.size)

            val authString = hkdfSha256(
                ikm = derivedSecret,
                salt = "UKEY2 v1 auth".toByteArray(Charsets.UTF_8),
                info = transcript,
                length = 32
            )
            val nextSecret = hkdfSha256(
                ikm = derivedSecret,
                salt = "UKEY2 v1 next".toByteArray(Charsets.UTF_8),
                info = transcript,
                length = 32
            )

            val d2dClientKey = hkdfSha256(
                ikm = nextSecret,
                salt = QuickShareConstants.D2D_SALT,
                info = "client".toByteArray(Charsets.UTF_8),
                length = 32
            )
            val d2dServerKey = hkdfSha256(
                ikm = nextSecret,
                salt = QuickShareConstants.D2D_SALT,
                info = "server".toByteArray(Charsets.UTF_8),
                length = 32
            )

            val smSalt = QuickShareConstants.SECURE_MESSAGE_SALT
            val clientEnc = hkdfSha256(d2dClientKey, smSalt, "ENC:2".toByteArray(Charsets.UTF_8), 32)
            val clientSig = hkdfSha256(d2dClientKey, smSalt, "SIG:1".toByteArray(Charsets.UTF_8), 32)
            val serverEnc = hkdfSha256(d2dServerKey, smSalt, "ENC:2".toByteArray(Charsets.UTF_8), 32)
            val serverSig = hkdfSha256(d2dServerKey, smSalt, "SIG:1".toByteArray(Charsets.UTF_8), 32)

            completed = true
            return if (isServer) {
                D2DSecureChannel(
                    encryptKey = serverEnc,
                    sendHmacKey = serverSig,
                    decryptKey = clientEnc,
                    recvHmacKey = clientSig,
                    authString = authString,
                    pinCode = authStringToPinCode(authString),
                    random = random
                )
            } else {
                D2DSecureChannel(
                    encryptKey = clientEnc,
                    sendHmacKey = clientSig,
                    decryptKey = serverEnc,
                    recvHmacKey = serverSig,
                    authString = authString,
                    pinCode = authStringToPinCode(authString),
                    random = random
                )
            }
        }

        private fun parseUkey2Message(bytes: ByteArray, expectedType: Ukey2Message.Type): Ukey2Message {
            val msg = try {
                Ukey2Message.ADAPTER.decode(bytes)
            } catch (e: IOException) {
                throw alert(Ukey2Alert.AlertType.BAD_MESSAGE, "Cannot parse Ukey2Message: ${e.message}")
            }
            if (msg.message_type == Ukey2Message.Type.ALERT) {
                val alert = msg.message_data?.let {
                    runCatching { Ukey2Alert.ADAPTER.decode(it.toByteArray()) }.getOrNull()
                }
                throw SecurityException("Received UKEY2 alert ${alert?.type}: ${alert?.error_message}")
            }
            if (msg.message_type != expectedType) {
                throw alert(
                    Ukey2Alert.AlertType.BAD_MESSAGE_TYPE,
                    "Expected $expectedType but got ${msg.message_type}"
                )
            }
            return msg
        }

        private fun alert(type: Ukey2Alert.AlertType, logMessage: String): Ukey2AlertException {
            val alert = Ukey2Alert(type = type, error_message = logMessage)
            val msg = Ukey2Message(
                message_type = Ukey2Message.Type.ALERT,
                message_data = alert.encodeByteString()
            ).encode()
            return Ukey2AlertException(logMessage, msg)
        }

        companion object {
            fun forInitiator(random: SecureRandom = SecureRandom()): HandshakeSession =
                HandshakeSession(isServer = false, random = random)

            fun forResponder(random: SecureRandom = SecureRandom()): HandshakeSession =
                HandshakeSession(isServer = true, random = random)
        }
    }

    /**
     * Full-duplex AES-256-CBC + HMAC-SHA256 SecureMessage channel with strict monotonic sequence checks.
     */
    class D2DSecureChannel(
        private val encryptKey: ByteArray,
        private val sendHmacKey: ByteArray,
        private val decryptKey: ByteArray,
        private val recvHmacKey: ByteArray,
        val authString: ByteArray,
        val pinCode: String,
        private val random: SecureRandom = SecureRandom()
    ) {
        private var sendSeq: Int = 0
        private var recvSeq: Int = 0

        @Synchronized
        fun encryptFrame(payload: ByteArray): ByteArray {
            sendSeq++
            val d2d = DeviceToDeviceMessage(
                message = payload.toByteString(),
                sequence_number = sendSeq
            )
            val iv = ByteArray(16).apply { random.nextBytes(this) }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encryptKey, "AES"), IvParameterSpec(iv))
            val encrypted = cipher.doFinal(d2d.encode())

            val metadata = GcmMetadata(type = Type.DEVICE_TO_DEVICE_MESSAGE, version = 1)
            val header = Header(
                signature_scheme = SigScheme.HMAC_SHA256,
                encryption_scheme = EncScheme.AES_256_CBC,
                iv = iv.toByteString(),
                public_metadata = metadata.encodeByteString()
            )
            val headerAndBody = HeaderAndBody(
                header_ = header,
                body = encrypted.toByteString()
            ).encode()

            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(sendHmacKey, "HmacSHA256"))
            val signature = mac.doFinal(headerAndBody)

            return SecureMessage(
                header_and_body = headerAndBody.toByteString(),
                signature = signature.toByteString()
            ).encode()
        }

        @Synchronized
        fun decryptFrame(secureMessageBytes: ByteArray): ByteArray {
            val smsg = SecureMessage.ADAPTER.decode(secureMessageBytes)
            val hbBytes = smsg.header_and_body.toByteArray()
            val sigBytes = smsg.signature.toByteArray()

            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(recvHmacKey, "HmacSHA256"))
            val expectedSig = mac.doFinal(hbBytes)
            if (!MessageDigest.isEqual(expectedSig, sigBytes)) {
                throw SecurityException("SecureMessage HMAC verification failed")
            }

            val hb = HeaderAndBody.ADAPTER.decode(hbBytes)
            val header = hb.header_
            if (header.encryption_scheme != EncScheme.AES_256_CBC ||
                header.signature_scheme != SigScheme.HMAC_SHA256
            ) {
                throw SecurityException("Unsupported SecureMessage schemes")
            }
            val metaBytes = header.public_metadata?.toByteArray()
                ?: throw SecurityException("Missing SecureMessage public_metadata")
            val metadata = GcmMetadata.ADAPTER.decode(metaBytes)
            if (metadata.type != Type.DEVICE_TO_DEVICE_MESSAGE) {
                throw SecurityException("Unexpected GcmMetadata type: ${metadata.type}")
            }

            val iv = header.iv?.toByteArray()
                ?: throw SecurityException("Missing SecureMessage IV")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(decryptKey, "AES"), IvParameterSpec(iv))
            val plainD2d = cipher.doFinal(hb.body.toByteArray())

            val d2d = DeviceToDeviceMessage.ADAPTER.decode(plainD2d)
            recvSeq++
            if (d2d.sequence_number != recvSeq) {
                throw SecurityException(
                    "Replay/out-of-order D2D sequence: expected $recvSeq, got ${d2d.sequence_number}"
                )
            }
            return d2d.message?.toByteArray() ?: ByteArray(0)
        }
    }
}
