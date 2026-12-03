package dev.spooteer.data.local

import android.content.Context
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.util.Base64
import java.util.Properties

/** Small key/value file (Android: SharedPreferences). */
internal class PropertiesFile(private val file: File) {
    private val props = Properties().apply { if (file.exists()) runCatching { file.inputStream().use { load(it) } } }

    @Synchronized fun get(name: String): String? = props.getProperty(name)

    @Synchronized fun put(name: String, value: String?) {
        if (value == null) props.remove(name) else props.setProperty(name, value)
        save()
    }

    @Synchronized fun remove(vararg names: String) {
        names.forEach { props.remove(it) }
        save()
    }

    private fun save() = runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { props.store(it, null) }
        replaceFile(tmp, file)
    }
}

/** Non-secret small values (signed-in flags, display names, avatar URLs). */
class PlainStore(context: Context) {
    private val prefs = PropertiesFile(File(context.filesDir, "profile.properties"))

    fun get(name: String): String? = prefs.get(name)
    fun put(name: String, value: String?) = prefs.put(name, value)
    fun clear(vararg names: String) = prefs.remove(*names)
}

/**
 * Secrets (account cookies), encrypted with Windows' DPAPI: only this Windows account on
 * this PC can read them back, the same protection the Android Keystore gives on a phone.
 */
class SecureStore(context: Context) {
    private val prefs = PropertiesFile(File(context.filesDir, "secure.properties"))

    fun put(name: String, value: String?) {
        if (value == null) { prefs.put(name, null); return }
        val sealed = Crypt32Util.cryptProtectData(value.toByteArray())
        prefs.put(name, Base64.getEncoder().encodeToString(sealed))
    }

    fun get(name: String): String? {
        val raw = prefs.get(name) ?: return null
        return runCatching { String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(raw))) }
            .getOrElse { prefs.put(name, null); null }
    }

    fun clear(vararg names: String) = prefs.remove(*names)
}
