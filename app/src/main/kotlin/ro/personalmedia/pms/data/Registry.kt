package ro.personalmedia.pms.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Plain key/value storage (SharedPreferences on a device, a map in tests). */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
    fun keys(): Set<String>
}

class MemoryKeyValue : KeyValue {
    private val m = linkedMapOf<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    override fun keys() = m.keys.toSet()
}

/** Seals secrets with platform-backed storage (Android Keystore on a device). */
interface Sealer {
    fun seal(plain: String): String
    fun open(sealed: String): String?
}

object NoSealer : Sealer {
    override fun seal(plain: String) = "plain:$plain"
    override fun open(sealed: String) = sealed.removePrefix("plain:")
}

/**
 * One independent server this app is signed in to (or was). The key is the server's own instance id; an address is only where it
 * currently answers. Nothing here is shared between entries: not the account, not the trust anchors, not the credentials.
 */
@Serializable
data class ServerEntry(
    val instanceId: String,
    val baseUrl: String,
    val serverName: String,
    val alias: String? = null,
    val accountId: Long? = null,
    val accountEmail: String? = null,
    val displayName: String? = null,
    val avatar: String? = null,
    val role: String? = null,
    /** DER certificates (Base64) the person trusted for this server only. */
    val anchors: Set<String> = emptySet(),
    val addedAtMs: Long = 0,
) {
    val label: String get() = alias?.takeIf { it.isNotBlank() } ?: serverName.ifBlank { baseUrl }
}

/** The renewable credential of one device on one server. Never stored in the clear. */
@Serializable
data class Secrets(
    val access: String,
    val accessExpiresAtMs: Long? = null,
    val refresh: String? = null,
    val deviceId: Long? = null,
    val scope: String = "full",
)

/** A sign-out the person asked for on a server that could not be reached; retried until the server confirms or refuses. */
@Serializable
data class PendingRevocation(val instanceId: String, val baseUrl: String, val label: String, val anchors: Set<String>, val sealedSecrets: String)

/**
 * The persistent list of servers and the single active one. Every server's data is addressed by its instance id; removing an entry
 * removes everything stored under it. Credentials are sealed with [sealer].
 */
class ServerRegistry(private val kv: KeyValue, private val sealer: Sealer = NoSealer, private val clock: () -> Long = System::currentTimeMillis) {
    private val entriesSer = ListSerializer(ServerEntry.serializer())
    private val pendingSer = ListSerializer(PendingRevocation.serializer())

    fun entries(): List<ServerEntry> = kv.get(K_ENTRIES)?.let { runCatching { PmsJson.decodeFromString(entriesSer, it) }.getOrNull() } ?: emptyList()

    private fun write(list: List<ServerEntry>) = kv.put(K_ENTRIES, PmsJson.encodeToString(entriesSer, list))

    fun entry(id: String): ServerEntry? = entries().firstOrNull { it.instanceId == id }

    var activeId: String?
        get() = kv.get(K_ACTIVE)?.takeIf { id -> entries().any { it.instanceId == id } }
        set(v) = kv.put(K_ACTIVE, v)

    val active: ServerEntry? get() = activeId?.let(::entry)

    /** Adds or updates by instance id. Never merges two instance ids, even at one address. */
    fun upsert(e: ServerEntry) {
        val list = entries()
        val i = list.indexOfFirst { it.instanceId == e.instanceId }
        write(if (i >= 0) list.toMutableList().also { it[i] = e.copy(addedAtMs = list[i].addedAtMs) } else list + e.copy(addedAtMs = if (e.addedAtMs == 0L) clock() else e.addedAtMs))
    }

    fun rename(id: String, alias: String?) = entry(id)?.let { upsert(it.copy(alias = alias?.trim()?.takeIf(String::isNotEmpty))) }

    fun secrets(id: String): Secrets? = kv.get(K_SECRET + id)?.let { sealer.open(it) }?.let { runCatching { PmsJson.decodeFromString(Secrets.serializer(), it) }.getOrNull() }

    fun saveSecrets(id: String, s: Secrets) = kv.put(K_SECRET + id, sealer.seal(PmsJson.encodeToString(Secrets.serializer(), s)))

    /** Forgets the credential only: the entry stays so the person can sign in again. */
    fun signOutLocal(id: String) {
        kv.put(K_SECRET + id, null)
        entry(id)?.let { upsert(it.copy(accountId = null, accountEmail = null, displayName = null, avatar = null, role = null)) }
    }

    /** Removes the entry and every key stored under its id. Other servers are untouched. */
    fun remove(id: String) {
        write(entries().filterNot { it.instanceId == id })
        kv.keys().filter { it.endsWith(":$id") || it == K_SECRET + id }.forEach { kv.put(it, null) }
        if (kv.get(K_ACTIVE) == id) kv.put(K_ACTIVE, null)
    }

    fun scoped(id: String, name: String): String? = kv.get("$name:$id")
    fun putScoped(id: String, name: String, value: String?) = kv.put("$name:$id", value)

    // ---- Remote revocations that could not be delivered ----

    fun pending(): List<PendingRevocation> = kv.get(K_PENDING)?.let { runCatching { PmsJson.decodeFromString(pendingSer, it) }.getOrNull() } ?: emptyList()

    fun queueRevocation(e: ServerEntry, s: Secrets) {
        val item = PendingRevocation(e.instanceId, e.baseUrl, e.label, e.anchors, sealer.seal(PmsJson.encodeToString(Secrets.serializer(), s)))
        kv.put(K_PENDING, PmsJson.encodeToString(pendingSer, pending().filterNot { it.instanceId == e.instanceId } + item))
    }

    fun revealPending(p: PendingRevocation): Secrets? = sealer.open(p.sealedSecrets)?.let { runCatching { PmsJson.decodeFromString(Secrets.serializer(), it) }.getOrNull() }

    fun clearPending(instanceId: String) = kv.put(K_PENDING, PmsJson.encodeToString(pendingSer, pending().filterNot { it.instanceId == instanceId }))

    companion object {
        const val K_ENTRIES = "registry.entries"
        const val K_ACTIVE = "registry.active"
        const val K_PENDING = "registry.pending"
        const val K_SECRET = "secret:"
    }
}

/**
 * What to do with state written by the profile-era app. A device token of a server that publishes no instance id cannot be tied to a
 * verified server and account, so it is never carried over: the person signs in again. The address is kept only as a suggestion.
 */
object LegacyMigration {
    private val OLD_KEYS = listOf("token", "scope", "device_name", "account", "profile", "anchors", "server")

    data class Result(val suggestedAddress: String?, val discardedToken: Boolean)

    /** Reads the old keys, removes every one of them and returns what may be shown to the person. Safe to run twice. */
    fun run(old: KeyValue, registry: ServerRegistry): Result {
        val address = old.get("server")
        val hadToken = old.get("token") != null
        if (registry.entries().isNotEmpty()) { OLD_KEYS.forEach { old.put(it, null) }; return Result(null, hadToken) }
        OLD_KEYS.forEach { old.put(it, null) }
        if (address != null) old.put("suggested_address", address)
        return Result(address, hadToken)
    }
}
