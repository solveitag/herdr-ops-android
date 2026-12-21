package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class OverviewTest {
    private val issue = Issue("ENG-1", "Example", "Atlas", "In Progress", "In Progress", 1, null)
    private val working = Agent("a", "Example", "Codex", "working", "ENG-1", false, null, false)
    private val blocked = working.copy(id = "b", state = "blocked", attention = "Question")
    private val pull = Pull(1, "Example", "Atlas", "ENG-1", "OPEN", false, "FAILURE", "REVIEW_REQUIRED", "CONFLICTING", null)
    private val request = Approval("a".repeat(32), "Codex", "Example", "/fictional", "example", "fictional")
    private val data = Snapshot(false, "2026-01-01T00:00:00Z", listOf("Atlas", "Horizon"),
        "Current", "Current", "Current", null, null,
        listOf(issue, issue.copy(id = "ENG-2", project = "Horizon", lane = "Done")),
        listOf(working, blocked), listOf(pull, pull.copy(number = 2, state = "MERGED"), pull.copy(number = 3, checks = "UNKNOWN", review = "UNKNOWN", mergeable = "UNKNOWN")),
        true, listOf(request))
    private fun EngineeringOverview.metric(section: String, label: String) =
        sections.single { it.title == section }.metrics.single { it.label == label }

    @Test fun countsMatchExistingScopedLanesRosterAndUniqueAttentionTargets() {
        val overview = engineeringOverview(data, true)
        assertEquals(2, overview.projects.count)
        assertEquals(1, overview.metric("Agents", "Working").count)
        assertEquals(1, overview.metric("Agents", "Needs attention").count)
        assertEquals(1, overview.metric("Ticket flow", "Active").count)
        assertEquals(1, overview.metric("Ticket flow", "Done (last 7 days)").count)
        assertEquals(2, overview.metric("Pull requests", "Open PRs").count)
        assertEquals(1, overview.metric("Pull requests", "Reported failing CI").count)
        assertEquals(1, overview.metric("Pull requests", "Unknown CI status").count)
        assertEquals(1, overview.metric("Needs attention", "Actionable open PRs").count)
        assertEquals(1, overview.metric("Needs attention", "Agents needing attention").count)
        assertEquals(1, overview.metric("Needs attention", "Pending command requests").count)
    }
    @Test fun unverifiedRawSnapshotCannotShowLiveCountsOrApprovalDetails() {
        val overview = engineeringOverview(data, false)
        assertEquals("1 (last seen)", overview.metric("Agents", "Working").value)
        assertEquals("Not current", overview.metric("Needs attention", "Agents needing attention").value)
        assertNull(overview.metric("Needs attention", "Actionable open PRs").count)
        assertNull(overview.metric("Needs attention", "Pending command requests").count)
        assertFalse(overview.toString().contains(request.id))
        assertFalse(overview.toString().contains(request.cwd))
    }
    @Test fun partialUnavailableAndOptionalSourcesNeverManufactureZeroes() {
        val overview = engineeringOverview(data.copy(core = "Unavailable", github = "Not configured", linear = "Cached", approvalsEnabled = false), true)
        assertEquals("Unavailable", overview.metric("Agents", "Working").value)
        assertEquals("Not configured", overview.metric("Pull requests", "Open PRs").value)
        assertEquals("1 (last seen)", overview.metric("Ticket flow", "Active").value)
        assertEquals("Not enabled", overview.metric("Needs attention", "Pending command requests").value)
    }
    @Test fun genuineEmptyCurrentSourceAndFictionalDemoAreDistinct() {
        val empty = engineeringOverview(data.copy(agents = emptyList(), issues = emptyList(), prs = emptyList()), true)
        assertEquals("0", empty.metric("Agents", "Working").value)
        val demo = engineeringOverview(data.copy(demo = true), false)
        assertEquals("Demo", demo.metric("Agents", "Working").state)
        assertEquals("Not simulated", demo.metric("Needs attention", "Pending command requests").value)
    }
}
