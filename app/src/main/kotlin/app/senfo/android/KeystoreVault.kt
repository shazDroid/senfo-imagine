package app.senfo.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.senfo.shell.SecretVault
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys the user pastes (Google Maps, TMDB…) are encrypted with an AES key that lives in
 * the Android Keystore and never leaves it. Only the native HTTP layer reads them, at request time.
 */
class KeystoreVault(context: Context) : SecretVault {
    private val prefs = context.getSharedPreferences("senfo_vault", Context.MODE_PRIVATE)
    private val alias = "senfo_vault_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }

    override fun put(name: String, key: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(key.toByteArray())
        prefs.edit().putString("k:$name", Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)).apply()
    }

    override fun secret(name: String): String? = runCatching {
        val raw = Base64.decode(prefs.getString("k:$name", null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()

    override fun remove(name: String) { prefs.edit().remove("k:$name").apply() }
    override fun names(): List<String> = prefs.all.keys.filter { it.startsWith("k:") }.map { it.removePrefix("k:") }.sorted()
}
