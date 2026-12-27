package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.io.IOException
import java.time.ZoneId

class ConnectionHealthTest {
    private val first = "2026-01-01T12:00:00Z"
    private val next = "2026-01-01T12:00:10Z"
    private val oldest = "2026-01-01T11:58:00Z"
    private val live = Snapshot(false, first, listOf("Atlas"), "Current", "Cached", "Current",
        first, oldest, emptyList(), emptyList(), emptyList())

    @Test fun retryDelayIsBoundedAndReturnsToNormalOnSuccess() {
        assertEquals(listOf(10_000L, 5_000L, 10_000L, 20_000L, 30_000L, 30_000L),
            listOf(0, 1, 2, 3, 4, Int.MAX_VALUE).map(::snapshotRetryDelayMs))
    }

    @Test fun fixedFailureLabelsNeverSurfaceRawExceptionText() {
        val secret = "fictional secret not for display"
        assertEquals(ConnectionFailure.UNREACHABLE, classifySnapshotFailure(ConnectException(secret)))
        assertEquals(ConnectionFailure.TIMEOUT, classifySnapshotFailure(SocketTimeoutException(secret)))
        assertEquals(ConnectionFailure.INTERRUPTED, classifySnapshotFailure(IOException(secret)))
        assertEquals(ConnectionFailure.INVALID_RESPONSE, classifySnapshotFailure(IllegalArgumentException(secret)))
        assertEquals(ConnectionFailure.PAIRING_EXPIRED, classifySnapshotFailure(PairingException()))
        assertEquals(ConnectionFailure.SNAPSHOT_UNAVAILABLE, snapshotHttpFailure(503))
        assertEquals(ConnectionFailure.INVALID_RESPONSE, snapshotHttpFailure(302))
        assertEquals(ConnectionFailure.SNAPSHOT_UNAVAILABLE, classifySnapshotFailure(SnapshotConnectionException(snapshotHttpFailure(503))))
        assertTrue(ConnectionFailure.entries.none { secret in it.message || secret in it.guidance })
    }

    @Test fun trustedTransportErrorsKeepTheirFixedCategory() {
        for (phase in PairingIoPhase.entries) {
            assertEquals(ConnectionFailure.UNREACHABLE, classifySnapshotFailure(PairingIoException(phase, PairingIoKind.REFUSED)))
            assertEquals(ConnectionFailure.TIMEOUT, classifySnapshotFailure(PairingIoException(phase, PairingIoKind.TIMEOUT)))
            assertEquals(ConnectionFailure.INTERRUPTED, classifySnapshotFailure(PairingIoException(phase, PairingIoKind.CLOSED)))
            assertEquals(ConnectionFailure.INTERRUPTED, classifySnapshotFailure(PairingIoException(phase, PairingIoKind.SOCKET)))
            assertEquals(ConnectionFailure.INVALID_RESPONSE, classifySnapshotFailure(PairingIoException(phase, PairingIoKind.PROTOCOL)))
        }
        assertEquals(ConnectionFailure.TRUST_REJECTED, classifySnapshotFailure(TrustRejectedException()))
        assertEquals(ConnectionFailure.INVALID_RESPONSE, classifySnapshotFailure(PairingResponseException()))
    }

    @Test fun listenerCheckIsReadOnlyAndOnlyForTransportFailures() {
        assertEquals("ss -ltn 'sport = :18765'", desktopListenerCheck(ConnectionFailure.INTERRUPTED, 18765))
        assertEquals("ss -ltn 'sport = :23456'", desktopListenerCheck(ConnectionFailure.UNREACHABLE, 23456))
        assertNull(desktopListenerCheck(ConnectionFailure.TIMEOUT, 0))
        assertNull(desktopListenerCheck(ConnectionFailure.TRUST_REJECTED, 18765))
        assertNull(desktopListenerCheck(ConnectionFailure.SNAPSHOT_UNAVAILABLE, 18765))
        assertNull(desktopListenerCheck(null, 18765))
    }

    @Test fun sourceTimesReflectValidatedCacheAndCurrentRosterNotPhoneRefresh() {
        val history = SessionHealth().observe(live, next)
        assertEquals(first, history.linearAt)
        assertEquals(oldest, history.githubAt)
        assertEquals(next, history.bridgeAt)
        assertEquals(next, history.coreAt)
        val rows = sourceHealth(live, history, true)
        assertEquals(listOf("Current", "Cached", "Current"), rows.map { it.state })
        assertNull(rows[0].detail)
        assertNotNull(rows[1].detail)
    }

    @Test fun partialUnavailableSourceRetainsOnlyLastObservedTimestamp() {
        val initial = SessionHealth().observe(live, first)
        val partial = live.copy(linear = "Unavailable", linearAt = null, core = "Unavailable")
        val history = initial.observe(partial, next)
        assertEquals(first, history.linearAt)
        assertEquals(first, history.coreAt)
        assertEquals(next, history.bridgeAt)
        val rows = sourceHealth(partial, history, true)
        assertEquals(listOf("Unavailable", "Cached", "Unavailable"), rows.map { it.state })
        assertNotNull(rows[2].detail)
        val offline = sourceHealth(live, history, false)
        assertEquals(listOf("Cached", "Cached", "Cached"), offline.map { it.state })
        assertTrue(offline.all { it.detail == null })
        assertTrue(sourceHealth(null, SessionHealth(), false).all { it.state == "Unknown" && it.lastSuccess == null })
    }

    @Test fun invalidDatesDemoAndScopeChangesDoNotInventSuccess() {
        val initial = SessionHealth().observe(live, first)
        val changed = live.copy(projects = listOf("Horizon"), linear = "Unavailable", linearAt = "bad",
            github = "Not configured", githubAt = oldest, core = "Unavailable")
        val history = initial.observe(changed, next)
        assertNull(history.linearAt)
        assertNull(history.githubAt)
        assertNull(history.coreAt)
        assertNull(initial.observe(live.copy(demo = true), next).linearAt)
        assertNull(SessionHealth().observe(live.copy(linearAt = "malformed"), next).linearAt)
        assertEquals("Unknown", healthTime("bad", ZoneId.of("UTC")))
        assertTrue(sourceHealth(live.copy(demo = true), history, true).all { it.state == "Demo" && it.lastSuccess == null })
    }

    @Test fun reconnectNeedsFreshSnapshotAndNeverReusesApprovalPayload() {
        val approval = Approval("a".repeat(32), "Codex", "Example", "/fictional", "fictional", "fictional")
        val request = live.copy(approvalsEnabled = true, approvals = listOf(approval), terminalViewEnabled = true)
        val offline = dashboardSnapshot(request, false)!!
        assertTrue(offline.approvals.isEmpty())
        assertFalse(offline.terminalViewEnabled)
        assertFalse(snapshotVerified(true, true, 2, 1, 2, 1, ConnectionFailure.TIMEOUT.message))
        assertFalse(snapshotVerified(true, true, 2, 2, 2, 1, null))
        assertTrue(snapshotVerified(true, true, 2, 2, 2, 2, null))
        assertEquals(listOf(approval), dashboardSnapshot(request, true)!!.approvals)
    }

    @Test fun connectionEvidenceNeverConfusesLocalForwardWithVerifiedBridge() {
        for (failure in ConnectionFailure.entries) {
            val steps = connectionSteps(failure, false, true, false)
            assertEquals(3, steps.size)
            assertTrue(steps.none { it.state == "Fresh" || it.state == "Trusted session verified" })
        }
        assertEquals("Connection refused / unavailable", connectionSteps(ConnectionFailure.UNREACHABLE, false, true, false)[0].state)
        assertEquals("Rejected", connectionSteps(ConnectionFailure.TRUST_REJECTED, false, true, false)[1].state)
        assertEquals("Unavailable (HTTP 503)", connectionSteps(ConnectionFailure.SNAPSHOT_UNAVAILABLE, false, true, false)[2].state)
        assertEquals("Fresh", connectionSteps(null, true, true, false)[2].state)
        assertTrue(connectionSteps(null, true, false, true).isEmpty())
    }

    @Test fun diagnosticAttemptShowsFixedStageAndBoundedRetryOnly() {
        val error = PairingIoException(PairingIoPhase.HEADERS, PairingIoKind.TIMEOUT)
        val timedOut = ConnectionAttempt.failed(error, first, 1, true)
        assertEquals(first, timedOut.at)
        assertEquals("Trusted session: waiting for response", timedOut.stage)
        assertEquals(5L, timedOut.retrySeconds)
        val invalid = ConnectionAttempt.failed(SnapshotConnectionException(ConnectionFailure.INVALID_RESPONSE,
            SnapshotStage.VALIDATION), next, 50, true)
        assertEquals("Validating snapshot", invalid.stage)
        assertEquals(30L, invalid.retrySeconds)
        val expired = ConnectionAttempt.failed(PairingException(), next, 1, false)
        assertNull(expired.retrySeconds)
        val raw = ConnectionAttempt.failed(IOException("fictional confidential text"), "invalid", 2, true)
        assertNull(raw.at)
        assertFalse(raw.toString().contains("confidential"))
        assertNull(ConnectionAttempt.success(next).failure)
    }
}
