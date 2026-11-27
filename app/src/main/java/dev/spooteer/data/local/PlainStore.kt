package dev.spooteer.data.local

import android.content.Context

/**
 * Non-secret small values (signed-in flags, display names, avatar URLs).
 * Plain SharedPreferences: no Keystore decryption on the main thread at startup.
 * Tokens and other secrets stay in [SecureStore].
 */
class PlainStore(context: Context) {
    private val prefs = context.getSharedPreferences("wave_profile", Context.MODE_PRIVATE)

    fun get(name: String): String? = prefs.getString(name, null)

    fun put(name: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(name) else putString(name, value) }.apply()
    }

    fun clear(vararg names: String) = prefs.edit().apply { names.forEach { remove(it) } }.apply()
}
