/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import org.microg.gms.nearby.proto.sharing.ConnectionResponseFrame
import org.microg.gms.nearby.proto.sharing.FileMetadata
import org.microg.gms.nearby.proto.sharing.TextMetadata
import org.microg.gms.nearby.proto.sharing.WifiCredentialsMetadata
import org.microg.gms.nearby.proto.securemessage.EcP256PublicKey
import org.microg.gms.nearby.proto.securemessage.GenericPublicKey
import org.microg.gms.nearby.proto.securemessage.PublicKeyType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.InvalidKeySpecException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class QuickShareProtocolTest {

    @Test
    fun ukey2HandshakeMatchesPinAndSurvivesSignedCoordinateEdgeCases() {
        val random = SecureRandom()
        repeat(40) {
            val client = Ukey2Crypto.HandshakeSession.forInitiator(random)
            val server = Ukey2Crypto.HandshakeSession.forResponder(random)

            val cInit = client.createClientInit()
            server.processClientInit(cInit)
            val sInit = server.createServerInit()
            client.processServerInit(sInit)
            val cFinish = client.createClientFinished()
            server.processClientFinished(cFinish)

            val cChan = client.finishToSecureChannel()
            val sChan = server.finishToSecureChannel()

            assertArrayEquals(cChan.authString, sChan.authString)
            assertEquals(cChan.pinCode, sChan.pinCode)
            assertEquals(4, cChan.pinCode.length)
            assertTrue(cChan.pinCode.all { it.isDigit() })

            val msgFromClient = "hello-responder-$it".toByteArray()
            val enc1 = cChan.encryptFrame(msgFromClient)
            assertArrayEquals(msgFromClient, sChan.decryptFrame(enc1))

            val msgFromServer = "hello-initiator-$it".toByteArray()
            val enc2 = sChan.encryptFrame(msgFromServer)
            assertArrayEquals(msgFromServer, cChan.decryptFrame(enc2))
        }
    }

    @Test
    fun ukey2RejectsTamperedCommitmentAndInvalidCurvePoints() {
        val client = Ukey2Crypto.HandshakeSession.forInitiator()
        val server = Ukey2Crypto.HandshakeSession.forResponder()

        server.processClientInit(client.createClientInit())
        client.processServerInit(server.createServerInit())
        val validFinish = client.createClientFinished().clone()

        val tampered = validFinish.clone()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertThrows(SecurityException::class.java) {
            server.processClientFinished(tampered)
        }

        val invalidKey = GenericPublicKey(
            type = PublicKeyType.EC_P256,
            ec_p256_public_key = EcP256PublicKey(
                x = ByteArray(32).toByteString(),
                y = ByteArray(32).toByteString()
            )
        )
        assertThrows(InvalidKeySpecException::class.java) {
            Ukey2Crypto.parseAndValidateGenericPublicKey(invalidKey)
        }

        val one = ByteArray(32).apply { this[31] = 1 }.toByteString()
        val offCurve = GenericPublicKey(
            type = PublicKeyType.EC_P256,
            ec_p256_public_key = EcP256PublicKey(x = one, y = one)
        )
        assertThrows(InvalidKeySpecException::class.java) {
            Ukey2Crypto.parseAndValidateGenericPublicKey(offCurve)
        }
    }

    @Test
    fun qrMatrixEncoderPlacesFinderAndDarkModule() {
        val kp = QuickShareQrCodec.generateQrKeyPair()
        val url = QuickShareQrCodec.encodeQrUrl(kp.public as ECPublicKey)
        val matrix = QrMatrixEncoder.encodeUtf8(url)
        assertTrue(matrix.size >= 29)
        // Top-left finder corners and center must be dark
        assertTrue(matrix[0, 0])
        assertTrue(matrix[6, 6])
        assertTrue(matrix[3, 3])
        assertFalse(matrix[1, 1])
        // Always-dark module at (8, 4 * version + 9)
        val version = (matrix.size - 17) / 4
        assertTrue(matrix[8, 4 * version + 9])
    }

    @Test
    fun d2dChannelRejectsTamperingReplayAndOutOfOrder() {
        val client = Ukey2Crypto.HandshakeSession.forInitiator()
        val server = Ukey2Crypto.HandshakeSession.forResponder()
        server.processClientInit(client.createClientInit())
        client.processServerInit(server.createServerInit())
        server.processClientFinished(client.createClientFinished())

        val cChan = client.finishToSecureChannel()
        val sChan = server.finishToSecureChannel()

        val f1 = cChan.encryptFrame(byteArrayOf(1, 2, 3))
        val f2 = cChan.encryptFrame(byteArrayOf(4, 5, 6))

        val badMac = f1.clone()
        badMac[badMac.lastIndex] = (badMac[badMac.lastIndex].toInt() xor 0x5A).toByte()
        assertThrows(SecurityException::class.java) { sChan.decryptFrame(badMac) }

        assertThrows(SecurityException::class.java) { sChan.decryptFrame(f2) }

        val server2 = Ukey2Crypto.HandshakeSession.forResponder()
        val client2 = Ukey2Crypto.HandshakeSession.forInitiator()
        server2.processClientInit(client2.createClientInit())
        client2.processServerInit(server2.createServerInit())
        server2.processClientFinished(client2.createClientFinished())
        val c2 = client2.finishToSecureChannel()
        val s2 = server2.finishToSecureChannel()
        val msg1 = c2.encryptFrame(byteArrayOf(9, 8, 7))
        assertArrayEquals(byteArrayOf(9, 8, 7), s2.decryptFrame(msg1))
        assertThrows(SecurityException::class.java) { s2.decryptFrame(msg1) }
    }

    @Test
    fun pinCodeMatchesChromiumAlgorithmVector() {
        val vector = byteArrayOf(0x01, 0x7F, -128, -1, 0x42, 0x00, -55, 19)
        var hash = 0
        var mult = 1
        for (b in vector) {
            hash = (hash + b.toInt() * mult) % 9973
            mult = (mult * 31) % 9973
        }
        val expected = String.format("%04d", kotlin.math.abs(hash))
        assertEquals(expected, Ukey2Crypto.authStringToPinCode(vector))
    }

    @Test
    fun endpointInfoMdnsFastInitAndQrPairingRoundTrip() {
        val visible = QuickShareEndpointInfo(
            version = 0,
            isVisible = true,
            deviceType = PeerDeviceType.LAPTOP,
            saltAndKey = ByteArray(16) { (it + 3).toByte() },
            deviceName = "Alice's Pixel (Test)",
            vendorId = 0
        )
        val encodedB64 = visible.toBase64Url()
        val decoded = QuickShareEndpointInfo.decodeBase64Url(encodedB64)
        assertNotNull(decoded)
        assertEquals(true, decoded!!.isVisible)
        assertEquals(PeerDeviceType.LAPTOP, decoded.deviceType)
        assertEquals("Alice's Pixel (Test)", decoded.deviceName)

        // mDNS service name round-trip
        val epId = QuickShareServiceName.generateEndpointId()
        assertEquals(4, epId.length)
        val serviceName = QuickShareServiceName.encode(epId)
        assertEquals(epId, QuickShareServiceName.decodeEndpointId(serviceName))

        // BLE 0xFE2C FastInit beacon
        val beacon = FastInitBeacon.buildServiceData(FastInitBeacon.Type.NOTIFY, adjustedTxPower = -10)
        assertTrue(FastInitBeacon.isFastInitServiceData(beacon))
        assertEquals(FastInitBeacon.Type.NOTIFY, FastInitBeacon.parseType(beacon))
        val silentBeacon = FastInitBeacon.buildServiceData(FastInitBeacon.Type.SILENT)
        assertEquals(FastInitBeacon.Type.SILENT, FastInitBeacon.parseType(silentBeacon))

        // QR Code pairing + hidden advertisement match + ECDSA auth signature
        val kp = QuickShareQrCodec.generateQrKeyPair()
        val qrUrl = QuickShareQrCodec.encodeQrUrl(kp.public as ECPublicKey)
        val extractedPub = QuickShareQrCodec.parseQrUrlKeyBytes(qrUrl)!!
        assertEquals(35, extractedPub.size)

        val hiddenName = "Bob Secret Phone"
        val encryptedNameTlv = QuickShareQrCodec.encryptHiddenDeviceName(hiddenName, extractedPub)
        val hiddenInfo = QuickShareEndpointInfo(
            isVisible = false,
            deviceType = PeerDeviceType.PHONE,
            saltAndKey = QuickShareQrCodec.deriveAdvertisingToken(extractedPub),
            qrCodeData = encryptedNameTlv
        )
        val decodedHidden = QuickShareEndpointInfo.decode(hiddenInfo.encode())!!
        assertFalse(decodedHidden.isVisible)
        assertNull(decodedHidden.deviceName)
        assertEquals(hiddenName, QuickShareQrCodec.matchQrAdvertisement(decodedHidden, extractedPub))

        val authString = ByteArray(32) { 0x33 }
        val sig = QuickShareQrCodec.signAuthTokenP1363(authString, kp.private)
        assertEquals(64, sig.size)
        assertTrue(QuickShareQrCodec.verifyAuthTokenP1363(authString, extractedPub, sig))
        assertFalse(QuickShareQrCodec.verifyAuthTokenP1363(ByteArray(32), extractedPub, sig))
    }

    @Test
    fun safeFileNamingSanitizesTraversalAndResolvesCollisions() {
        assertEquals("passwd", SafeFileNaming.sanitizeLeafName("../../../etc/passwd"))
        assertEquals("secret.txt", SafeFileNaming.sanitizeLeafName("C:\\Users\\evil\\..\\secret.txt"))
        assertEquals("_nul.txt", SafeFileNaming.sanitizeLeafName("nul.txt"))
        assertEquals("file", SafeFileNaming.sanitizeLeafName("...", fallbackBase = "file"))

        val tempDir = Files.createTempDirectory("qs_naming_test").toFile()
        try {
            java.io.File(tempDir, "photo.jpg").writeText("1")
            java.io.File(tempDir, "photo (1).jpg").writeText("2")
            val unique = SafeFileNaming.resolveUniqueFile(tempDir, "photo.jpg")
            assertEquals("photo (2).jpg", unique.name)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fullLoopbackMultiAttachmentTransferSucceeds() {
        val file1Bytes = ByteArray(150_000) { ((it * 7) % 251).toByte() }
        val file2Bytes = "Small text file payload".toByteArray(Charsets.UTF_8)
        val sharedText = "https://microg.org/"
        val wifiPassword = "CorrectHorseBatteryStaple"

        val qrPair = QuickShareQrCodec.generateQrKeyPair()
        val qrPubBytes = QuickShareQrCodec.encodePublicKeyBytes(qrPair.public as ECPublicKey)

        val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverDone = CountDownLatch(1)
        val receiverError = AtomicReference<Throwable?>(null)
        val receivedPin = AtomicReference<String?>(null)
        val receivedQrVerified = AtomicBoolean(false)
        val receivedFiles = LinkedHashMap<String, ByteArray>()
        val receivedTexts = ArrayList<ReceivedTextContent>()
        val receivedWifis = ArrayList<ReceivedWifiContent>()

        val receiverThread = Thread {
            try {
                serverSocket.accept().use { sock ->
                    QuickShareProtocolSession.receive(
                        input = sock.getInputStream(),
                        output = sock.getOutputStream(),
                        qrPublicKeyBytes = qrPubBytes,
                        callbacks = object : QuickShareProtocolSession.ReceiverCallbacks<ByteArrayOutputStream> {
                            override fun onIntroduction(introduction: IncomingIntroduction): ConnectionResponseFrame.Status {
                                receivedPin.set(introduction.pinCode)
                                receivedQrVerified.set(introduction.qrVerified)
                                return ConnectionResponseFrame.Status.ACCEPT
                            }

                            override fun openFileSink(fileMeta: IncomingFileMeta): Pair<ByteArrayOutputStream, java.io.OutputStream> {
                                val out = ByteArrayOutputStream()
                                return out to out
                            }

                            override fun onFileCompleted(
                                handle: ByteArrayOutputStream,
                                fileMeta: IncomingFileMeta
                            ) {
                                receivedFiles[fileMeta.fileName] = handle.toByteArray()
                            }

                            override fun onFileAborted(handle: ByteArrayOutputStream) {}
                            override fun onTextReceived(text: ReceivedTextContent) {
                                receivedTexts += text
                            }

                            override fun onWifiReceived(wifi: ReceivedWifiContent) {
                                receivedWifis += wifi
                            }

                            override fun onProgress(bytesReceived: Long, totalBytes: Long) {}
                        }
                    )
                }
            } catch (t: Throwable) {
                receiverError.set(t)
            } finally {
                receiverDone.countDown()
            }
        }
        receiverThread.start()

        val senderPin = AtomicReference<String?>(null)
        Socket("127.0.0.1", serverSocket.localPort).use { sock ->
            QuickShareProtocolSession.send(
                input = sock.getInputStream(),
                output = sock.getOutputStream(),
                localEndpointId = "AB12",
                localEndpointInfo = QuickShareEndpointInfo(
                    isVisible = true,
                    deviceType = PeerDeviceType.LAPTOP,
                    saltAndKey = ByteArray(16) { 1 },
                    deviceName = "Sender Laptop"
                ),
                attachments = listOf(
                    OutgoingAttachment.FileAttachment(
                        payloadId = 101L,
                        fileName = "archive.bin",
                        mimeType = "application/octet-stream",
                        size = file1Bytes.size.toLong(),
                        fileType = FileMetadata.Type.DOCUMENT
                    ) { ByteArrayInputStream(file1Bytes) },
                    OutgoingAttachment.FileAttachment(
                        payloadId = 102L,
                        fileName = "note.txt",
                        mimeType = "text/plain",
                        size = file2Bytes.size.toLong(),
                        fileType = FileMetadata.Type.DOCUMENT
                    ) { ByteArrayInputStream(file2Bytes) },
                    OutgoingAttachment.TextAttachment(
                        payloadId = 103L,
                        textTitle = "microG",
                        textBody = sharedText,
                        textType = TextMetadata.Type.URL
                    ),
                    OutgoingAttachment.WifiAttachment(
                        payloadId = 104L,
                        ssid = "HomeNet",
                        securityType = WifiCredentialsMetadata.SecurityType.WPA_PSK,
                        password = wifiPassword,
                        hiddenSsid = true
                    )
                ),
                qrPrivateKey = qrPair.private,
                callbacks = object : QuickShareProtocolSession.SenderCallbacks {
                    override fun onPinGenerated(pinCode: String) {
                        senderPin.set(pinCode)
                    }
                }
            )
        }

        assertTrue(receiverDone.await(15, TimeUnit.SECONDS))
        serverSocket.close()
        receiverError.get()?.let { throw it }

        assertNotNull(senderPin.get())
        assertEquals(senderPin.get(), receivedPin.get())
        assertTrue(receivedQrVerified.get())
        assertArrayEquals(file1Bytes, receivedFiles["archive.bin"])
        assertArrayEquals(file2Bytes, receivedFiles["note.txt"])
        assertEquals(1, receivedTexts.size)
        assertEquals(sharedText, receivedTexts[0].text)
        assertEquals(TextMetadata.Type.URL, receivedTexts[0].type)
        assertEquals(1, receivedWifis.size)
        assertEquals("HomeNet", receivedWifis[0].ssid)
        assertEquals(wifiPassword, receivedWifis[0].password)
        assertTrue(receivedWifis[0].hiddenSsid)
    }

    @Test
    fun receiverRejectThrowsTransferRejectedOnSender() {
        val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverDone = CountDownLatch(1)

        Thread {
            try {
                serverSocket.accept().use { sock ->
                    runCatching {
                        QuickShareProtocolSession.receive(
                            input = sock.getInputStream(),
                            output = sock.getOutputStream(),
                            callbacks = object : QuickShareProtocolSession.ReceiverCallbacks<ByteArrayOutputStream> {
                                override fun onIntroduction(introduction: IncomingIntroduction): ConnectionResponseFrame.Status {
                                    return ConnectionResponseFrame.Status.REJECT
                                }

                                override fun openFileSink(fileMeta: IncomingFileMeta) =
                                    ByteArrayOutputStream().let { it to it }
                            }
                        )
                    }
                }
            } finally {
                receiverDone.countDown()
            }
        }.start()

        val thrown = assertThrows(QuickShareProtocolSession.TransferRejectedException::class.java) {
            Socket("127.0.0.1", serverSocket.localPort).use { sock ->
                QuickShareProtocolSession.send(
                    input = sock.getInputStream(),
                    output = sock.getOutputStream(),
                    localEndpointId = "XY99",
                    localEndpointInfo = QuickShareEndpointInfo(
                        isVisible = true,
                        deviceType = PeerDeviceType.PHONE,
                        saltAndKey = ByteArray(16) { 8 },
                        deviceName = "Sender"
                    ),
                    attachments = listOf(
                        OutgoingAttachment.TextAttachment(
                            payloadId = 201L,
                            textTitle = "hi",
                            textBody = "hello"
                        )
                    )
                )
            }
        }
        assertEquals(ConnectionResponseFrame.Status.REJECT, thrown.status)
        assertTrue(receiverDone.await(10, TimeUnit.SECONDS))
        serverSocket.close()
    }
}
