package ro.personalmedia.pms.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Client side of the mobile contract, revision 2.
 *
 * PROVISIONAL: the server repository did not contain `docs/mobile-contract-v2.md` or `docs/contracts/mobile-v2/` when this was
 * written (server revision d8c39da). Everything below that is not already in `docs/API.md` is the client's proposal, documented in
 * `docs/CLIENT-CONTRACT-V2.md`, exercised only against the mock server and never against a production server. Paths live in one place
 * ([Paths]) so reconciling with the final contract is a one-file change.
 */
object ContractV2 {
    const val REVISION = 2

    object Paths {
        const val SERVER = "/api/v1/server"
        const val ME = "/api/v1/me"
        const val TRANSACTIONS = "/api/v1/mobile/transactions"
        fun transaction(id: String) = "/api/v1/mobile/transactions/$id"
        const val CODE = "/api/v1/mobile/auth/code"
        const val VERIFY = "/api/v1/mobile/auth/verify"
        const val ADMIN_PASSWORD = "/api/v1/mobile/auth/admin-password"
        const val REFRESH = "/api/v1/mobile/auth/refresh"
        const val LOGOUT = "/api/v1/mobile/auth/logout"
        fun invitation(token: String) = "/api/v1/mobile/invitations/$token"
        const val DEVICES = "/api/v1/mobile/devices"
        fun device(id: Long) = "/api/v1/mobile/devices/$id"
        const val REVOKE_ALL = "/api/v1/mobile/devices/revoke-others"
        // Reused as they are in docs/API.md: POST /api/v1/devices/pair and POST /api/v1/devices/pair/token.
    }

    /** Login method identifiers a server may advertise. */
    object Methods {
        const val EMAIL_CODE = "email_code"
        const val ADMIN_PASSWORD = "admin_password"
        const val ADMIN_EMAIL_CODE = "admin_email_code"
        const val TV_PAIRING = "tv_pairing"
    }

    /** Stable `code` values of problem+json answers the sign-in flow reacts to. */
    object Errors {
        const val CAPTCHA_REQUIRED = "captcha_required"
        const val CODE_INVALID = "code_invalid"
        const val CODE_EXPIRED = "code_expired"
        const val CODE_LOCKED = "code_locked"
        const val RATE_LIMITED = "rate_limited"
        const val RESEND_TOO_SOON = "resend_too_soon"
        const val INVITATION_EXPIRED = "invitation_expired"
        const val INVITATION_USED = "invitation_used"
        const val INVITATION_INVALID = "invitation_invalid"
        const val TRANSACTION_EXPIRED = "transaction_expired"
        const val ACCOUNT_SUSPENDED = "account_suspended"
        const val ACCESS_EXPIRED = "access_expired"
        const val REFRESH_REVOKED = "refresh_revoked"
        const val INVALID_CREDENTIALS = "invalid_credentials"
    }
}

@Serializable data class CaptchaInfo(val provider: String = "recaptcha", val mode: String = "browser")

/** The capability marker on `GET /api/v1/server`. An instance id alone never establishes trust. */
@Serializable
data class MobileMarker(
    val revision: Int = 0,
    @SerialName("instance_id") val instanceId: String = "",
    @SerialName("api_revision") val apiRevision: Int = 0,
    @SerialName("login_methods") val loginMethods: List<String> = emptyList(),
    val captcha: CaptchaInfo? = null,
)

@Serializable
data class TransactionStart(
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("captcha_url") val captchaUrl: String,
    val interval: Int = 3,
    @SerialName("expires_in") val expiresIn: Int = 600,
)

@Serializable data class TransactionStatus(val status: String = "pending")

@Serializable
data class CodeIssued(
    @SerialName("masked_destination") val maskedDestination: String = "",
    @SerialName("expires_in") val expiresIn: Int = 900,
    @SerialName("resend_after") val resendAfter: Int = 60,
)

/** Result of a successful verification, admin password sign-in, renewal or TV approval. */
@Serializable
data class SessionGrant(
    @SerialName("access_token") val accessToken: String = "",
    /** Legacy pairing answers send `token` instead of `access_token`; the same value, no renewal. */
    val token: String? = null,
    @SerialName("expires_in") val expiresIn: Int? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val account: Account = Account(),
    val identity: Identity? = null,
    val device: Device = Device(),
    @SerialName("instance_id") val instanceId: String? = null,
) {
    val bearer: String get() = accessToken.ifEmpty { token.orEmpty() }
}

@Serializable
data class InvitationInfo(
    val kind: String = "named",
    val state: String = "valid",
    @SerialName("server_name") val serverName: String? = null,
    @SerialName("instance_id") val instanceId: String? = null,
    @SerialName("email_hint") val emailHint: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class DeviceRow(
    val id: Long = 0,
    val name: String = "",
    val platform: String = "",
    val scope: String = "full",
    @SerialName("last_active_at") val lastActiveAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val current: Boolean = false,
)

@Serializable data class DeviceList(val data: List<DeviceRow> = emptyList())
