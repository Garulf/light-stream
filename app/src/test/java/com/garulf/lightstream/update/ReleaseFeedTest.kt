package com.garulf.lightstream.update

import com.garulf.lightstream.BuildConfig
import java.io.ByteArrayOutputStream
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReleaseFeedTest {
    @get:Rule val folder = TemporaryFolder()

    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val api = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases"

    private fun feed(respond: (String) -> Pair<Int, String>) = ReleaseFeed(
        OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = respond(chain.request().url.toString())
            Response.Builder()
                .request(chain.request())
                .code(code)
                .protocol(Protocol.HTTP_1_1)
                .message("Test")
                .body(body.toResponseBody())
                .build()
        }.build()
    )

    private fun metadata(name: String, beta: Boolean = false) = """
        {
            "draft":false,
            "prerelease":$beta,
            "tag_name":"${if (beta) "release-preview" else "v$name"}",
            "assets":[
                {"name":"SHA256SUMS"},
                {"name":"light-stream-$name.apk","size":3,"browser_download_url":"https://invalid.example/"}
            ]
        }
    """.trimIndent()

    @Test fun usesGradleVersionOrderingAcrossPatchesAndCandidates() {
        assertEquals(BuildConfig.VERSION_CODE, Release.from(BuildConfig.VERSION_NAME, 1)?.code)
        assertEquals(100_000, Release.from("0.1.0", 1)?.code)
        assertEquals(100_001, Release.from("0.1.1-rc.1", 1)?.code)
        assertEquals(100_999, Release.from("0.1.1-rc.999", 1)?.code)
        assertEquals(101_000, Release.from("0.1.1", 1)?.code)
    }

    @Test fun rejectsUnrepresentableOrUntrustedMetadata() {
        listOf("210.0.0", "1.100.1", "1.0.100", "1.0.0-rc.0", "1.1.1-rc.1000", "1.0.0/../x").forEach {
            assertNull(Release.from(it, 1))
        }
        assertNull(Release.from("0.1.0", Long.MAX_VALUE))
        assertNull(Release.from("0.1.0", 0))
        val stable = metadata("0.1.0")
        assertNull(parseRelease(stable.replace("v0.1.0", "v0.2.0"), false))
        assertNull(parseRelease(stable.replace("SHA256SUMS", "checksums"), false))
        assertNull(parseRelease(stable.replace("light-stream-", ""), false))
        assertNull(parseRelease(stable.replace("\"draft\":false", "\"draft\":true"), false))
        assertNull(parseRelease(metadata("0.1.0-rc.1"), false))
        assertNull(parseRelease(metadata("0.1.0", true), true))
    }

    @Test fun onlyOptedInUsersQueryPreviewAndStableWinsWhenNewer() {
        var requestedPreview = false
        var candidate = "0.2.0-rc.1"
        val releases = feed { url ->
            when (url) {
                "$api/latest" -> 200 to metadata("0.1.1")
                "$api/tags/release-preview" -> {
                    requestedPreview = true
                    200 to metadata(candidate, true)
                }
                else -> error(url)
            }
        }
        assertEquals("0.1.1", releases.latest(false)?.name)
        assertFalse(requestedPreview)
        assertEquals(candidate, releases.latest(true)?.name)
        assertTrue(requestedPreview)
        candidate = "0.1.1-rc.9"
        assertEquals("0.1.1", releases.latest(true)?.name)
    }

    @Test fun handlesUnpublishedOrPrivateReleasesAndRateLimits() {
        assertNull(feed { 404 to "" }.latest(true))
        assertThrows(UpdateFailure::class.java) { feed { 429 to "" }.latest(false) }
        val stableOnly = feed { if (it == "$api/latest") 200 to metadata("0.2.0") else 404 to "" }
        assertEquals("0.2.0", stableOnly.latest(true)?.name)
    }

    @Test fun downloadsOnlyFromTheReleaseAndMatchesTheExactChecksumEntry() {
        val file = folder.newFile()
        val base = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/release-preview"
        val release = requireNotNull(parseRelease(metadata("0.1.1-rc.3", true), true))
        var sums = "$hash  ${release.apk}.old\n"
        val releases = feed {
            when (it) {
                "$base/SHA256SUMS" -> 200 to sums
                "$base/${release.apk}" -> 200 to "abc"
                else -> error(it)
            }
        }
        assertThrows(UpdateFailure::class.java) { releases.download(release, file) {} }
        sums += "$hash  ${release.apk}\n"
        var last = 0
        releases.download(release, file) { last = it }
        assertEquals("abc", file.readText())
        assertEquals(100, last)
    }

    @Test fun rejectsTruncatedOversizedOrModifiedApks() {
        listOf("a", "abcd", "bad").forEach { body ->
            assertThrows(UpdateFailure::class.java) {
                verifiedCopy(body.byteInputStream(), ByteArrayOutputStream(), 3, hash) {}
            }
        }
    }

    @Test fun onlyAcceptsAnUpgradeOfTheInstalledAppSignedByTheSameKeys() {
        val installed = ApkIdentity("com.garulf.lightstream", "0.1.0", 100_000L, setOf("first", "second"))
        val release = requireNotNull(Release.from("0.1.1", 3))
        val next = installed.copy(versionName = release.name, code = release.code.toLong())
        next.verifyAgainst(installed, release)
        listOf(
            next.copy(packageName = "another.app"),
            next.copy(code = next.code + 1),
            next.copy(versionName = "0.2.0"),
            next.copy(signers = emptySet()),
            next.copy(signers = setOf("first")),
            next.copy(signers = setOf("first", "other")),
        ).forEach {
            assertThrows(UpdateFailure::class.java) { it.verifyAgainst(installed, release) }
        }
        assertThrows(UpdateFailure::class.java) { next.verifyAgainst(next, release) }
    }

    @Test fun backgroundInstallsRequireSleepingTvPermissionAndNoPriorDecline() {
        assertTrue(canAutoInstall(31, interactive = false, granted = true, declined = false))
        assertFalse(canAutoInstall(30, interactive = false, granted = true, declined = false))
        assertFalse(canAutoInstall(35, interactive = true, granted = true, declined = false))
        assertFalse(canAutoInstall(35, interactive = false, granted = false, declined = false))
        assertFalse(canAutoInstall(35, interactive = false, granted = true, declined = true))
    }
}
