package org.bakimgunlugu.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceLogin

private const val IV_BYTES = 12

/**
 * Bir girişi (canlı şeker kaynağı veya kişisel günlük) şifreleyip tek dosyada tutar. Şifreleme anahtarı Android Keystore'dadır ve telefondan
 * çıkmaz. Dosya `noBackupFilesDir` içinde olmalı; yedeklere ve başka cihazlara taşınmaz.
 */
class CredentialStore<T>(file: File, private val type: KSerializer<T>, private val key: () -> SecretKey = ::keystoreKey) {
    private val file = AtomicFile(file)

    /** Kayıt yoksa veya artık çözülemiyorsa null döner; kişi yeniden giriş yapar. */
    fun load(): T? = try {
        val bytes = file.readFully()
        val cipher = cipher()
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        val text = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        Json.decodeFromString(type, text)
    } catch (e: Exception) {
        null
    }

    /** Kaydedilemezse istisna fırlatır; önceki kayıt bozulmaz. */
    fun save(saved: T) {
        val cipher = cipher()
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val text = Json.encodeToString(type, saved)
        val bytes = cipher.iv + cipher.doFinal(text.toByteArray())
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    /** Silinemezse false döner. */
    fun delete(): Boolean {
        file.delete()
        return !file.baseFile.exists()
    }
}

/** Yalnız kayıt hâlâ aynı girişe aitse değiştirir; silinen veya değişen girişi geri getirmez. Ana iş parçacığında çağrılır. */
fun CredentialStore<SavedSource>.update(login: SourceLogin, change: (SavedSource) -> SavedSource) {
    // Kaydedilemezse yalnız uygulama yeniden açıldığında bir kez daha denenir.
    runCatching { load()?.takeIf { it.login == login }?.let { save(change(it)) } }
}

private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

private fun keystoreKey(): SecretKey {
    val alias = "org.bakimgunlugu.source"
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
}
