package ro.personalmedia.pms.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Client side of the mobile contract, revision 2. The owner of the contract is the server repository:
 * `docs/mobile-contract-v2.md` and `docs/contracts/mobile-v2/` (schemas, examples, index.json) in
 * https://github.com/LogicFramework/Personal-Media-Server. Nothing in this file is the app's own proposal; a change here follows a change there.
 * `ContractFixturesTest` decodes every server example with these models, so the two sides cannot drift apart unnoticed.
 */
object ContractV2 {
    const val REVISION = 2
    const val HEADER = "X-PMS-Contract"

    object Paths {
        const val SERVER = "/api/v1/server"
        const val ME = "/api/v1/me"
        const val PERMISSIONS = "/api/v1/me/permissions"
        const val CODE_START = "/api/v1/auth/code/start"
        const val CODE_RESEND = "/api/v1/auth/code/resend"
        const val CODE_VERIFY = "/api/v1/auth/code/verify"
        const val PASSWORD = "/api/v1/auth/password"
        const val REFRESH = "/api/v1/auth/refresh"
        const val LOGOUT = "/api/v1/auth/logout"
        const val NATIVE_START = "/api/v1/auth/native/start"
        const val NATIVE_TOKEN = "/api/v1/auth/native/token"
        fun invitation(token: String) = "/api/v1/invitations/$token"
        const val SESSIONS = "/api/v1/sessions"
        const val REVOKE_OTHERS = "/api/v1/sessions/revoke-others"
        fun session(id: String) = "/api/v1/sessions/$id"
        // Television pairing is unchanged from revision 1: POST /api/v1/devices/pair and POST /api/v1/devices/pair/token.
    }

    /** `capabilities[]` of `GET /api/v1/server`. */
    object Capability {
        const val EMAIL_CODE_LOGIN = "email_code_login"
        const val INVITATIONS = "invitations"
        const val REFRESH = "refresh_credentials"
        const val NATIVE_AUTHORIZATION = "native_authorization"
        const val TV_PAIRING = "tv_pairing"
        const val EFFECTIVE_PERMISSIONS = "effective_permissions"
        const val SESSIONS = "sessions"
    }

    /** Values of `login.member[]` and `login.admin[]`. */
    object Method {
        const val EMAIL_CODE = "email_code"
        const val PASSWORD = "password"
    }

    /** `code` values of the server's problem documents that the client reacts to (contract section 9, plus those of revision 1 it already used). */
    object Errors {
        const val CAPTCHA_REQUIRED = "captcha_required"
        const val CAPTCHA_FAILED = "captcha_failed"
        const val CAPTCHA_UNAVAILABLE = "captcha_unavailable"
        const val MAIL_NOT_CONFIGURED = "mail_not_configured"
        const val INVALID_CODE = "invalid_code"
        const val TRANSACTION_EXPIRED = "transaction_expired"
        const val TOO_MANY_ATTEMPTS = "too_many_attempts"
        const val PASSWORD_NOT_ALLOWED = "password_not_allowed"
        const val INVALID_CREDENTIALS = "invalid_credentials"
        const val ACCOUNT_SUSPENDED = "account_suspended"
        const val ACCESS_EXPIRED = "access_expired"
        const val INVITATION_NOT_FOUND = "invitation_not_found"
        const val REFRESH_CONFLICT = "refresh_conflict"
        const val REFRESH_REUSE = "refresh_reuse_detected"
        const val INVALID_REFRESH = "invalid_refresh_token"
        const val PKCE_MISMATCH = "pkce_mismatch"
        const val ACCESS_DENIED = "access_denied"
        const val EXPIRED = "expired"
        const val UNSUPPORTED_CONTRACT = "unsupported_contract"
        const val DEVICE_LIMIT = "device_limit_reached"
        const val PAIRING_CODE_INVALID = "pairing_code_invalid"
        const val STREAM_LIMIT = "stream_limit_reached"
        const val QUALITY_NOT_ALLOWED = "quality_not_allowed"
        const val TRANSCODING_NOT_ALLOWED = "transcoding_not_allowed"
        const val DOWNLOAD_NOT_ALLOWED = "download_not_allowed"

        /** Not a server code: the person pasted something that is not an invitation (decided on the device, nothing was sent). */
        const val INVITATION_UNREADABLE = "invitation_unreadable"
        /** Not a server code: the address answers with another instance id than the one the sign-in was started for. */
        const val INSTANCE_CHANGED = "instance_changed"
        /** Not a server code: `native/token` answered with a `state` that is not the one this attempt sent. */
        const val STATE_MISMATCH = "state_mismatch"
    }
}

/** `captcha` of `GET /api/v1/server`; the whole object is null when the administrator configured none. */
@Serializable
data class CaptchaInfo(
    val provider: String = "",
    val required: Boolean = false,
    @SerialName("site_key") val siteKey: String = "",
)

@Serializable
data class LoginInfo(
    val member: List<String> = emptyList(),
    val admin: List<String> = emptyList(),
    @SerialName("code_length") val codeLength: Int = 6,
    @SerialName("code_ttl_seconds") val codeTtlSeconds: Int = 900,
    @SerialName("resend_after_seconds") val resendAfterSeconds: Int = 60,
)

/** `GET /api/v1/server` (anonymous). Flat, as the server sends it; there is no nested marker object. */
@Serializable
data class ServerInfo(
    val product: String = "",
    val api: Int = 0,
    @SerialName("contract_revision") val contractRevision: Int = 0,
    @SerialName("api_revisions") val apiRevisions: List<Int> = emptyList(),
    val capabilities: List<String> = emptyList(),
    @SerialName("instance_id") val instanceId: String = "",
    @SerialName("server_name") val serverName: String = "",
    val login: LoginInfo = LoginInfo(),
    val captcha: CaptchaInfo? = null,
    @SerialName("mail_configured") val mailConfigured: Boolean = false,
) {
    /** A server of revision 1 has no `contract_revision`: it is too old, and members never fall back to a password there. */
    val supported: Boolean get() = contractRevision >= ContractV2.REVISION && instanceId.isNotBlank()
    fun can(capability: String) = capability in capabilities
    /** The server requires a challenge that cannot run natively: sign-in goes through the external browser. */
    val captchaRequired: Boolean get() = captcha?.required == true
    val emailCode: Boolean get() = ContractV2.Method.EMAIL_CODE in login.member && can(ContractV2.Capability.EMAIL_CODE_LOGIN)
    val adminPassword: Boolean get() = ContractV2.Method.PASSWORD in login.admin
    val nativeSignIn: Boolean get() = can(ContractV2.Capability.NATIVE_AUTHORIZATION)
}

/** What the person typed at start, and the device the server should record. `kind` is `app` for this client. */
@Serializable data class ClientInfo(val kind: String = "app", val name: String? = null, val platform: String? = null)

/** 202 of `auth/code/start` and `auth/code/resend`. The same answer for every well-formed email. */
@Serializable
data class CodeChallenge(
    @SerialName("transaction_id") val transactionId: String,
    val method: String = "email_code",
    @SerialName("code_length") val codeLength: Int = 6,
    @SerialName("expires_in") val expiresIn: Int = 900,
    @SerialName("resend_after") val resendAfter: Int = 60,
    @SerialName("attempts_left") val attemptsLeft: Int = 5,
)

/** 201 of `auth/native/start`. */
@Serializable
data class NativeStart(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("authorization_url") val authorizationUrl: String,
    @SerialName("expires_in") val expiresIn: Int = 600,
    val interval: Int = 5,
    val state: String = "",
)

/** 200 of `auth/native/token`: given once. `state` must equal the app's own. */
@Serializable data class NativeToken(val state: String = "", val credentials: SessionGrant)

/** The app's answer to one poll of `auth/native/token`. */
sealed interface NativePoll {
    data object Pending : NativePoll
    data class Granted(val state: String, val credentials: SessionGrant) : NativePoll
}

@Serializable data class NativePending(val status: String = "authorization_pending")

/**
 * Credentials of an app: `auth/code/verify` (app), `auth/password`, `native/token`. Television pairing still answers with the
 * revision 1 shape (`token`, no renewal), which this reads as well.
 */
@Serializable
data class SessionGrant(
    @SerialName("access_token") val accessToken: String = "",
    val token: String? = null,
    @SerialName("access_expires_in") val expiresIn: Int? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val account: Account = Account(),
    val identity: Identity? = null,
    val device: Device = Device(),
) {
    val bearer: String get() = accessToken.ifEmpty { token.orEmpty() }
}

/** 200 of `auth/refresh`: the old refresh token is dead the moment this arrives. */
@Serializable
data class RefreshResult(
    @SerialName("access_token") val accessToken: String,
    @SerialName("access_expires_in") val expiresIn: Int = 3600,
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class InvitationPreview(
    val kind: String = "email",
    @SerialName("server_name") val serverName: String? = null,
    @SerialName("email_hint") val emailHint: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("grants_summary") val grantsSummary: List<String> = emptyList(),
)

@Serializable data class InvitationAnswer(val invitation: InvitationPreview)

/** One row of `GET /api/v1/sessions`. The id is text (`d3` for a device, `w7` for a browser). */
@Serializable
data class SessionRow(
    val id: String,
    val kind: String = "app",
    val name: String = "",
    val platform: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    val current: Boolean = false,
)

@Serializable data class SessionList(val data: List<SessionRow> = emptyList())

@Serializable data class RevokedCount(val revoked: Int = 0)

// ---- `GET /api/v1/me/permissions` ----

@Serializable
data class AccessSource(
    @SerialName("grant_id") val grantId: Long = 0,
    val label: String = "",
    val scope: String = "",
    @SerialName("scope_id") val scopeId: Long? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class AccessInfo(
    val all: Boolean = false,
    val libraries: List<Long> = emptyList(),
    val titles: List<Long> = emptyList(),
    val collections: List<Long> = emptyList(),
    val sources: List<AccessSource> = emptyList(),
)

@Serializable
data class LimitsInfo(
    @SerialName("max_streams") val maxStreams: Int? = null,
    @SerialName("max_devices") val maxDevices: Int? = null,
    @SerialName("max_height") val maxHeight: Int? = null,
    val transcoding: Boolean = false,
    val download: Boolean = false,
)

/** What the account may do now, with the sources of that access. Deny by default: no active grant, nothing to see. */
@Serializable
data class Permissions(
    val access: AccessInfo = AccessInfo(),
    val limits: LimitsInfo = LimitsInfo(),
    val membership: Membership = Membership(),
)
