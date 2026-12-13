package il.ac.tau.lecturesummarizer.moodle

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Username, ID number, and password for the university IdP.
 * Encrypted with an Android Keystore key that stays on this phone (backups are off).
 */
internal class UniversityLoginStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): UniversityLogin? = runCatching {
        val raw = prefs.getString(KEY, null) ?: return null
        decode(String(decrypt(Base64.decode(raw, Base64.NO_WRAP)), Charsets.UTF_8))
    }.getOrNull()

    fun save(login: UniversityLogin) {
        val blob = Base64.encodeToString(encrypt(encode(login).toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        prefs.edit().putString(KEY, blob).apply()
    }

    private fun encode(login: UniversityLogin) = JSONObject()
        .put("u", login.username.trim())
        .put("id", login.idNumber.trim())
        .put("p", login.password)
        .toString()

    private fun decode(json: String): UniversityLogin? {
        val o = JSONObject(json)
        val login = UniversityLogin(o.optString("u"), o.optString("id"), o.optString("p"))
        return login.takeUnless { it.username.isBlank() && it.idNumber.isBlank() && it.password.isEmpty() }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return byteArrayOf(iv.size.toByte()) + iv + ct
    }

    private fun decrypt(blob: ByteArray): ByteArray {
        val ivLen = blob[0].toInt() and 0xff
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ct = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    private companion object {
        const val PREFS = "university_login"
        const val KEY = "blob"
        const val ALIAS = "university_login_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
