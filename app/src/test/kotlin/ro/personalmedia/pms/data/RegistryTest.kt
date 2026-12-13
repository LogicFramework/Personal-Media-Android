package ro.personalmedia.pms.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryTest {
    private val kv = MemoryKeyValue()
    private fun registry(k: KeyValue = kv) = ServerRegistry(k, NoSealer, clock = { 42 })

    private fun mk(id: String, url: String = "https://$id.example/", email: String? = "same@person.test", account: Long? = 1) =
        ServerEntry(instanceId = id, baseUrl = url, serverName = "Server $id", accountId = account, accountEmail = email)

    @Test fun `the same email on two servers is two independent accounts`() {
        val r = registry()
        r.upsert(mk("A", account = 1)); r.upsert(mk("B", account = 1))   // same email, overlapping numeric account id
        r.saveSecrets("A", Secrets("tokA", refresh = "rA")); r.saveSecrets("B", Secrets("tokB", refresh = "rB"))
        assertEquals("tokA", r.secrets("A")!!.access); assertEquals("tokB", r.secrets("B")!!.access)
        r.signOutLocal("A")
        assertNull(r.secrets("A")); assertEquals("B keeps its own session", "tokB", r.secrets("B")!!.access)
        assertNull(r.entry("A")!!.accountEmail); assertEquals("same@person.test", r.entry("B")!!.accountEmail)
    }

    @Test fun `removing one server removes only what is stored under it`() {
        val r = registry()
        r.upsert(mk("A")); r.upsert(mk("B"))
        r.saveSecrets("A", Secrets("a")); r.saveSecrets("B", Secrets("b"))
        r.putScoped("A", "search", "x"); r.putScoped("B", "search", "y")
        r.activeId = "A"
        r.remove("A")
        assertEquals(listOf("B"), r.entries().map { it.instanceId })
        assertNull(r.secrets("A")); assertNull(r.scoped("A", "search")); assertNull(r.activeId)
        assertEquals("y", r.scoped("B", "search")); assertEquals("b", r.secrets("B")!!.access)
    }

    @Test fun `a server reinstalled at the same address is a separate entry, never merged`() {
        val r = registry()
        r.upsert(mk("OLD", url = "https://media.example/")); r.upsert(mk("NEW", url = "https://media.example/"))
        assertEquals(2, r.entries().size)
        r.saveSecrets("OLD", Secrets("old"))
        assertNull("the new identity has no credential of its own", r.secrets("NEW"))
    }

    @Test fun `credentials are sealed and the plain value never sits in the entry list`() {
        val r = ServerRegistry(kv, object : Sealer { override fun seal(plain: String) = "S(" + plain.reversed() + ")"; override fun open(sealed: String) = sealed.removePrefix("S(").removeSuffix(")").reversed() })
        r.upsert(mk("A")); r.saveSecrets("A", Secrets("topsecret", refresh = "refreshsecret"))
        kv.keys().forEach { k -> assertFalse("$k leaks", (kv.get(k) ?: "").contains("topsecret") || (kv.get(k) ?: "").contains("refreshsecret")) }
        assertEquals("topsecret", r.secrets("A")!!.access)
    }

    @Test fun `state survives a restart`() {
        registry().apply { upsert(mk("A")); upsert(mk("B")); activeId = "B"; saveSecrets("B", Secrets("b", refresh = "r")); rename("B", " Living room ") }
        val again = registry()
        assertEquals("B", again.activeId); assertEquals("Living room", again.active!!.label)
        assertEquals("r", again.secrets("B")!!.refresh)
    }

    @Test fun `an unreadable secret is treated as signed out rather than crashing`() {
        val r = registry(); r.upsert(mk("A")); kv.put("secret:A", "garbage")
        assertNull(r.secrets("A"))
    }

    @Test fun `the active id must belong to an existing entry`() {
        val r = registry(); r.activeId = "ghost"; assertNull(r.activeId)
    }

    @Test fun `a revocation that could not be delivered is queued then settled`() {
        val r = registry(); val e = mk("A"); r.upsert(e)
        r.queueRevocation(e, Secrets("a", refresh = "r"))
        assertEquals(1, r.pending().size)
        assertEquals("r", r.revealPending(r.pending().single())!!.refresh)
        r.remove("A")
        assertEquals("removing the entry does not drop the pending revocation", 1, r.pending().size)
        r.clearPending("A"); assertTrue(r.pending().isEmpty())
    }

    // ---- migration from the profile-era app ----

    @Test fun `old token and profile are discarded, only the address survives as a suggestion`() {
        val old = MemoryKeyValue().apply { put("server", "https://nas.local:8091/"); put("token", "sealed-token"); put("profile", "7"); put("account", "ana"); put("scope", "view") }
        val r = registry(old)
        val res = LegacyMigration.run(old, r)
        assertEquals("https://nas.local:8091/", res.suggestedAddress); assertTrue(res.discardedToken)
        assertNull(old.get("token")); assertNull(old.get("profile")); assertNull(old.get("account")); assertNull(old.get("server"))
        assertEquals("https://nas.local:8091/", old.get("suggested_address"))
        assertTrue("no entry is invented without a verified instance id", r.entries().isEmpty())
    }

    @Test fun `migration is safe to run twice`() {
        val old = MemoryKeyValue().apply { put("server", "https://nas.local/"); put("token", "t") }
        val r = registry(old)
        LegacyMigration.run(old, r); LegacyMigration.run(old, r)
        assertEquals("https://nas.local/", old.get("suggested_address"))
    }

    @Test fun `migration never touches an existing registry`() {
        val k = MemoryKeyValue(); val r = ServerRegistry(k, NoSealer); r.upsert(mk("A")); r.saveSecrets("A", Secrets("a"))
        k.put("token", "old")
        LegacyMigration.run(k, r)
        assertNotNull(r.secrets("A")); assertNull(k.get("token")); assertNull(k.get("suggested_address"))
    }

    // ---- invitation links ----

    @Test fun `invitation links yield server and token`() {
        val t = "AbCdEf0123456789_-xyZ"
        assertEquals(t, InvitationLink.parse("https://media.example.com/invite/$t")!!.token)
        assertEquals("https://media.example.com/", InvitationLink.parse("https://media.example.com/invite/$t")!!.base.toString())
        assertEquals("https://h.example/pms/", InvitationLink.parse("https://h.example/pms/invite/$t?utm=1")!!.base.toString())
        assertNull(InvitationLink.parse(t)!!.base); assertEquals(t, InvitationLink.parse(" $t ")!!.token)
    }

    @Test fun `things that are not invitations are refused`() {
        listOf("", "hello", "ftp://x.example/invite/AbCdEf0123456789_-xyZ", "https://x.example/other/path", "https://x.example/invite/short").forEach { assertNull(it, InvitationLink.parse(it)) }
    }
}
