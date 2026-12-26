package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Locale

/** `POST /pair`'s answer: show [url] as a QR code, with [code], and wait on `/ws` with [pairingToken]. */
@Serializable
data class PairStart(val code: String, val url: String, val expiresAt: String, val pairingToken: String) {
    val expires: Instant?
        get() = try {
            Instant.parse(expiresAt)
        } catch (e: DateTimeParseException) {
            null
        }
}

/** A league this season in which the device's Yahoo account has a team (`GET /leagues`). */
@Serializable
data class LeagueInfo(
    val leagueId: String,
    val name: String,
    val season: String = "",
    /** Such as "½-PPR Superflex". */
    val scoring: String = "",
    val myTeamId: String,
)

/**
 * `GET /device/sleeper`: the Sleeper username this TV's Sleeper leagues come from. [source] is
 * `device` (set from the TV or the phone), `bridge` (the bridge's `SLEEPER_USERNAME`) or
 * `none` (no username, so no Sleeper leagues).
 */
@Serializable
data class SleeperAccount(val username: String? = null, val source: String = "none") {
    /** The TV set its own, so it can go back to the bridge's. */
    val own: Boolean get() = source == "device"

    /** "dtrue", "dtrue (the bridge's)" or "Not set". */
    val label: String
        get() = when {
            username.isNullOrBlank() -> "Not set"
            own -> "$username"
            else -> "$username (the bridge's)"
        }
}

/** A request to the bridge that failed: its HTTP status, and the bridge's `{error, message}` when it sent one. */
class BridgeHttpException(val status: Int, val code: String?, message: String) : Exception(message) {
    /** The bridge doesn't know this TV: pair again. */
    val unpaired: Boolean get() = status == 401 || code == "yahoo_reauth_required"
}

/** The bridge's HTTP side (docs/bridge-api.md): addresses, and what goes in and comes out. */
object BridgeHttp {
    /**
     * The bridge's address as typed, such as "192.168.1.20:8787" or
     * "https://bridge.example.ts.net": http is assumed when no scheme is given.
     * Null when it isn't an http or https address.
     */
    fun address(text: String): HttpUrl? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(trimmed)) trimmed else "http://$trimmed"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        return url.newBuilder().query(null).fragment(null).build()
    }

    /** [path] under the bridge's address: `/pair`, `/ws`. Works for a bridge behind a path too. */
    fun endpoint(bridge: HttpUrl, path: String): HttpUrl = bridge.newBuilder().addPathSegments(path).build()

    /** What to show for the address: no trailing slash. */
    fun display(bridge: HttpUrl): String = bridge.toString().removeSuffix("/")

    /** "ABCD-EFGH": a pairing code is easier to read and type in halves. */
    fun spacedCode(code: String): String {
        val upper = code.uppercase(Locale.US)
        return if (upper.length == 8) upper.substring(0, 4) + "-" + upper.substring(4) else upper
    }

    fun pairStart(body: String): PairStart = BridgeProtocol.json.decodeFromString(PairStart.serializer(), body)

    fun leagues(body: String): List<LeagueInfo> =
        BridgeProtocol.json.decodeFromString(ListSerializer(LeagueInfo.serializer()), body)

    /** Where the TV reads and sets its Sleeper username. */
    const val SLEEPER_PATH = "device/sleeper"

    fun sleeperAccount(body: String): SleeperAccount =
        BridgeProtocol.json.decodeFromString(SleeperAccount.serializer(), body)

    /** `PUT /device/sleeper`'s body. */
    fun sleeperUsername(username: String): String = buildJsonObject { put("username", username.trim()) }.toString()

    private val sleeperName = Regex("^[A-Za-z0-9_.-]{1,64}$")

    /**
     * Why [typed] can't be a Sleeper username, as the bridge would say, so the TV can say so
     * before asking; null when it can be. Empty means "use the bridge's", and is fine.
     */
    fun sleeperUsernameProblem(typed: String): String? {
        val name = typed.trim()
        if (name.isEmpty() || sleeperName.matches(name)) return null
        return if (name.length > 64) {
            "A Sleeper username is at most 64 characters."
        } else {
            "A Sleeper username has only letters, digits and underscores."
        }
    }

    /** `PUT /device/settings`'s body, keeping the sources the bridge has. */
    fun follow(leagueId: String, teamId: String): String = buildJsonObject {
        put("leagueId", leagueId)
        put("teamId", teamId)
    }.toString()

    /** `POST /device/teams`'s body: one more team to follow (HANDOFF 4.10). */
    fun addTeam(leagueId: String, teamId: String): String = follow(leagueId, teamId)

    /** `DELETE /device/teams/:teamKey`'s path. Team keys have no slashes; the URL builder escapes the rest. */
    fun teamPath(teamKey: String): String = "device/teams/" + teamKey.replace("/", "")

    /**
     * A failed answer as an exception, worded by the bridge when it said why. A 502 to 504 without the bridge's
     * words is Tailscale's, in front of a bridge that's down: it counts as no answer (status 0), so the
     * bridge's other address gets its turn and the words say what's wrong.
     */
    fun failure(status: Int, body: String?): BridgeHttpException {
        val answer = try {
            body?.let { BridgeProtocol.json.parseToJsonElement(it) as? JsonObject }
        } catch (e: SerializationException) {
            null
        }
        val code = (answer?.get("error") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val message = (answer?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }
        if (status in 502..504 && code == null && message == null) return BridgeHttpException(0, null, BridgeTrouble.NOT_RUNNING)
        return BridgeHttpException(status, code, message ?: fallback(status))
    }

    private fun fallback(status: Int): String = when (status) {
        401 -> "The bridge doesn't know this TV. Pair it again."
        404 -> "That address answers, but it isn't a Couchside bridge."
        in 500..599 -> "The bridge had a problem (HTTP $status). Try again soon."
        else -> "The bridge said no (HTTP $status)."
    }
}
