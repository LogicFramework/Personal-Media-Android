package ro.personalmedia.pms.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Everything the sign-in, renewal and session screens need from one server. The only implementation that talks to a network is
 * [HttpAuthGateway]; the sign-in state machine and its tests use this interface. Paths, bodies and answers are those of the server's
 * `docs/mobile-contract-v2.md`. There is deliberately no member password method here: members never sign in with a password.
 */
interface AuthGateway {
    suspend fun serverInfo(): ServerInfo
    suspend fun invitation(token: String): InvitationPreview
    suspend fun codeStart(email: String, invitationToken: String?, client: ClientInfo): CodeChallenge
    suspend fun codeResend(transactionId: String): CodeChallenge
    suspend fun codeVerify(transactionId: String, code: String): SessionGrant
    suspend fun password(username: String, password: String, client: ClientInfo): SessionGrant
    suspend fun nativeStart(name: String, platform: String, state: String, challenge: String): NativeStart
    suspend fun nativePoll(deviceCode: String, verifier: String): NativePoll
    suspend fun refresh(refreshToken: String): RefreshResult
    /** Ends the credential the gateway's client sends. */
    suspend fun logout()
    suspend fun sessions(): List<SessionRow>
    suspend fun revokeSession(id: String)
    suspend fun revokeOthers(): Int
}

class HttpAuthGateway(private val api: Api) : AuthGateway {
    private val p = ContractV2.Paths

    override suspend fun serverInfo(): ServerInfo = api.serverInfo()

    override suspend fun invitation(token: String): InvitationPreview = api.get<InvitationAnswer>(p.invitation(token)).invitation

    override suspend fun codeStart(email: String, invitationToken: String?, client: ClientInfo): CodeChallenge =
        api.send("POST", p.CODE_START, buildJsonObject {
            put("email", email)
            put("purpose", if (invitationToken != null) "invitation" else "login")
            if (invitationToken != null) put("invitation_token", invitationToken)
            putClient(client)
        })

    override suspend fun codeResend(transactionId: String): CodeChallenge =
        api.send("POST", p.CODE_RESEND, buildJsonObject { put("transaction_id", transactionId) })

    /** `code` is sent as text: `"004217"` keeps its leading zeros. */
    override suspend fun codeVerify(transactionId: String, code: String): SessionGrant =
        api.send("POST", p.CODE_VERIFY, buildJsonObject { put("transaction_id", transactionId); put("code", code) })

    override suspend fun password(username: String, password: String, client: ClientInfo): SessionGrant =
        api.send("POST", p.PASSWORD, buildJsonObject { put("username", username); put("password", password); putClient(client) })

    override suspend fun nativeStart(name: String, platform: String, state: String, challenge: String): NativeStart {
        val s = api.send<NativeStart>("POST", p.NATIVE_START, buildJsonObject {
            put("name", name); put("platform", platform); put("state", state)
            put("code_challenge", challenge); put("code_challenge_method", "S256")
        })
        // The browser is opened on an address this device can reach; anything that is not http(s) is refused.
        val url = api.reachable(s.authorizationUrl) ?: throw ApiException(200, Codes.BAD_RESPONSE, "authorization_url")
        return s.copy(authorizationUrl = url.toString())
    }

    /** 202 is "ask again"; 200 carries the credentials once. The verifier travels only here, never with the challenge. */
    override suspend fun nativePoll(deviceCode: String, verifier: String): NativePoll {
        val (status, text) = api.raw("POST", p.NATIVE_TOKEN, buildJsonObject { put("device_code", deviceCode); put("code_verifier", verifier) })
        if (status == 202) return NativePoll.Pending
        val t = api.decode<NativeToken>(text)
        return NativePoll.Granted(t.state, t.credentials)
    }

    override suspend fun refresh(refreshToken: String): RefreshResult =
        api.send("POST", p.REFRESH, buildJsonObject { put("refresh_token", refreshToken) })

    override suspend fun logout() { api.raw("POST", p.LOGOUT) }

    override suspend fun sessions(): List<SessionRow> = api.get<SessionList>(p.SESSIONS).data

    override suspend fun revokeSession(id: String) { api.raw("DELETE", p.session(id)) }

    override suspend fun revokeOthers(): Int = api.send<RevokedCount>("POST", p.REVOKE_OTHERS).revoked

    private fun kotlinx.serialization.json.JsonObjectBuilder.putClient(c: ClientInfo) = putJsonObject("client") {
        put("kind", c.kind)
        c.name?.let { put("name", it) }
        c.platform?.let { put("platform", it) }
    }
}
