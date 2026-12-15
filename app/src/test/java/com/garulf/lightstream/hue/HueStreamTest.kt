package com.garulf.lightstream.hue

import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.DTLSServerProtocol
import org.bouncycastle.tls.PSKTlsServer
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.TlsPSKIdentityManager
import org.bouncycastle.tls.UDPTransport
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class HueStreamTest {
    private val area = EntertainmentArea(
        "188134eb-b412-418b-aeb8-812a61e4ecab", "TV",
        listOf(HueChannel(3, 0f, 0f, 0f), HueChannel(8, 0f, 0f, 0f)),
    )
    private val colors = intArrayOf(0xff007fa0.toInt(), 0x3421ff)

    @Test
    fun encodesV2HeaderAreaAndBigEndianRgbForEachChannel() {
        val packet = HuePacket(area)
        val bytes = packet.encode(colors)
        assertArrayEquals(
            "HueStream".toByteArray() + byteArrayOf(2, 0, 0, 0, 0, 0, 0) + area.id.toByteArray() +
                byteArrayOf(3, 0, 0, 127, 127, -96, -96, 8, 52, 52, 33, 33, -1, -1),
            bytes,
        )
        repeat(256) { index ->
            assertEquals((index + 1).toByte(), packet.encode(colors)[11])
        }
    }

    @Test
    fun refusesTruncatedAreasOrIncorrectColorCount() {
        assertThrows(IOException::class.java) { HuePacket(area.copy(id = "invalid")) }
        assertThrows(IOException::class.java) { HuePacket(area.copy(channels = emptyList())) }
        assertThrows(IllegalArgumentException::class.java) { HuePacket(area).encode(intArrayOf(0)) }
    }

    @Test(timeout = 15_000)
    fun streamsToAnAuthenticatedDtls12PeerAndStopsExactlyOnce() {
        val localhost = InetAddress.getLoopbackAddress()
        val key = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val identities = object : TlsPSKIdentityManager {
            override fun getHint(): ByteArray? = null
            override fun getPSK(identity: ByteArray): ByteArray? =
                if (identity.decodeToString() == "app-id") key.copyOf() else null
        }
        val server = object : PSKTlsServer(BcTlsCrypto(SecureRandom()), identities) {
            override fun getSupportedVersions(): Array<ProtocolVersion> = ProtocolVersion.DTLSv12.only()
            override fun getSupportedCipherSuites() = intArrayOf(CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
            override fun getHandshakeTimeoutMillis() = 5_000
        }
        DatagramSocket(0, localhost).use { receiver ->
            DatagramSocket(0, localhost).use { sender ->
                receiver.connect(sender.localSocketAddress)
                sender.connect(receiver.localSocketAddress)
                val received = CompletableFuture.supplyAsync {
                    val peer = DTLSServerProtocol().accept(server, UDPTransport(receiver, 1500))
                    val bytes = ByteArray(1500)
                    bytes.copyOf(peer.receive(bytes, 0, bytes.size, 3_000))
                }
                val transport = handshake(UDPTransport(sender, 1500), "app-id", key.copyOf())
                var stops = 0
                val stream = HueStream(HuePacket(area), transport, { true }) { stops++ }
                stream.use {
                    it.send(colors)
                    assertArrayEquals(HuePacket(area).encode(colors), received.get(6, TimeUnit.SECONDS))
                }
                stream.close()
                assertEquals(1, stops)
                assertThrows(IOException::class.java) { stream.send(colors) }
            }
        }
    }
}
