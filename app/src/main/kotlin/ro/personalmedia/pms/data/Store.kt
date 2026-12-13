package ro.personalmedia.pms.data

import android.content.Context
import android.content.SharedPreferences

/** SharedPreferences as [KeyValue]. Values of another type (the profile-era `anchors` set) read as absent and are still removable. */
class PrefsKeyValue(private val p: SharedPreferences) : KeyValue {
    override fun get(key: String): String? = p.all[key] as? String
    override fun put(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
    override fun keys(): Set<String> = p.all.keys.toSet()
}

/** What the app remembers between launches besides the server registry: only device-wide choices. */
class Store(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("pms", Context.MODE_PRIVATE)
    val kv: KeyValue = PrefsKeyValue(p)
    val registry = ServerRegistry(kv, SecretBox())

    /** "auto", "phone" or "tv": lets a head unit or a TV box choose the layout by hand. */
    var uiMode: String
        get() = p.getString("ui_mode", "auto") ?: "auto"
        set(v) = p.edit().putString("ui_mode", v).apply()

    /** Where the profile-era app was connected; only ever a suggestion for the Connect screen. */
    var suggestedAddress: String?
        get() = p.getString("suggested_address", null)
        set(v) = p.edit().apply { if (v == null) remove("suggested_address") else putString("suggested_address", v) }.apply()
}
