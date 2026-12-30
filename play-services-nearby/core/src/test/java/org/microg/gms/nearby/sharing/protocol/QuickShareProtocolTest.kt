/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import org.microg.gms.nearby.sharing.proto.EcP256PublicKey
import org.microg.gms.nearby.sharing.proto.FileMetadata
import org.microg.gms.nearby.sharing.proto.GenericPublicKey
import org.microg.gms.nearby.sharing.proto.PublicKeyType
import org.microg.gms.nearby.sharing.proto.TextMetadata
import org.microg.gms.nearby.sharing.proto.UpgradeMedium
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class QuickShareProtocolTest {

    @Test
    fun hkdfSha256MatchesRfc5869TestCase1() {
        val ikm = ByteArray(22) { 0x0b.toByte() }
        val salt = byteArrayOf(
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x08, 0x09, 0x0a, 0x0b, 0x0c
        )
        val info = byteArrayOf(
            0xf0.toByte(), 0xf1.toByte(), 0xf2.toByte(), 0xf3.toByte(), 0xf4.toByte(),
            0xf5.toByte(), 0xf6.toByte(), 0xf7.toByte(), 0xf8.toByte(), 0xf9.toByte()
        )
        val expected = hexToBytes(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
        )
        val actual = HkdfSha256.derive(ikm, salt, info, 42)
        assertArrayEquals(expected, actual)
    }

    @Test
    fun pinDeriverUsesSignedBytesModulo9973() {
        // (-1)*1 + (-128)*31 + 127*961 + 1*9844 = -1 - 3968 + 122047 + 9844 = 127922
        // 127922 % 9973 = 8246 -> wait: let's verify exact signed byte arithmetic:
        // step 0: b=-1, mult=1 -> hash=-1, mult=31
        // step 1: b=-128, mult=31 -> hash=(-1 + -3968) % 9973 = -3969, mult=961
        // step 2: b=127, mult=961 -> hash=(-3969 + 122047) % 9973 = 118078 % 9973 = 8375, mult=29791 % 9973 = 9845
        // step 3: b=1, mult=9845 -> hash=(8375 + 9845) % 9973 = 18220 % 9973 = 8247
        val sample = byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x7F.toByte(), 0x01.toByte())
        assertEquals("8247", QuickSharePinDeriver.fromAuthToken(sample))
        assertEquals("0000", QuickSharePinDeriver.fromAuthToken(ByteArray(32)))
    }

    @Test
    fun p256ValidationRejectsOffCurvePoint() {
        val offCurve = GenericPublicKey(
            type = PublicKeyType.EC_P256,
            ec_p256_public_key = EcP256PublicKey(
                x = BigInteger.valueOf(5).toByteArray().toByteString(),
                y = BigInteger.valueOf(7).toByteArray().toByteString(),
            )
        )
        try {
            P256KeyCodec.decodeGenericPublicKey(GenericPublicKey.ADAPTER.encode(offCurve))
            fail("Expected Ukey2ProtocolException for off-curve point")
        } catch (_: Ukey2ProtocolException) {
            // expected
        }
    }

    @Test
    fun ukey2HandshakeAndD2dFullDuplexRejectTamperAndReplay() {
        val client = Ukey2ClientSession()
        val server = Ukey2ServerSession()

        val clientInit = client.createClientInit()
        val serverInit = server.processClientInitAndCreateServerInit(clientInit)
        val (clientFinish, clientRes) = client.processServerInitAndCreateClientFinish(serverInit)

        // Tampered ClientFinish must fail SHA-512 commitment check
        val tamperedFinish = clientFinish.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() }
        val serverTamperCheck = Ukey2ServerSession()
        serverTamperCheck.processClientInitAndCreateServerInit(clientInit)
        try {
            serverTamperCheck.processClientFinish(tamperedFinish)
            fail("Expected commitment mismatch on tampered ClientFinish")
        } catch (_: Ukey2ProtocolException) {
            // expected
        }

        val serverRes = server.processClientFinish(clientFinish)
        assertArrayEquals(clientRes.authString, serverRes.authString)
        assertEquals(clientRes.pinCode, serverRes.pinCode)

        val msg1 = "hello from sender".toByteArray(Charsets.UTF_8)
        val enc1 = clientRes.secureContext.encodeMessageToPeer(msg1)
        assertArrayEquals(msg1, serverRes.secureContext.decodeMessageFromPeer(enc1))

        // Replaying enc1 must fail sequence number verification
        try {
            serverRes.secureContext.decodeMessageFromPeer(enc1)
            fail("Expected replay rejection")
        } catch (_: Ukey2ProtocolException) {
            // expected
        }

        // Reverse direction works independently
        val reply = "ack from receiver".toByteArray(Charsets.UTF_8)
        val encReply = serverRes.secureContext.encodeMessageToPeer(reply)
        assertArrayEquals(reply, clientRes.secureContext.decodeMessageFromPeer(encReply))
    }

    @Test
    fun endpointInfoAndMdnsBluetoothBleAdvertisementsRoundTrip() {
        assertEquals(
            "a82efa21-ae5c-3dde-9bbc-f16da7b16c5a",
            QuickShareConstants.RFCOMM_SERVICE_UUID.toString()
        )
        val token = ByteArray(16) { (it + 1).toByte() }
        val info = EndpointInfo(
            version = 0,
            isVisible = true,
            deviceType = 1,
            deviceToken = token,
            deviceName = "Rishabh Pixel 🚀",
            tlvs = mapOf(QuickShareConstants.TLV_TYPE_VENDOR_ID to byteArrayOf(0x01)),
        )
        val decodedInfo = EndpointInfo.decode(info.encode())
        assertNotNull(decodedInfo)
        assertEquals("Rishabh Pixel 🚀", decodedInfo!!.deviceName)
        assertTrue(decodedInfo.isVisible)
        assertEquals(1, decodedInfo.deviceType)
        assertArrayEquals(byteArrayOf(0x01), decodedInfo.tlvs[QuickShareConstants.TLV_TYPE_VENDOR_ID])

        // mDNS instance name + NsdManager " (2)" collision suffix stripping
        val mdnsName = TransportAdvertisementCodec.encodeMdnsInstanceName("A7K9")
        assertEquals(14, mdnsName.length)
        assertEquals("A7K9", TransportAdvertisementCodec.decodeMdnsInstanceName(mdnsName))
        assertEquals("A7K9", TransportAdvertisementCodec.decodeMdnsInstanceName("$mdnsName (2)"))

        // Classic BluetoothDeviceName
        val btName = TransportAdvertisementCodec.encodeBluetoothDeviceName("A7K9", info)
        val btDecoded = TransportAdvertisementCodec.decodeBluetoothDeviceName(btName)
        assertNotNull(btDecoded)
        assertEquals("A7K9", btDecoded!!.endpointId)
        assertEquals("Rishabh Pixel 🚀", btDecoded.endpointInfo?.deviceName)

        // BLE Fast & Full Advertisements
        val fastBle = TransportAdvertisementCodec.encodeBleFastAdvertisement("A7K9", info)
        assertTrue("Legacy BLE fast adv fits <= 27 bytes", fastBle.size <= 27)
        val fastDecoded = TransportAdvertisementCodec.decodeBleAdvertisement(fastBle)
        assertNotNull(fastDecoded)
        assertEquals("A7K9", fastDecoded!!.endpointId)

        val fullBle = TransportAdvertisementCodec.encodeBleFullAdvertisement("A7K9", info, "AA:BB:CC:DD:EE:FF")
        val fullDecoded = TransportAdvertisementCodec.decodeBleAdvertisement(fullBle)
        assertNotNull(fullDecoded)
        assertEquals("A7K9", fullDecoded!!.endpointId)
        assertEquals("Rishabh Pixel 🚀", fullDecoded.endpointInfo?.deviceName)
        assertEquals("AA:BB:CC:DD:EE:FF", fullDecoded.bluetoothMacAddress)
    }

    @Test
    fun qrCodeUrlKeyDerivationHiddenNameAesGcmAndMatrixGeneration() {
        val senderQr = QrPairingCodec.generateSenderKeyContext()
        assertTrue(senderQr.qrUrl.startsWith(QuickShareConstants.QR_URL_PREFIX))

        val receiverQr = QrPairingCodec.parseQrUrl(senderQr.qrUrl)
        assertNotNull(receiverQr)
        assertArrayEquals(senderQr.advertisingToken, receiverQr!!.advertisingToken)
        assertArrayEquals(senderQr.nameEncryptionKey, receiverQr.nameEncryptionKey)

        // Hidden mode encrypts receiver name with AES-128-GCM + advertisingToken AAD
        val hiddenTlv = receiverQr.buildTlvPayload("MicroG Tablet", isVisible = false)
        assertTrue(senderQr.matchesReceiverTlv(hiddenTlv))
        assertEquals("MicroG Tablet", senderQr.decryptHiddenEndpointName(hiddenTlv))

        // Visible mode emits raw 16-byte advertisingToken
        val visibleTlv = receiverQr.buildTlvPayload("MicroG Tablet", isVisible = true)
        assertEquals(16, visibleTlv.size)
        assertTrue(senderQr.matchesReceiverTlv(visibleTlv))
        assertNull(senderQr.decryptHiddenEndpointName(visibleTlv))

        // IEEE P1363 ECDSA authString signature verification
        val authString = ByteArray(32) { (it * 7).toByte() }
        val sigP1363 = senderQr.signAuthStringP1363(authString)
        assertEquals(64, sigP1363.size)
        assertTrue(receiverQr.verifyAuthStringSignatureP1363(authString, sigP1363))
        val badAuth = authString.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        assertFalse(receiverQr.verifyAuthStringSignatureP1363(badAuth, sigP1363))

        // QR Matrix generation for 86+ char Quick Share URL (Version 5 -> 37x37 modules)
        val matrix = QrMatrixGenerator.encode(senderQr.qrUrl)
        assertEquals(37, matrix.size)
        assertEquals(37, matrix[0].size)
        assertTrue(matrix[0][0]) // top-left finder corner is dark
    }

    @Test
    fun safeFileNamingNeutralizesTraversalAndHiddenPrefixes() {
        assertEquals("passwd", SafeFileNaming.sanitizeFileName("../../etc/passwd"))
        assertEquals("secret.apk", SafeFileNaming.sanitizeFileName("..\\..\\.secret.apk"))
        assertEquals("QuickShare_file", SafeFileNaming.sanitizeFileName("   ...   "))
        assertEquals("Photos/Trip_2026", SafeFileNaming.sanitizeRelativeParentFolder("../Photos/../../.hidden/Trip:2026"))
        assertNull(SafeFileNaming.sanitizeRelativeParentFolder("../../.."))
    }

    @Test
    fun multiAttachmentLanLoopbackSessionTransfersExactBytes() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val executor = Executors.newFixedThreadPool(2)
        val payloadA = ByteArray(150_000).also { Random(42L).nextBytes(it) }
        val payloadB = "Quick Share over microG LAN".toByteArray(Charsets.UTF_8)

        val receivedFiles = Collections.synchronizedMap(LinkedHashMap<String, ByteArray>())
        val receivedTexts = Collections.synchronizedList(ArrayList<String>())

        val sinkFactory = object : IncomingPayloadSinkFactory {
            override fun createFileSink(metadata: FileMetadata): IncomingFileSink {
                val buf = ByteArrayOutputStream()
                return object : IncomingFileSink {
                    override val outputStream: OutputStream = buf
                    override fun commit() {
                        receivedFiles[metadata.name ?: "unknown"] = buf.toByteArray()
                    }

                    override fun abort() {}
                    override fun close() {}
                }
            }

            override fun onTextReceived(metadata: TextMetadata, text: String) {
                receivedTexts.add(text)
            }
        }

        val receiverPinRef = ArrayList<String>()
        val receiverFuture = executor.submit(Callable {
            val sock = server.accept()
            QuickShareSession.runReceiver(
                initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                sinkFactory = sinkFactory,
                confirmIncomingOffer = { offer ->
                    receiverPinRef.add(offer.pinCode)
                    true
                }
            )
        })

        val senderPinRef = ArrayList<String>()
        val senderFuture = executor.submit(Callable {
            val sock = Socket(InetAddress.getLoopbackAddress(), server.localPort)
            QuickShareSession.runSender(
                initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                localEndpointId = "SND1",
                localEndpointInfo = EndpointInfo(
                    isVisible = true,
                    deviceType = 1,
                    deviceToken = ByteArray(16) { 0x11 },
                    deviceName = "Sender Phone",
                ),
                files = listOf(
                    OutgoingFilePayload(
                        payloadId = 101L,
                        fileName = "../archive.bin",
                        mimeType = "application/octet-stream",
                        sizeBytes = payloadA.size.toLong(),
                        openStream = { ByteArrayInputStream(payloadA) },
                    ),
                    OutgoingFilePayload(
                        payloadId = 102L,
                        fileName = "note.txt",
                        mimeType = "text/plain",
                        sizeBytes = payloadB.size.toLong(),
                        openStream = { ByteArrayInputStream(payloadB) },
                    ),
                ),
                texts = listOf(
                    OutgoingTextPayload(
                        payloadId = 103L,
                        title = "Project URL",
                        text = "https://microg.org",
                    )
                ),
                onPinReady = { pin, _ -> senderPinRef.add(pin) },
            )
        })

        try {
            val senderRes = senderFuture.get(15, TimeUnit.SECONDS)
            val receiverRes = receiverFuture.get(15, TimeUnit.SECONDS)

            assertEquals(SessionOutcomeStatus.COMPLETE, senderRes.status)
            assertEquals(SessionOutcomeStatus.COMPLETE, receiverRes.status)
            assertEquals(senderPinRef.single(), receiverPinRef.single())
            assertArrayEquals(payloadA, receivedFiles["archive.bin"])
            assertArrayEquals(payloadB, receivedFiles["note.txt"])
            assertEquals(listOf("https://microg.org"), receivedTexts)
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun bluetoothSessionUpgradesMidSessionToWifiAwareViaBwuNegotiation() {
        val btServer = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val executor = Executors.newFixedThreadPool(2)
        val largeFile = ByteArray(256 * 1024).also { Random(99L).nextBytes(it) }
        val committed = Collections.synchronizedMap(LinkedHashMap<String, ByteArray>())

        // Simulated Wi-Fi Aware data-path socket factory backed by loopback TCP
        val bwuProvider = object : BandwidthUpgradeMediumProvider {
            override fun supportedUpgradeMediums(): List<UpgradeMedium> = listOf(UpgradeMedium.WIFI_AWARE)

            override fun hostUpgradeForPeer(preferredMediums: List<UpgradeMedium>): HostedUpgradeMedium? {
                if (!preferredMediums.contains(UpgradeMedium.WIFI_AWARE)) return null
                val nanServer = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
                // Encode port in service_info for loopback test harness
                val portBytes = nanServer.localPort.toString().toByteArray(Charsets.UTF_8)
                return HostedUpgradeMedium(
                    upgradePathInfo = UpgradePathInfo(
                        medium = UpgradePathInfo.Medium.WIFI_AWARE,
                        wifi_aware_credentials = UpgradePathInfo.WifiAwareCredentials(
                            service_id = QuickShareConstants.WIFI_AWARE_UPGRADE_SERVICE_NAME,
                            service_info = portBytes.toByteString(),
                            password = "nan-passphrase",
                        ),
                        supports_client_introduction_ack = true,
                    ),
                    acceptIncomingClient = { timeoutMs ->
                        nanServer.soTimeout = timeoutMs
                        val client = nanServer.accept()
                        PhysicalEndpointChannel.fromSocket(
                            "WIFI_AWARE",
                            client,
                            Closeable { nanServer.close() }
                        )
                    },
                    cleanup = Closeable { nanServer.close() },
                )
            }

            override fun connectToUpgradePath(
                pathInfo: UpgradePathInfo,
                timeoutMillis: Int,
            ): PhysicalEndpointChannel {
                val port = String(
                    pathInfo.wifi_aware_credentials!!.service_info!!.toByteArray(),
                    Charsets.UTF_8
                ).toInt()
                val sock = Socket(InetAddress.getLoopbackAddress(), port)
                return PhysicalEndpointChannel.fromSocket("WIFI_AWARE", sock)
            }
        }

        val sinkFactory = object : IncomingPayloadSinkFactory {
            override fun createFileSink(metadata: FileMetadata): IncomingFileSink {
                val out = ByteArrayOutputStream()
                return object : IncomingFileSink {
                    override val outputStream: OutputStream = out
                    override fun commit() {
                        committed[metadata.name ?: "file"] = out.toByteArray()
                    }

                    override fun abort() {}
                    override fun close() {}
                }
            }

            override fun onTextReceived(metadata: TextMetadata, text: String) {}
        }

        val receiverUpgradedMediums = Collections.synchronizedList(ArrayList<String>())
        val senderUpgradedMediums = Collections.synchronizedList(ArrayList<String>())

        val receiverFuture = executor.submit(Callable {
            val btSock = btServer.accept()
            QuickShareSession.runReceiver(
                initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("BLUETOOTH", btSock),
                sinkFactory = sinkFactory,
                bwuProvider = bwuProvider,
                preferBandwidthUpgrade = true,
                confirmIncomingOffer = { true },
                onMediumUpgraded = { receiverUpgradedMediums.add(it) },
            )
        })

        val senderFuture = executor.submit(Callable {
            val btSock = Socket(InetAddress.getLoopbackAddress(), btServer.localPort)
            QuickShareSession.runSender(
                initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("BLUETOOTH", btSock),
                localEndpointId = "BT01",
                localEndpointInfo = EndpointInfo(
                    isVisible = true,
                    deviceType = 1,
                    deviceToken = ByteArray(16) { 0x22 },
                    deviceName = "BT Sender",
                ),
                files = listOf(
                    OutgoingFilePayload(
                        payloadId = 555L,
                        fileName = "highspeed_photo.jpg",
                        mimeType = "image/jpeg",
                        sizeBytes = largeFile.size.toLong(),
                        openStream = { ByteArrayInputStream(largeFile) },
                    )
                ),
                texts = emptyList(),
                bwuProvider = bwuProvider,
                onMediumUpgraded = { senderUpgradedMediums.add(it) },
            )
        })

        try {
            val sOut = senderFuture.get(15, TimeUnit.SECONDS)
            val rOut = receiverFuture.get(15, TimeUnit.SECONDS)

            assertEquals(SessionOutcomeStatus.COMPLETE, sOut.status)
            assertEquals(SessionOutcomeStatus.COMPLETE, rOut.status)
            assertEquals("WIFI_AWARE", sOut.finalMedium)
            assertEquals("WIFI_AWARE", rOut.finalMedium)
            assertEquals(listOf("WIFI_AWARE"), senderUpgradedMediums)
            assertEquals(listOf("WIFI_AWARE"), receiverUpgradedMediums)
            assertArrayEquals(largeFile, committed["highspeed_photo.jpg"])
        } finally {
            btServer.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun qrSignedSessionAutoVerifiesWithoutManualPromptAndCancelAbortsSink() {
        val qrSender = QrPairingCodec.generateSenderKeyContext()
        val qrReceiver = QrPairingCodec.parseQrUrl(qrSender.qrUrl)!!
        val promptCalled = AtomicBoolean(false)

        val server1 = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val executor = Executors.newFixedThreadPool(2)
        try {
            val rFuture = executor.submit(Callable {
                val sock = server1.accept()
                QuickShareSession.runReceiver(
                    initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                    sinkFactory = object : IncomingPayloadSinkFactory {
                        override fun createFileSink(metadata: FileMetadata): IncomingFileSink {
                            throw AssertionError("No files expected")
                        }

                        override fun onTextReceived(metadata: TextMetadata, text: String) {}
                    },
                    qrReceiverKey = qrReceiver,
                    confirmIncomingOffer = {
                        promptCalled.set(true)
                        false
                    }
                )
            })
            val sFuture = executor.submit(Callable {
                val sock = Socket(InetAddress.getLoopbackAddress(), server1.localPort)
                QuickShareSession.runSender(
                    initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                    localEndpointId = "QRS1",
                    localEndpointInfo = EndpointInfo(
                        isVisible = true,
                        deviceType = 1,
                        deviceToken = ByteArray(16) { 0x33 },
                        deviceName = "QR Sender",
                    ),
                    files = emptyList(),
                    texts = listOf(OutgoingTextPayload(901L, "QR Msg", "Auto-verified via QR")),
                    qrSenderKey = qrSender,
                )
            })

            val sRes = sFuture.get(10, TimeUnit.SECONDS)
            val rRes = rFuture.get(10, TimeUnit.SECONDS)
            assertEquals(SessionOutcomeStatus.COMPLETE, sRes.status)
            assertEquals(SessionOutcomeStatus.COMPLETE, rRes.status)
            assertTrue(sRes.qrVerified)
            assertTrue(rRes.qrVerified)
            assertFalse("Manual PIN dialog must be skipped when QR signature verifies", promptCalled.get())
        } finally {
            server1.close()
        }

        // Verify mid-stream sender cancellation aborts uncommitted receiver file sink
        val server2 = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val sinkAborted = AtomicBoolean(false)
        val sinkCommitted = AtomicBoolean(false)
        val cancelFlag = AtomicBoolean(false)

        try {
            val rFuture2 = executor.submit(Callable {
                val sock = server2.accept()
                QuickShareSession.runReceiver(
                    initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                    sinkFactory = object : IncomingPayloadSinkFactory {
                        override fun createFileSink(metadata: FileMetadata): IncomingFileSink {
                            val out = ByteArrayOutputStream()
                            return object : IncomingFileSink {
                                override val outputStream: OutputStream = out
                                override fun commit() {
                                    sinkCommitted.set(true)
                                }

                                override fun abort() {
                                    sinkAborted.set(true)
                                }

                                override fun close() {}
                            }
                        }

                        override fun onTextReceived(metadata: TextMetadata, text: String) {}
                    },
                    confirmIncomingOffer = { true },
                )
            })

            val sFuture2 = executor.submit(Callable {
                val sock = Socket(InetAddress.getLoopbackAddress(), server2.localPort)
                val hugeData = ByteArray(512 * 1024) { 0x5A }
                QuickShareSession.runSender(
                    initialPhysicalChannel = PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock),
                    localEndpointId = "CAN1",
                    localEndpointInfo = EndpointInfo(
                        isVisible = true,
                        deviceType = 1,
                        deviceToken = ByteArray(16) { 0x44 },
                        deviceName = "Cancelling Sender",
                    ),
                    files = listOf(
                        OutgoingFilePayload(
                            payloadId = 999L,
                            fileName = "partial.iso",
                            mimeType = "application/octet-stream",
                            sizeBytes = hugeData.size.toLong(),
                            openStream = { ByteArrayInputStream(hugeData) },
                        )
                    ),
                    texts = emptyList(),
                    cancelled = cancelFlag,
                    onProgress = { transferred, _ ->
                        if (transferred >= 64 * 1024L) {
                            cancelFlag.set(true)
                        }
                    }
                )
            })

            sFuture2.get(10, TimeUnit.SECONDS)
            val rRes2 = rFuture2.get(10, TimeUnit.SECONDS)
            assertEquals(SessionOutcomeStatus.CANCELLED, rRes2.status)
            assertTrue("Partial file sink must be aborted on cancel", sinkAborted.get())
            assertFalse("Partial file sink must never be committed", sinkCommitted.get())
        } finally {
            server2.close()
            executor.shutdownNow()
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
