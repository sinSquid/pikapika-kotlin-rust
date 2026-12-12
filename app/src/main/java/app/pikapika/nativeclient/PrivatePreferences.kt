package app.pikapika.nativeclient

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class PrivatePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("pika_private", Context.MODE_PRIVATE)

    suspend fun load(name: String): String? = withContext(Dispatchers.IO) {
        val stored = preferences.getString(name, null) ?: return@withContext null
        runCatching {
            val (iv, encrypted) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            cipher.updateAAD(name.toByteArray())
            cipher.doFinal(encrypted).decodeToString()
        }.getOrNull()
    }

    suspend fun save(name: String, value: String?) = saveAll(name to value)

    suspend fun saveAll(vararg entries: Pair<String, String?>) = withContext(Dispatchers.IO) {
        writeEntries(*entries)
    }

    fun writeEntries(vararg entries: Pair<String, String?>) {
        val edit = preferences.edit()
        for ((name, value) in entries) {
            if (value == null) {
                edit.remove(name)
            } else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                cipher.updateAAD(name.toByteArray())
                val stored = listOf(cipher.iv, cipher.doFinal(value.toByteArray()))
                    .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
                edit.putString(name, stored)
            }
        }
        check(edit.commit())
    }

    private companion object {
        const val alias = "pika.local.preferences"

        @Synchronized
        fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(alias, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
        }
    }
}
