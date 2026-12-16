package com.garulf.lightstream

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.garulf.lightstream.hue.BridgeCredentials
import com.garulf.lightstream.sync.Response
import com.garulf.lightstream.sync.Tuning
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray

internal object BridgePairing {
    private val alias = "lightstream.hue"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    fun encrypt(credentials: BridgeCredentials): String {
        val payload = with(credentials) { JSONArray(listOf(address, username, clientKey, certificateSha256)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.iv + cipher.doFinal(payload.toString().toByteArray())
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    fun decrypt(pairing: String): BridgeCredentials {
        val encrypted = Base64.decode(pairing, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encrypted, 0, 12))
        val payload = JSONArray(String(cipher.doFinal(encrypted, 12, encrypted.size - 12), Charsets.UTF_8))
        return BridgeCredentials(payload.getString(0), payload.getString(1), payload.getString(2), payload.getString(3))
    }
}

class BridgeStore(context: Context) {
    private val prefs = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)

    internal val encryptedPairing get() = prefs.getString("pairing", null)

    fun credentials() = encryptedPairing?.let(BridgePairing::decrypt)

    fun save(credentials: BridgeCredentials) {
        prefs.edit().putString("pairing", BridgePairing.encrypt(credentials)).remove("area").apply()
    }

    fun forget() = prefs.edit().remove("pairing").remove("area").apply()

    var areaId: String?
        get() = prefs.getString("area", null)
        set(value) { prefs.edit().putString("area", value).apply() }

    var tuning: Tuning
        get() = Tuning(
            prefs.getInt("brightness", 80).coerceIn(5, 100),
            Response.entries.find { it.name == prefs.getString("response", null) } ?: Response.BALANCED,
        )
        set(value) {
            prefs.edit().putInt("brightness", value.brightness).putString("response", value.response.name).apply()
        }
}
