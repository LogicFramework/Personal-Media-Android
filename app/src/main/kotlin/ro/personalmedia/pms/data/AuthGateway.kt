package ro.personalmedia.pms.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Everything the sign-in, renewal and device screens need from one server. The only implementation that talks to a network is
 * [HttpAuthGateway]; UI state machines and tests use this interface so they never depend on a contract that is still moving.
 * There is deliberately no member password method here: members never sign in with a password.
 */
interface AuthGateway {
    suspend fun invitation(token: String): InvitationInfo
    suspend fun startTransaction(challenge: String, state: String, deviceName: String, platform: String): TransactionStart
    suspend fun transactionStatus(id: String, state: String): TransactionStatus
    suspend fun requestCode(transactionId: String, email: String, invitationToken: String?): CodeIssued
    suspend fun verify(transactionId: String, email: String, code: String, verifier: String, invitationToken: String?): SessionGrant
    suspend fun adminPassword(transactionId: String, username: String, password: String, verifier: String): SessionGrant
    suspend fun refresh(refreshToken: String): SessionGrant
    suspend fun logout(refreshToken: String?)
    suspend fun devices(): List<DeviceRow>
    suspend fun revokeDevice(id: Long)
    suspend fun revokeOthers()
}

class HttpAuthGateway(private val api: Api) : AuthGateway {
    private val p = ContractV2.Paths

    override suspend fun invitation(token: String): InvitationInfo = api.get(p.invitation(token))

    override suspend fun startTransaction(challenge: String, state: String, deviceName: String, platform: String): TransactionStart =
        api.send("POST", p.TRANSACTIONS, buildJsonObject {
            put("code_challenge", challenge); put("code_challenge_method", "S256"); put("state", state)
            put("device_name", deviceName); put("platform", platform)
        })

    override suspend fun transactionStatus(id: String, state: String): TransactionStatus =
        api.get(p.transaction(id), mapOf("state" to state))

    override suspend fun requestCode(transactionId: String, email: String, invitationToken: String?): CodeIssued =
        api.send("POST", p.CODE, buildJsonObject {
            put("transaction_id", transactionId); put("email", email)
            if (invitationToken != null) put("invitation", invitationToken)
        })

    override suspend fun verify(transactionId: String, email: String, code: String, verifier: String, invitationToken: String?): SessionGrant =
        api.send("POST", p.VERIFY, buildJsonObject {
            put("transaction_id", transactionId); put("email", email); put("code", code); put("code_verifier", verifier)
            if (invitationToken != null) put("invitation", invitationToken)
        })

    override suspend fun adminPassword(transactionId: String, username: String, password: String, verifier: String): SessionGrant =
        api.send("POST", p.ADMIN_PASSWORD, buildJsonObject {
            put("transaction_id", transactionId); put("username", username); put("password", password); put("code_verifier", verifier)
        })

    override suspend fun refresh(refreshToken: String): SessionGrant =
        api.send("POST", p.REFRESH, buildJsonObject { put("refresh_token", refreshToken) })

    override suspend fun logout(refreshToken: String?) {
        api.raw("POST", p.LOGOUT, if (refreshToken == null) null else buildJsonObject { put("refresh_token", refreshToken) })
    }

    override suspend fun devices(): List<DeviceRow> = api.get<DeviceList>(p.DEVICES).data

    override suspend fun revokeDevice(id: Long) { api.raw("DELETE", p.device(id)) }

    override suspend fun revokeOthers() { api.raw("POST", p.REVOKE_ALL) }
}
