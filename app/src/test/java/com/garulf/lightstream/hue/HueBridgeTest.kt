package com.garulf.lightstream.hue

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HueBridgeTest {
    @Test
    fun permitsOnlyUnambiguousLocalAddresses() {
        for (address in listOf("10.0.0.1", "172.16.0.1", "172.31.0.1", "192.168.1.200", "169.254.1.2")) {
            assertEquals(address, localAddress(" $address "))
        }
        for (address in listOf("8.8.8.8", "127.0.0.1", "172.32.0.1", "10.000.0.2", "192.168.1.256",
            "10.1", "10.0.0.1/other", "10.0.0.1@host", "10.0.0.1:443", "hue.local", "")) {
            assertThrows(IOException::class.java) { localAddress(address) }
        }
    }

    @Test
    fun onlyTrustsTheTwoHueRoots() {
        val issuers = bridgeTrustManager.acceptedIssuers
        assertEquals(2, issuers.size)
        assertEquals(setOf("root-bridge", "Hue Root CA 01"), issuers.map {
            it.verify(it.publicKey)
            it.subjectX500Principal.name.substringAfter("CN=").substringBefore(',')
        }.toSet())
    }

    @Test
    fun decodesBothPairingKeysAndRedactsThemFromLogs() {
        val key = "01Af".repeat(8)
        val result = parsePairing("10.0.0.1", "pin", """[{"success":{"username":"app-user","clientkey":"$key"}}]""")
        assertEquals("app-user", result.username)
        assertEquals("pin", result.certificateSha256)
        assertArrayEquals(ByteArray(16) { if (it % 2 == 0) 1 else 0xaf.toByte() }, decodeClientKey(result.clientKey))
        assertFalse(result.toString().contains(key))
        assertFalse(result.toString().contains(result.username))
        assertThrows(IOException::class.java) { decodeClientKey("XX".repeat(16)) }
        assertThrows(IOException::class.java) { decodeClientKey(key.drop(2)) }
    }

    @Test
    fun reportsLinkButtonAndBridgeErrors() {
        val error = assertThrows(IOException::class.java) {
            parsePairing("10.0.0.1", "pin", """[{"error":{"type":101}}]""")
        }
        assertTrue(error.message.orEmpty().contains("link button"))
        assertThrows(IOException::class.java) {
            parseAreas("""{"errors":[{"description":"bridge busy"}],"data":[]}""")
        }
    }

    @Test
    fun onlyReleasesAnAreaStillOwnedByThisApp() {
        val active = """{"errors":[],"data":[{"status":"active","active_streamer":{"rid":"ours"}}]}"""
        assertTrue(isOwner(active, "ours"))
        assertFalse(isOwner(active, "other"))
        assertFalse(isOwner("""{"errors":[],"data":[{"status":"inactive"}]}""", "ours"))
        assertFalse(isOwner("""{"errors":[],"data":[]}""", "ours"))
    }

    @Test
    fun preservesChannelOrderPositionsAndSkipsEmptyAreas() {
        val id = "188134eb-b412-418b-aeb8-812a61e4ecab"
        val areas = parseAreas(
            """{"errors":[],"data":[
                {"id":"$id","metadata":{"name":"TV"},"channels":[
                    {"channel_id":8,"position":{"x":-0.6,"y":1,"z":0.2}},
                    {"channel_id":3}
                ]},
                {"id":"9a860347-d190-4fff-b3f6-2e3e157d55cf","channels":[]}
            ]}""",
        )
        assertEquals(
            EntertainmentArea(id, "TV", listOf(HueChannel(8, -.6f, 1f, .2f), HueChannel(3, 0f, 0f, 0f))),
            areas.single(),
        )
    }
}
