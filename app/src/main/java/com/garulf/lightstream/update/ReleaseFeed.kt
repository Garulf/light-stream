package com.garulf.lightstream.update

import com.garulf.lightstream.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val PREVIEW_TAG = "release-preview"
private const val MAX_APK = 128L * 1024 * 1024
private val version = Regex("""(0|[1-9]\d{0,2})\.(0|[1-9]\d?)\.(0|[1-9]\d?)(?:-rc\.([1-9]\d{0,2}))?""")

@ConsistentCopyVisibility
internal data class Release private constructor(val name: String, val code: Int, val size: Long) {
    val apk = "light-stream-$name.apk"
    val preview = "-rc." in name
    val tag = if (preview) PREVIEW_TAG else "v$name"

    companion object {
        fun from(name: String, size: Long): Release? {
            val (major, minor, patch, rc) = version.matchEntire(name)?.destructured ?: return null
            if (major.toInt() > 209 || size !in 1..MAX_APK) return null
            val stable = (major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt()) * 1_000
            val code = stable + (rc.toIntOrNull()?.minus(1_000) ?: 0)
            return if (code > 0) Release(name, code, size) else null
        }
    }
}

internal fun parseRelease(body: String, preview: Boolean): Release? {
    val json = JSONObject(body)
    if (json.getBoolean("draft") || json.getBoolean("prerelease") != preview) return null
    val assets = json.getJSONArray("assets")
    val files = List(assets.length()) { assets.getJSONObject(it) }
    if (files.none { it.getString("name") == "SHA256SUMS" }) return null
    val apk = files.singleOrNull { it.getString("name").endsWith(".apk") } ?: return null
    val name = apk.getString("name")
    val release = Release.from(name.removePrefix("light-stream-").removeSuffix(".apk"), apk.getLong("size"))
    return release?.takeIf { it.apk == name && it.preview == preview && it.tag == json.getString("tag_name") }
}

internal class UpdateFailure(message: String) : IOException(message)

internal class ReleaseFeed(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(2, TimeUnit.MINUTES)
        .build(),
) {
    private val repo = BuildConfig.UPDATE_REPO

    fun latest(beta: Boolean): Release? {
        val stable = fetch("latest", preview = false)
        if (!beta) return stable
        val preview = fetch("tags/$PREVIEW_TAG", preview = true)
        return listOfNotNull(stable, preview).maxByOrNull(Release::code)
    }

    private fun fetch(path: String, preview: Boolean): Release? {
        get("https://api.github.com/repos/$repo/releases/$path").use { response ->
            if (response.code == 404) return null
            if (response.code == 403 || response.code == 429) {
                throw UpdateFailure("GitHub is limiting requests. Try again later.")
            }
            if (!response.isSuccessful) throw IOException()
            return parseRelease(response.body.string(), preview)
        }
    }

    fun download(release: Release, target: File, progress: (Int) -> Unit) {
        val base = "https://github.com/$repo/releases/download/${release.tag}"
        val checksum = get("$base/SHA256SUMS").use {
            if (!it.isSuccessful) throw IOException()
            val line = Regex("""([a-fA-F0-9]{64}) [ *]${Regex.escape(release.apk)}""")
            it.body.charStream().useLines { lines ->
                lines.mapNotNull { line.matchEntire(it)?.groupValues?.get(1) }.singleOrNull()
            } ?: throw UpdateFailure("No checksum for ${release.apk}")
        }
        get("$base/${release.apk}").use {
            if (!it.isSuccessful) throw IOException()
            target.outputStream().use { out ->
                verifiedCopy(it.body.byteStream(), out, release.size, checksum, progress)
            }
        }
    }

    private fun get(url: String) = http.newCall(
        Request.Builder().url(url).header("User-Agent", "Light-Stream-updater").build()
    ).execute()
}

internal fun verifiedCopy(
    input: InputStream,
    output: OutputStream,
    expectedSize: Long,
    checksum: String,
    progress: (Int) -> Unit,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var count = 0L
    var last = -1
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        count += read
        if (count > expectedSize) throw UpdateFailure("Update exceeds the published size")
        digest.update(buffer, 0, read)
        output.write(buffer, 0, read)
        val percent = (count * 100 / expectedSize).toInt()
        if (percent != last) progress(percent)
        last = percent
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it) }
    if (count != expectedSize || !hash.equals(checksum, ignoreCase = true)) {
        throw UpdateFailure("The downloaded update failed verification")
    }
}
