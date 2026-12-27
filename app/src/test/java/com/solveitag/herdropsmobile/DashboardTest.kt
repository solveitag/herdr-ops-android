package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class DashboardTest {
    private val active = Issue("ENG-1", "Build search", "Atlas", "In Progress", "In Progress", 2, null)
    private val review = Issue("ENG-2", "Review export", "Horizon", "In Review", "In Review", 2, null)
    private val backlog = Issue("ENG-3", "Document setup", "Atlas", "Backlog", "Backlog", 4, null)
    private val idle = Agent("a", "Coordinator / 1", "Codex", "idle", null, false, null, false)
    private val blocked = Agent("b", "Review / 1", "Claude Code", "blocked", "ENG-2", false, "Needs you", false)
    private val working = Agent("c", "Product", "Codex", "working", "ENG-1", false, null, false)
    private val pr = Pull(7, "Example", "Atlas", "ENG-1", "OPEN", false, "FAILURE", "REVIEW_REQUIRED", "MERGEABLE", null)
    private val data = Snapshot(false, "2026-01-01T00:00:00Z", listOf("Atlas", "Horizon"), "Current", "Current", "Current", null, null,
        listOf(active, review, backlog), listOf(idle, working, blocked), listOf(pr))

    @Test fun activeLaneByDefaultAndSearchIncludesAllLanes() {
        assertEquals(listOf("In Progress"), visibleLanes("In Progress", ""))
        assertTrue(visibleLanes("In Progress", "setup").containsAll(listOf("Backlog", "In Review")))
        assertEquals(listOf(backlog), boardIssues(data, "All", "setup"))
        assertEquals(listOf(review), boardIssues(data, "All", "ENG-2"))
        assertEquals(listOf(active, backlog), boardIssues(data, "Atlas", ""))
        assertTrue(boardIssues(data, "Atlas", "ENG-2").isEmpty())
        assertEquals(listOf(review), boardIssues(data, "All", "Review / 1"))
    }
    @Test fun agentsNeedingAttentionFirstWithoutChangingStateOrAssignment() {
        assertEquals(listOf(blocked, working, idle), searchableAgents(data, ""))
        assertEquals(listOf(blocked), searchableAgents(data, "ENG-2"))
        assertEquals("Coordinator", agentDisplayName(idle.name))
        assertEquals("Review / 2", agentDisplayName("Review / 2"))
        assertNull(searchableAgents(data, "Coordinator").first().ticket)
    }
    @Test fun statusAndAttentionDoNotTreatStaleCIAsLive() {
        assertEquals("All current", integrationSummary(data))
        assertEquals(2, attentionCount(data))
        val cached = data.copy(github = "Cached")
        assertEquals("Partial sync", integrationSummary(cached))
        assertEquals(1, attentionCount(cached))
        assertTrue(attentionPartial(cached))
        assertFalse(attentionPartial(data.copy(github = "Not configured")))
        assertEquals("Demo", integrationSummary(data.copy(demo = true)))
    }
    @Test fun activeAssignmentsFirstWithoutMovingLanes() {
        val another = active.copy(id = "ENG-4")
        val changed = data.copy(issues = listOf(another, active, review, backlog))
        assertEquals(listOf(active, another), boardIssues(changed, "All", "").filter { it.lane == "In Progress" })
        assertEquals(listOf(another, active), boardIssues(changed.copy(core = "Unavailable"), "All", "").filter { it.lane == "In Progress" })
    }
    @Test fun contextDistinguishesUnavailableAndExplicitNone() {
        assertEquals("No ticket reported", agentTicketSummary(idle))
        assertEquals("No current ticket", agentTicketSummary(idle.copy(ticketReport = "none")))
        assertEquals("Ticket details unavailable", agentTicketSummary(idle.copy(ticketReport = "unavailable")))
        assertEquals("Reported ticket not in visible snapshot", agentTicketSummary(idle.copy(unmatched = true)))
        assertTrue(agentReviewGuidance(blocked.copy(attention = "Approval requested"))!!.contains("approve or deny"))
        assertFalse(agentReviewGuidance(blocked)!!.contains("approve"))
        assertNull(agentReviewGuidance(working))
    }
    @Test fun staleTicketContextIsHistoricalOnly() {
        val stale = working.copy(ticket = null, ticketReport = "stale", lastReportedTicket = "ENG-1")
        assertEquals("Current ticket unknown", agentTicketSummary(stale))
        assertTrue(agentAssignmentGuidance(stale)!!.contains("Last reported: ENG-1"))
        assertNull(agentAssignmentGuidance(working.copy(ticketReport = "current")))
        assertTrue(searchableAgents(data.copy(agents = listOf(stale)), "ENG-1").isEmpty())
    }
    @Test fun resumeKeepsDashboardButDropsApprovalPayloadAndCurrentAlerts() {
        val request = Approval("a".repeat(32), "Codex", "Example", "/fictional", "example", "fictional request")
        val live = data.copy(approvalsEnabled = true, approvals = listOf(request))
        val cached = dashboardSnapshot(live, false)!!
        assertEquals(live.issues, cached.issues)
        assertEquals(live.agents, cached.agents)
        assertEquals(live.prs, cached.prs)
        assertEquals(live.collectedAt, cached.collectedAt)
        assertEquals(listOf("Cached", "Cached", "Cached"), listOf(cached.linear, cached.github, cached.core))
        assertFalse(cached.approvalsEnabled)
        assertTrue(cached.approvals.isEmpty())
        assertEquals(0, attentionCount(cached))
        assertTrue(attentionPartial(cached))
        assertSame(live, dashboardSnapshot(live, true))
        assertEquals(3, attentionCount(live))
        assertNull(dashboardSnapshot(null, false))
        val demo = data.copy(demo = true)
        assertSame(demo, dashboardSnapshot(demo, false))
        assertEquals("Not configured", dashboardSnapshot(live.copy(github = "Not configured"), false)!!.github)
    }
    @Test fun eachForegroundVisitAndManualRefreshRequireNewVerification() {
        assertTrue(snapshotVerified(true, true, 1, 0, 1, 0, null))
        assertFalse(snapshotVerified(true, false, 1, 0, 1, 0, null))
        assertFalse(snapshotVerified(true, true, 2, 0, 1, 0, null))
        assertTrue(snapshotVerified(true, true, 2, 0, 2, 0, null))
        assertFalse(snapshotVerified(true, true, 2, 1, 2, 0, null))
        assertTrue(snapshotVerified(true, true, 2, 1, 2, 1, null))
        assertFalse(snapshotVerified(true, true, 2, 1, 2, 1, "connection lost"))
        assertFalse(snapshotVerified(false, true, 2, 1, 2, 1, null))
    }
    @Test fun groupAgentsAndAnimateOnlyVerifiedWorkingStates() {
        val groups = agentGroups(data.agents)
        assertEquals(listOf("Needs attention", "Working", "Idle"), groups.map { it.first })
        assertEquals(listOf(blocked), groups[0].second)
        assertEquals(listOf(working), groups[1].second)
        assertTrue(animateAgent(data, working))
        assertFalse(animateAgent(data, blocked))
        assertFalse(animateAgent(data.copy(core = "Cached"), working))
        assertFalse(animateAgent(data.copy(core = "Unavailable"), working))
    }
    @Test fun snapshotTimestampFormatsLocallyAndFailsGracefully() {
        assertNotNull(lastUpdated(data.collectedAt, ZoneId.of("America/New_York")))
        assertNull(lastUpdated("invalid"))
    }
    @Test fun compactPullLabelsRespectFreshnessAndExplicitAssociation() {
        assertEquals("Open", prStateLabel(pr, true))
        assertEquals("Last seen: Open", prStateLabel(pr, false))
        assertEquals("Last seen: Draft", prStateLabel(pr.copy(draft=true), false))
        assertEquals("CI: failure", prCiLabel(pr, true))
        assertEquals("CI cached", prCiLabel(pr, false))
        assertEquals("Atlas · ENG-1", prCardMetadata(pr))
        assertEquals("Atlas", prCardMetadata(pr.copy(title="ENG-1: Fictional change")))
        assertEquals("Atlas · ENG-1", prCardMetadata(pr.copy(title="ENG-10: Different ticket")))
        assertEquals("Atlas", prCardMetadata(pr.copy(ticket=null,title="ENG-1: Not a linked ticket")))
    }

    @Test fun savedViewsValidateScopeAndLabels() {
        val labeled = data.copy(issues = listOf(active.copy(labels = listOf(IssueLabel("a", "Alpha"), IssueLabel("b", "Beta")), labelsComplete = true)))
        val view = SavedView("Atlas", "In Progress", LabelSelection(setOf("label:a", "label:b"), true), "failed")
        assertTrue(validSavedView(view, labeled))
        assertFalse(validSavedView(view.copy(project = "Other"), labeled))
        assertFalse(validSavedView(view.copy(labels = LabelSelection(setOf("none", "label:a"))), labeled))
        assertFalse(validSavedView(view, labeled.copy(issues = emptyList())))
    }

    @Test fun workspaceCountsUseCurrentExplicitAssignments() {
        val one = "a".repeat(64)
        val two = "b".repeat(64)
        val updated = data.copy(agents = listOf(
            working.copy(ticketReport = "current", workspaceId = one, workspaceName = "Example"),
            blocked.copy(ticketReport = "legacy", workspaceId = two, workspaceName = "Example")))
        val rows = workspaceDashboard(updated)
        assertEquals(1, rows.first { it.id == one }.linkedTickets)
        assertEquals(1, rows.first { it.id == one }.linkedOpenPRs)
        assertEquals(0, rows.first { it.id == two }.linkedTickets)
        assertEquals(1, rows.first { it.id == two }.attention)
        assertNull(workspaceDashboard(updated.copy(core = "Cached")).first().working)
    }
}
