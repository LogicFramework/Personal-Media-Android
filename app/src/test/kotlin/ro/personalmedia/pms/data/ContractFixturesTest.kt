package ro.personalmedia.pms.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The server's own examples and schemas (`app/src/test/resources/contract/mobile-v2`, a verbatim copy of the server repository's
 * `docs/contracts/mobile-v2`) are decoded with the app's models. A field the server adds, renames or retypes makes this fail here,
 * so the two sides cannot drift apart unnoticed. The models are decoded STRICTLY: an example field the app does not model is a failure.
 */
class ContractFixturesTest {
    private val strict = Json { ignoreUnknownKeys = false; explicitNulls = false }
    private val lenient = Json { ignoreUnknownKeys = true }
    private val root = "/contract/mobile-v2"

    private fun text(path: String): String =
        checkNotNull(javaClass.getResourceAsStream("$root/$path")) { "missing fixture $path" }.bufferedReader().readText()

    private val index: JsonObject = lenient.parseToJsonElement(text("index.json")).jsonObject
    private val entries: List<JsonObject> = index["examples"]!!.jsonArray.map { it.jsonObject }

    /** Schema file -> the model the app reads it with. `null`: the app has no use for that shape (a browser's cookie session). */
    private val models: Map<String, KSerializer<*>?> = mapOf(
        "server-info.json" to ServerInfo.serializer(),
        "invitation-preview.json" to InvitationAnswer.serializer(),
        "code-challenge.json" to CodeChallenge.serializer(),
        "credentials.json" to SessionGrant.serializer(),
        "browser-session.json" to null,
        "native-start.json" to NativeStart.serializer(),
        "native-pending.json" to NativePending.serializer(),
        "native-token.json" to NativeToken.serializer(),
        "me.json" to Me.serializer(),
        "permissions.json" to Permissions.serializer(),
        "refresh-result.json" to RefreshResult.serializer(),
        "sessions.json" to SessionList.serializer(),
        "revoked-count.json" to RevokedCount.serializer(),
        "problem.json" to Problem.serializer(),
    )

    /** Properties the server declares for browsers that an app never reads (the CSRF token of a cookie session). Listed, not forgotten. */
    private val browserOnly = setOf("csrf_token")

    private fun example(name: String): JsonObject = lenient.parseToJsonElement(text("examples/$name.json")).jsonObject
    private fun body(name: String): String = example(name)["response"]!!.jsonObject["body"].toString()

    @Test fun `the index lists exactly the example files and each names a known schema`() {
        val names = entries.map { it["name"]!!.jsonPrimitive.content }
        assertTrue("the server publishes examples", names.size > 30)
        assertEquals(names.size, names.toSet().size)
        names.forEach { example(it) }  // a listed file must exist
        entries.forEach { e ->
            val schema = e["schema"]!!.jsonPrimitive.content.substringAfterLast('/')
            assertTrue("no model decision for $schema", schema in models)
        }
    }

    @Test fun `every example answer decodes with the app's model without an unknown field`() {
        for (e in entries) {
            val name = e["name"]!!.jsonPrimitive.content
            val schema = e["schema"]!!.jsonPrimitive.content.substringAfterLast('/')
            val model = models[schema] ?: continue
            @Suppress("UNCHECKED_CAST")
            strict.decodeFromString(model as KSerializer<Any>, body(name))
        }
    }

    @Test fun `the example files agree with the index on method, path and status`() {
        for (e in entries) {
            val ex = example(e["name"]!!.jsonPrimitive.content)
            assertEquals(e["method"]!!.jsonPrimitive.content, ex["request"]!!.jsonObject["method"]!!.jsonPrimitive.content)
            assertEquals(e["path"]!!.jsonPrimitive.content, ex["request"]!!.jsonObject["path"]!!.jsonPrimitive.content)
            assertEquals(e["status"]!!.jsonPrimitive.content, ex["response"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `every property a schema declares at its top level is known to the model`() {
        for ((schema, model) in models) {
            if (model == null) continue
            val s = lenient.parseToJsonElement(text("schemas/$schema")).jsonObject
            val declared = s["properties"]?.jsonObject?.keys ?: continue  // a schema that is only a $ref: covered by the example check
            val known = (0 until model.descriptor.elementsCount).map { model.descriptor.getElementName(it) }.toSet() + browserOnly
            assertTrue("$schema declares ${declared - known} that the app ignores", known.containsAll(declared))
        }
    }

    @Test fun `credentials carry the pieces an app needs and no browser cookie or csrf token`() {
        val g = strict.decodeFromString(SessionGrant.serializer(), body("code-verify-app"))
        assertEquals("pms_at_EXAMPLE_ACCESS_TOKEN", g.bearer)
        assertEquals("pms_rt_EXAMPLE_REFRESH_TOKEN", g.refreshToken)
        assertEquals(3600, g.expiresIn)
        assertEquals("member", g.account.role)
        assertEquals("active", g.account.membership.state)
        assertEquals("Alex", g.identity!!.displayName)
        assertEquals("full", g.device.scope)
        assertFalse(body("code-verify-app").contains("csrf"))
    }

    @Test fun `server info of a plain server and of one that requires a challenge`() {
        val plain = strict.decodeFromString(ServerInfo.serializer(), body("server-info"))
        assertTrue(plain.supported); assertFalse(plain.captchaRequired); assertTrue(plain.emailCode); assertTrue(plain.adminPassword); assertTrue(plain.nativeSignIn)
        assertEquals("Living room", plain.serverName)
        assertEquals(6, plain.login.codeLength); assertEquals(900, plain.login.codeTtlSeconds); assertEquals(60, plain.login.resendAfterSeconds)
        val captcha = strict.decodeFromString(ServerInfo.serializer(), body("server-info-captcha"))
        assertTrue(captcha.captchaRequired); assertEquals("recaptcha_v2", captcha.captcha!!.provider)
    }

    @Test fun `a server of revision 1 has no contract revision and is refused as too old`() {
        val old = PmsJson.decodeFromString(ServerInfo.serializer(), """{"product":"pms","api":1}""")
        assertFalse(old.supported)
        val noId = PmsJson.decodeFromString(ServerInfo.serializer(), """{"product":"pms","api":1,"contract_revision":2}""")
        assertFalse("an instance id is part of revision 2", noId.supported)
    }

    @Test fun `problem documents keep the code, the guesses left and the supported revisions`() {
        val bad = strict.decodeFromString(Problem.serializer(), body("code-verify-invalid"))
        assertEquals("invalid_code", bad.code); assertEquals(4, bad.attemptsLeft)
        assertEquals(listOf(1, 2), strict.decodeFromString(Problem.serializer(), body("unsupported-contract")).supported)
        assertEquals(2, strict.decodeFromString(Problem.serializer(), body("stream-limit")).limit)
    }

    @Test fun `no error code the sign-in reacts to is missing from the server's examples`() {
        val codes = entries.map { example(it["name"]!!.jsonPrimitive.content)["response"]!!.jsonObject["body"]!!.jsonObject["code"]?.jsonPrimitive?.content }.filterNotNull().toSet()
        listOf(
            ContractV2.Errors.CAPTCHA_REQUIRED, ContractV2.Errors.CAPTCHA_FAILED, ContractV2.Errors.MAIL_NOT_CONFIGURED, ContractV2.Errors.INVALID_CODE,
            ContractV2.Errors.TRANSACTION_EXPIRED, ContractV2.Errors.TOO_MANY_ATTEMPTS, ContractV2.Errors.PASSWORD_NOT_ALLOWED, ContractV2.Errors.ACCOUNT_SUSPENDED,
            ContractV2.Errors.INVITATION_NOT_FOUND, ContractV2.Errors.REFRESH_CONFLICT, ContractV2.Errors.REFRESH_REUSE, ContractV2.Errors.INVALID_REFRESH,
            ContractV2.Errors.PKCE_MISMATCH, ContractV2.Errors.ACCESS_DENIED, ContractV2.Errors.EXPIRED, ContractV2.Errors.UNSUPPORTED_CONTRACT, ContractV2.Errors.STREAM_LIMIT,
        ).forEach { assertTrue("$it is not in the server's examples any more", it in codes) }
    }

}
