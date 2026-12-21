package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class EngineeringReportTest {
    private val now = Instant.parse("2026-12-20T17:00:00Z")
    private val zone = ZoneId.of("America/New_York")
    private val today = "2026-12-20T07:00:00Z"
    private val yesterday = "2026-12-20T03:00:00Z"
    private val issue = Issue("ENG-1", "Example", "Atlas", "In Progress", "In Progress", 1, null)
    private val pr = Pull(1, "Example", "Atlas", "ENG-1", "OPEN", false, "FAILURE", "CHANGES_REQUESTED", "CONFLICTING", null)
    private val agent = Agent("a", "Example", "Codex", "working", "ENG-1", false, null, false)
    private val data = Snapshot(false, now.toString(), listOf("Atlas", "Horizon"), "Current", "Current", "Current",
        null, null, listOf(issue, issue.copy(id = "ENG-2", lane = "Done", completedAt = today),
            issue.copy(id = "ENG-3", project = "Horizon", lane = "Done", completedAt = yesterday),
            issue.copy(id = "ENG-4", lane = "Done", completedAt = "2026-12-21T00:00:00Z")),
        listOf(agent, agent.copy(id = "b", decision = true), agent.copy(id = "c", ticket = "ENG-9")),
        listOf(pr, pr.copy(number = 2, state = "MERGED", closedAt = today), pr.copy(number = 3, state = "CLOSED", closedAt = today)),
        reportingVersion = 1, githubProject = "Atlas")
    private val event = ActivityEvent(ActivitySource.Core, "a", "Example", "Atlas", "ENG-1", "Status", "working", "done", today)
    private fun report(s: Snapshot = data, verified: Boolean = true, project: String = "All", week: Boolean = false) =
        engineeringReport(s, verified, listOf(event), project, week, now, zone)
    @Test fun flowBarsShareOneScaleAndKeepMissingDistinctFromZero() {
        val bars = ticketFlowFractions(linkedMapOf("Queue" to 10, "In Progress" to 5, "In Review" to 0, "Backlog" to null))
        assertEquals(1f, bars["Queue"]!!, .0001f)
        assertEquals(.5f, bars["In Progress"]!!, .0001f)
        assertEquals(0f, bars["In Review"]!!, .0001f)
        assertNull(bars["Backlog"])
        assertEquals(0f, ticketFlowFractions(mapOf("Queue" to 0))["Queue"]!!, .0001f)
        assertTrue(ticketFlowFractions(emptyMap()).isEmpty())
    }
    @Test fun scopedDeliveryAndAgentWorkAreIndependent() {
        val r = report()
        assertEquals(1, r.summary.completed)
        assertEquals(1, r.summary.merged)
        assertEquals(1, r.summary.failed)
        assertEquals(1, r.summary.actionable)
        assertEquals(1, r.summary.working)
        assertEquals(1, r.summary.attention)
        assertEquals(1, r.unassigned)
        assertEquals(1, r.observed)
        assertEquals("Not configured", r.projects.last().github)
        assertNull(r.projects.last().open)
        val other = report(project = "Horizon", week = true)
        assertEquals(1, other.summary.completed)
        assertNull(other.summary.merged)
        assertEquals(0, other.observed)
    }
    @Test fun staleOrMissingDatesNeverManufactureZeros() {
        val stale = report(verified = false)
        assertNull(stale.summary.completed)
        assertNull(stale.summary.open)
        assertNull(stale.summary.attention)
        assertEquals(1, stale.observed)
        val older = report(data.copy(reportingVersion = 0, githubProject = null))
        assertNull(older.summary.completed)
        assertNull(older.summary.merged)
        assertEquals(1, older.summary.open)
        assertNull(older.projects.first().open)
        assertNull(report(data.copy(issues = listOf(issue.copy(lane = "Done", completedAt = null)))).summary.completed)
        assertNull(report(data.copy(github = "Cached")).summary.merged)
    }
    @Test fun missingCoreOrLinearPreventsAttributionAndEmptyCurrentIsZero() {
        assertNull(report(data.copy(core = "Unavailable")).summary.working)
        assertNull(report(data.copy(linear = "Cached")).summary.working)
        val empty = report(data.copy(issues = emptyList(), prs = emptyList(), agents = emptyList()))
        assertEquals(0, empty.summary.completed)
        assertEquals(0, empty.summary.failed)
    }
}
