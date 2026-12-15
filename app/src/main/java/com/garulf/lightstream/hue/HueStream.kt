package com.garulf.lightstream.hue

import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.DTLSClientProtocol
import org.bouncycastle.tls.DatagramTransport
import org.bouncycastle.tls.PSKTlsClient
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.UDPTransport
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom

class HueStream internal constructor(
    private val packet: HuePacket,
    private val transport: DatagramTransport,
    val ownsArea: () -> Boolean,
    private val stop: () -> Unit,
) : Closeable {
    private var closed = false

    @Synchronized
    fun send(colors: IntArray) {
        if (closed) throw IOException("Hue stream closed.")
        val frame = packet.encode(colors)
        transport.send(frame, 0, frame.size)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            transport.close()
        } finally {
            stop()
        }
    }
}

internal fun connectDtls(address: String, identity: String, key: ByteArray): DatagramTransport {
    val socket = DatagramSocket()
    try {
        socket.connect(InetAddress.getByName(address), 2100)
        return handshake(UDPTransport(socket, 1500), identity, key)
    } catch (e: Exception) {
        socket.close()
        throw e
    }
}

internal fun handshake(transport: DatagramTransport, identity: String, key: ByteArray): DatagramTransport {
    val client = object : PSKTlsClient(BcTlsCrypto(SecureRandom()), identity.toByteArray(), key) {
        override fun getSupportedVersions(): Array<ProtocolVersion> = ProtocolVersion.DTLSv12.only()
        override fun getSupportedCipherSuites() = intArrayOf(CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
        override fun getHandshakeTimeoutMillis() = 5_000
    }
    return DTLSClientProtocol().connect(client, transport)
}

internal class HuePacket(area: EntertainmentArea) {
    private val count = area.channels.size
    private val bytes = ByteArray(52 + 7 * count)

    init {
        if (!areaId.matches(area.id) || count == 0 || area.channels.any { it.id !in 0..255 }) {
            throw IOException("Invalid Hue Entertainment area. Select a different area.")
        }
        "HueStream".toByteArray().copyInto(bytes)
        bytes[9] = 2
        area.id.toByteArray().copyInto(bytes, 16)
        area.channels.forEachIndexed { index, channel -> bytes[52 + 7 * index] = channel.id.toByte() }
    }

    private var sequence: Byte = 0

    fun encode(colors: IntArray): ByteArray {
        require(colors.size == count)
        bytes[11] = sequence++
        for (i in colors.indices) {
            val offset = 53 + 7 * i
            val color = colors[i]
            // Multiplication by 257 expands each RGB byte to the full 16-bit range.
            for (component in 0..2) {
                val value = (color ushr (16 - 8 * component)).toByte()
                bytes[offset + 2 * component] = value
                bytes[offset + 2 * component + 1] = value
            }
        }
        return bytes
    }
}
