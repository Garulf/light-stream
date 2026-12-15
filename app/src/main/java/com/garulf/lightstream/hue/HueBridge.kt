package com.garulf.lightstream.hue

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import javax.net.ssl.SSLPeerUnverifiedException

data class BridgeCredentials(
    val address: String,
    val username: String,
    val clientKey: String,
    val certificateSha256: String,
) {
    override fun toString() = "BridgeCredentials(address=$address)"
}

data class HueChannel(val id: Int, val x: Float, val y: Float, val z: Float)
data class EntertainmentArea(val id: String, val name: String, val channels: List<HueChannel>)

private const val AREAS = "/clip/v2/resource/entertainment_configuration"
private val JSON = "application/json".toMediaType()
internal val areaId = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

class HueBridge(private val credentials: BridgeCredentials) {
    private val address = localAddress(credentials.address)
    private val client = bridgeHttpClient(address, credentials.certificateSha256)

    companion object {
        fun discover(context: Context): List<String> = discoverBridges(context)

        fun pair(address: String): BridgeCredentials {
            val host = localAddress(address)
            val request = Request.Builder().url("https://$host/api")
                .post("""{"devicetype":"lightstream#androidtv","generateclientkey":true}""".toRequestBody(JSON))
                .build()
            return bridgeHttpClient(host, null).bridgeRequest(request) { response ->
                val pin = response.handshake?.peerCertificates?.firstOrNull()?.fingerprint()
                    ?: throw IOException("Missing bridge certificate.")
                parsePairing(host, pin, response.body.string())
            }
        }
    }

    fun areas(): List<EntertainmentArea> =
        client.bridgeRequest(request(AREAS).build()) { parseAreas(it.body.string()) }

    suspend fun start(area: EntertainmentArea): HueStream {
        currentCoroutineContext().ensureActive()
        val packet = HuePacket(area)
        val key = decodeClientKey(credentials.clientKey)
        val identity = client.bridgeRequest(request("/auth/v1").build()) {
            it.header("hue-application-id")?.takeIf(String::isNotBlank)
                ?: throw IOException("Missing Hue application ID. Pair the bridge again.")
        }
        fun ownsArea() = client.bridgeRequest(request("$AREAS/${area.id}").build()) {
            isOwner(it.body.string(), identity)
        }
        fun release() {
            if (ownsArea()) action(area.id, "stop")
        }
        currentCoroutineContext().ensureActive()
        action(area.id, "start")
        try {
            currentCoroutineContext().ensureActive()
            val transport = connectDtls(address, identity, key)
            return HueStream(packet, transport, ::ownsArea, ::release)
        } catch (e: Exception) {
            runCatching(::release).exceptionOrNull()?.let(e::addSuppressed)
            if (e is CancellationException) throw e
            throw IOException("Could not start Hue streaming. Check the bridge connection.", e)
        }
    }

    private fun request(path: String) = Request.Builder()
        .url("https://$address$path")
        .header("hue-application-key", credentials.username)

    private fun action(id: String, name: String) {
        val request = request("$AREAS/$id").put("""{"action":"$name"}""".toRequestBody(JSON)).build()
        client.bridgeRequest(request) { parseData(it.body.string()) }
    }
}

private inline fun <T> OkHttpClient.bridgeRequest(request: Request, read: (Response) -> T): T {
    try {
        newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(when (response.code) {
                    401, 403 -> "Pair your Hue Bridge again."
                    404 -> "Check your bridge software and Entertainment area."
                    503 -> "The bridge is busy. Stop any other sync session and try again."
                    else -> "Hue Bridge returned HTTP ${response.code}."
                })
            }
            return read(response)
        }
    } catch (e: SSLPeerUnverifiedException) {
        throw IOException("The Hue Bridge certificate changed. Check the address and pair again.", e)
    } catch (e: JSONException) {
        throw IOException("Unexpected response from the Hue Bridge.", e)
    }
}

internal fun parsePairing(address: String, pin: String, body: String): BridgeCredentials {
    val result = JSONArray(body).getJSONObject(0)
    val success = result.optJSONObject("success") ?: throw IOException(
        if (result.optJSONObject("error")?.optInt("type") == 101) {
            "Press the link button on your Hue Bridge, then try again."
        } else {
            "Pairing failed. Check that your bridge supports Hue Entertainment."
        },
    )
    val username = success.getString("username")
    if (username.isBlank() || username.any { it.code !in 33..126 }) throw IOException("Invalid Hue application key.")
    val clientKey = success.getString("clientkey")
    decodeClientKey(clientKey)
    return BridgeCredentials(address, username, clientKey, pin)
}

internal fun decodeClientKey(value: String): ByteArray {
    if (!Regex("[0-9a-fA-F]{32}").matches(value)) throw IOException("Invalid client key. Pair the bridge again.")
    return ByteArray(16) { value.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

private fun parseData(body: String): JSONArray {
    val json = JSONObject(body)
    if (json.getJSONArray("errors").length() > 0) {
        throw IOException("Hue Bridge rejected the request. Check the area and any other sync sessions.")
    }
    return json.getJSONArray("data")
}

internal fun isOwner(body: String, identity: String): Boolean {
    val area = parseData(body).optJSONObject(0) ?: return false
    return area.optString("status") == "active" &&
        area.optJSONObject("active_streamer")?.optString("rid") == identity
}

internal fun parseAreas(body: String): List<EntertainmentArea> {
    val data = parseData(body)
    return List(data.length()) { index ->
        val area = data.getJSONObject(index)
        val id = area.getString("id")
        if (!areaId.matches(id)) throw IOException("Invalid Hue Entertainment area ID.")
        val name = area.optJSONObject("metadata")?.optString("name")?.takeIf(String::isNotBlank)
            ?: area.optString("name", "Entertainment area")
        val channels = area.getJSONArray("channels")
        EntertainmentArea(id, name, List(channels.length()) { i ->
            val channel = channels.getJSONObject(i)
            val position = channel.optJSONObject("position")
            fun axis(key: String) = position?.optDouble(key, 0.0)?.toFloat() ?: 0f
            HueChannel(channel.getInt("channel_id"), axis("x"), axis("y"), axis("z"))
        })
    }.filter { it.channels.isNotEmpty() }
}
