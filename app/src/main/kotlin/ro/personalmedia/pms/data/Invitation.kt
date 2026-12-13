package ro.personalmedia.pms.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What a pasted invitation yields: a server address (when the link had one) and the single-use token. Never trusted until the server confirms it. */
data class ParsedInvitation(val base: HttpUrl?, val token: String)

object InvitationLink {
    private val tokenShape = Regex("^[A-Za-z0-9_-]{16,128}$")

    /** Accepts `https://host/invite/<token>`, `https://host/prefix/invite/<token>`, or the bare token. Anything else is null. */
    fun parse(input: String): ParsedInvitation? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (tokenShape.matches(s)) return ParsedInvitation(null, s)
        val u = s.toHttpUrlOrNull() ?: return null
        if (u.scheme != "https" && u.scheme != "http") return null
        val seg = u.pathSegments.filter { it.isNotEmpty() }
        val i = seg.indexOfLast { it == "invite" || it == "invitation" || it == "i" }
        val token = seg.getOrNull(i + 1)?.takeIf { i >= 0 && tokenShape.matches(it) } ?: u.queryParameter("token")?.takeIf { tokenShape.matches(it) } ?: return null
        val prefix = if (i > 0) seg.subList(0, i).joinToString("/") + "/" else ""
        val base = u.newBuilder().encodedPath("/$prefix").query(null).fragment(null).build()
        return ParsedInvitation(base, token)
    }
}
