package com.melaik.wifiguard.router

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Keeps router sign-ins on the phone, encrypted with a key that cannot leave it. */
class KeystoreRouterStore(context: Context) : RouterStore {
    private val prefs = context.getSharedPreferences("routers", Context.MODE_PRIVATE)

    override fun load(address: String): SavedRouter? {
        val stored = prefs.getString("router $address", null) ?: return null
        return try {
            val json = JSONObject(decrypt(stored))
            SavedRouter(address, json.text("network"), json.getString("brand"), json.getString("user"), json.getString("password"))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun save(router: SavedRouter) {
        val json = JSONObject().put("network", router.network).put("brand", router.brand)
            .put("user", router.user).put("password", router.password)
        prefs.edit { putString("router ${router.address}", encrypt(json.toString())) }
    }

    override fun forget(address: String) = prefs.edit {
        remove("router $address")
        remove("blocked $address")
    }

    override fun loadBlocked(address: String): List<BlockedDevice> = try {
        JSONArray(prefs.getString("blocked $address", "[]")).objects().map { BlockedDevice(it.getString("mac"), it.text("name")) }
    } catch (_: JSONException) {
        emptyList()
    }

    override fun saveBlocked(address: String, devices: List<BlockedDevice>) {
        val array = JSONArray(devices.map { JSONObject().put("mac", it.mac).put("name", it.name) })
        prefs.edit { putString("blocked $address", array.toString()) }
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    }

    private fun decrypt(text: String): String {
        val data = Base64.getDecoder().decode(text)
        val spec = GCMParameterSpec(128, data, 0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), spec) }
        return String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES))
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "router-sign-in"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
