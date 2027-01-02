package org.bakimgunlugu.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.ScreenLogin

/** Bilgisayarda saklanan her şey. Aynı anda ya bir kaynak ya da bir günlük ekranı bağlıdır; ikisi de yoksa hiçbir yerde değer görünmez. */
@Serializable
data class Saved(
    val source: SavedSource? = null,
    val screen: ScreenLogin? = null,
    /** Küçük pencere her zaman üstte durur; kapalı başlar. */
    val mini: Boolean = false,
    /** Ekran paylaşırken değer her yerden kalkar. */
    val hidden: Boolean = false,
    val design: String = "",
    val language: String = "tr",
)

/**
 * Giriş, AES ile şifrelenmiş tek dosyadadır. Anahtarı işletim sistemi korur: Mac'te Anahtar Zinciri, Windows'ta hesabın DPAPI
 * anahtarı. Dosya başka bilgisayara kopyalanınca açılmaz.
 */
class Store(private val folder: Path, private val vault: Vault = Vault.ofSystem(folder)) {
    private val file = folder.resolve("gosterge.bin")
    private val json = Json { ignoreUnknownKeys = true }

    /** Kayıt yoksa veya artık çözülemiyorsa boş döner; kişi yeniden giriş yapar. */
    fun load(): Saved = try {
        val bytes = Files.readAllBytes(file)
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(vault.read()!!, "AES"), GCMParameterSpec(128, bytes, 0, IV))
        json.decodeFromString(Saved.serializer(), cipher.doFinal(bytes, IV, bytes.size - IV).decodeToString())
    } catch (e: Exception) {
        Saved()
    }

    /** Kaydedilemezse istisna fırlatır; önceki kayıt bozulmaz. */
    fun save(saved: Saved) {
        Files.createDirectories(folder)
        val key = vault.read() ?: ByteArray(32).also { SecureRandom().nextBytes(it); vault.write(it) }
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val next = folder.resolve("gosterge.yeni")
        Files.write(next, cipher.iv + cipher.doFinal(json.encodeToString(Saved.serializer(), saved).toByteArray()))
        Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val AES = "AES/GCM/NoPadding"
        private const val IV = 12

        fun ofSystem(): Store {
            val home = Path.of(System.getProperty("user.home"))
            return Store(when {
                isMac -> home.resolve("Library/Application Support/BakimGunlugu")
                isWindows -> Path.of(System.getenv("LOCALAPPDATA") ?: "$home\\AppData\\Local").resolve("BakimGunlugu")
                else -> home.resolve(".config/bakim-gunlugu")
            })
        }
    }
}

internal val isMac = System.getProperty("os.name").startsWith("Mac")
internal val isWindows = System.getProperty("os.name").startsWith("Windows")

/** Şifreleme anahtarının durduğu yer. */
interface Vault {
    fun read(): ByteArray?
    fun write(key: ByteArray)

    companion object {
        fun ofSystem(folder: Path): Vault = if (isMac) Keychain else KeyFile(folder.resolve("anahtar"), protect = isWindows)
    }
}

/** Sistemin kendi `security` aracı. Anahtar komut satırında değil, girdi olarak verilir; başka programlar işlem listesinden okuyamaz. */
private object Keychain : Vault {
    private const val ITEM = "-a bakim-gunlugu -s org.bakimgunlugu.gosterge"

    override fun read(): ByteArray? = run("find-generic-password $ITEM -w").let { (ok, out) -> if (ok && out.isNotBlank()) Base64.getDecoder().decode(out.trim()) else null }

    override fun write(key: ByteArray) {
        run("add-generic-password -U $ITEM -w ${Base64.getEncoder().encodeToString(key)}")
        // Yazılamayan anahtarla şifrelenen giriş bir daha açılamazdı.
        if (!key.contentEquals(read())) throw IOException("Anahtar Zinciri'ne yazılamadı")
    }

    private fun run(command: String): Pair<Boolean, String> {
        val process = ProcessBuilder("/usr/bin/security", "-i").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.outputStream.use { it.write("$command\n".toByteArray()) }
        val out = process.inputStream.use { it.readBytes().decodeToString() }
        // Kilitli anahtar zinciri parola sorabilir.
        if (!process.waitFor(60, TimeUnit.SECONDS)) process.destroyForcibly()
        return (!process.isAlive && process.exitValue() == 0) to out
    }
}

/** Windows'ta dosyadaki anahtar DPAPI ile sarılıdır. Linux yalnız geliştirme içindir: anahtar, yalnız kullanıcının okuyabildiği dosyada açık durur. */
private class KeyFile(private val file: Path, private val protect: Boolean) : Vault {
    override fun read(): ByteArray? = if (!Files.exists(file)) null else Files.readAllBytes(file).let { if (protect) Crypt32Util.cryptUnprotectData(it) else it }

    override fun write(key: ByteArray) {
        if (protect) Files.write(file, Crypt32Util.cryptProtectData(key))
        else {
            Files.deleteIfExists(file)
            Files.write(Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))), key)
        }
    }
}
