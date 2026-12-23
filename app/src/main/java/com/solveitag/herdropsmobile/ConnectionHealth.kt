package com.solveitag.herdropsmobile

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Fixed, user-facing categories only. Never render raw exceptions, HTTP bodies,
// local paths, provider errors, the pairing key or configuration.
enum class ConnectionFailure(val message: String, val guidance: String) {
    UNREACHABLE("Local forward unavailable.",
        "The phone could not establish a loopback connection. Check the Termius forward and its local port first; then check the desktop listener if needed. Keep the existing pairing."),
    TIMEOUT("Desktop response timed out.",
        "Verify the Termius forward and desktop bridge listener. The bridge may be busy. Retry without creating another bridge or resetting pairing."),
    INTERRUPTED("Desktop connection closed or interrupted.",
        "If Termius reports connected, check the desktop bridge listener over SSH. A connected SSH session is not proof that the bridge is running. Keep the existing pairing."),
    SNAPSHOT_UNAVAILABLE("Bridge reached; snapshot unavailable.",
        "Check the existing desktop configuration, cache workers and Herdr Core. A new snapshot is required before reviewing requests."),
    INVALID_RESPONSE("Bridge response not recognized.",
        "Check that the selected local port forwards to the supported Engineering Ops bridge. Do not enter a key for an unknown service."),
    TRUST_REJECTED("Trusted device not accepted.",
        "Confirm the local forward reaches your trusted bridge. If the phone was revoked, create a new enrollment code. Automatic retry remains enabled."),
    TRUST_UNAVAILABLE("Trusted-device pairing unavailable.",
        "Check that the current bridge supports trusted-device mode. The app will retry; do not enter a key for an unknown service."),
    PAIRING_EXPIRED("Pairing expired. Connect again using the bridge key.",
        "Confirm the owner-started bridge is running, then open Connection settings and enter its current key. Background monitoring must be enabled again.")
}

class SnapshotConnectionException(val failure: ConnectionFailure) : Exception()

fun snapshotHttpFailure(code: Int): ConnectionFailure =
    if (code == 503) ConnectionFailure.SNAPSHOT_UNAVAILABLE else ConnectionFailure.INVALID_RESPONSE

fun classifySnapshotFailure(e: Exception): ConnectionFailure = when (e) {
    is SnapshotConnectionException -> e.failure
    is TrustRejectedException -> ConnectionFailure.TRUST_REJECTED
    is TrustUnavailableException -> ConnectionFailure.TRUST_UNAVAILABLE
    is PairingException -> ConnectionFailure.PAIRING_EXPIRED
    is PairingIoException -> when (e.kind) {
        PairingIoKind.REFUSED -> ConnectionFailure.UNREACHABLE
        PairingIoKind.TIMEOUT -> ConnectionFailure.TIMEOUT
        PairingIoKind.PROTOCOL -> ConnectionFailure.INVALID_RESPONSE
        else -> ConnectionFailure.INTERRUPTED
    }
    is PairingResponseException -> ConnectionFailure.INVALID_RESPONSE
    is SocketTimeoutException -> ConnectionFailure.TIMEOUT
    is ConnectException, is NoRouteToHostException -> ConnectionFailure.UNREACHABLE
    is IOException -> ConnectionFailure.INTERRUPTED
    else -> ConnectionFailure.INVALID_RESPONSE
}

// Transport errors alone cannot prove whether Termius, SSH or the host
// listener failed. The read-only host check uses only the configured port.
fun desktopListenerCheck(failure: ConnectionFailure?, port: Int): String? =
    if (port in 1024..65535 && failure != null && failure in setOf(ConnectionFailure.UNREACHABLE,
            ConnectionFailure.TIMEOUT, ConnectionFailure.INTERRUPTED))
        "ss -ltn 'sport = :$port'"
    else null

// A failed fetch never reuses an actionable snapshot. Successful polling
// returns to the existing cadence; only consecutive failures back off.
fun snapshotRetryDelayMs(consecutiveFailures: Int): Long = when {
    consecutiveFailures <= 0 -> 10_000L
    consecutiveFailures == 1 -> 5_000L
    consecutiveFailures == 2 -> 10_000L
    consecutiveFailures == 3 -> 20_000L
    else -> 30_000L
}

private fun validInstant(raw: String?): String? =
    raw?.let { runCatching { Instant.parse(it).toString() }.getOrNull() }

private fun newest(previous: String?, next: String?): String? {
    val a = validInstant(previous)
    val b = validInstant(next)
    return when {
        b == null -> a
        a == null -> b
        Instant.parse(b) >= Instant.parse(a) -> b
        else -> a
    }
}

// Session-only observations. A provider cache may have been fetched before
// this phone connected; its validated timestamp is not a new provider read.
// A Core timestamp means the phone successfully received a current roster,
// not the time the Core process started or last changed an agent.
data class SessionHealth(
    val projects: List<String>? = null,
    val bridgeAt: String? = null,
    val linearAt: String? = null,
    val githubAt: String? = null,
    val coreAt: String? = null
) {
    fun observe(snapshot: Snapshot, receivedAt: String): SessionHealth {
        if (snapshot.demo) return SessionHealth(bridgeAt = validInstant(receivedAt))
        val old = if (projects == snapshot.projects) this else SessionHealth()
        val linear = if (snapshot.linear in setOf("Current", "Cached")) validInstant(snapshot.linearAt) else null
        val github = if (snapshot.github in setOf("Current", "Cached")) validInstant(snapshot.githubAt) else null
        return SessionHealth(
            projects = snapshot.projects.toList(),
            bridgeAt = validInstant(receivedAt),
            linearAt = if (snapshot.linear == "Not configured") null else newest(old.linearAt, linear),
            githubAt = if (snapshot.github == "Not configured") null else newest(old.githubAt, github),
            coreAt = if (snapshot.core == "Current") validInstant(receivedAt) else old.coreAt
        )
    }
}

data class SourceHealth(val name: String, val state: String, val lastSuccess: String?, val detail: String?)

fun sourceHealth(data: Snapshot?, history: SessionHealth, verified: Boolean): List<SourceHealth> {
    // Retained statuses on a disconnected phone are last-known only. Do not
    // diagnose a provider outage based on the phone's own transport failure.
    fun state(value: String?): String = when {
        data == null -> "Unknown"
        data.demo -> "Demo"
        !verified && value == "Current" -> "Cached"
        else -> value ?: "Unknown"
    }
    fun hint(source: String, value: String): String? = when {
        !verified || data?.demo != false -> null
        value == "Not configured" -> "Optional integration is not configured."
        value == "Cached" && source != "Herdr Core" -> "Check the existing desktop sync worker and its last successful fetch."
        value == "Unavailable" && source == "Herdr Core" -> "Check Core availability in the bridge runtime (read-only roster)."
        value == "Unavailable" -> "Check the selected desktop integration, its scope and worker/cache status."
        else -> null
    }
    return listOf(
        Triple("Linear", state(data?.linear), history.linearAt),
        Triple("GitHub", state(data?.github), history.githubAt),
        Triple("Herdr Core", state(data?.core), history.coreAt)
    ).map { (name, status, at) -> SourceHealth(name, status, at.takeUnless { status == "Demo" || status == "Not configured" }, hint(name, status)) }
}

fun healthTime(value: String?, zone: ZoneId = ZoneId.systemDefault()): String =
    validInstant(value)?.let {
        DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.getDefault()).withZone(zone).format(Instant.parse(it))
    } ?: "Unknown"
