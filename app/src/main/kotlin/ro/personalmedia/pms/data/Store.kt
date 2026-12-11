package ro.personalmedia.pms.data

import android.content.Context
import android.content.SharedPreferences

/** What the app remembers between launches. The token is encrypted; nothing else here is secret. */
class Store(context: Context, private val box: SecretBox = SecretBox()) {
    private val p: SharedPreferences = context.getSharedPreferences("pms", Context.MODE_PRIVATE)

    var serverUrl: String?
        get() = p.getString("server", null)
        set(v) = p.edit().putString("server", v).apply()

    var token: String?
        get() = p.getString("token", null)?.let { box.open(it) }
        set(v) = p.edit().apply { if (v == null) remove("token") else putString("token", box.seal(v)) }.apply()

    var deviceScope: String
        get() = p.getString("scope", "full") ?: "full"
        set(v) = p.edit().putString("scope", v).apply()

    var deviceName: String?
        get() = p.getString("device_name", null)
        set(v) = p.edit().putString("device_name", v).apply()

    var accountName: String?
        get() = p.getString("account", null)
        set(v) = p.edit().putString("account", v).apply()

    var activeProfileId: Long
        get() = p.getLong("profile", -1)
        set(v) = p.edit().putLong("profile", v).apply()

    /** DER certificates (Base64) of authorities the person trusted for the current server. */
    var trustedAnchors: Set<String>
        get() = p.getStringSet("anchors", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("anchors", v).apply()

    /** "auto", "phone" or "tv": lets a head unit or a TV box choose the layout by hand. */
    var uiMode: String
        get() = p.getString("ui_mode", "auto") ?: "auto"
        set(v) = p.edit().putString("ui_mode", v).apply()

    var clientId: String
        get() = p.getString("client_id", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("client_id", it).apply() }
        set(v) = p.edit().putString("client_id", v).apply()

    fun signOutLocal() {
        p.edit().remove("token").remove("scope").remove("device_name").remove("account").remove("profile").apply()
    }

    fun forgetServer() {
        p.edit().remove("server").remove("anchors").apply()
        signOutLocal()
    }
}
