package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class FilterTest {
    @Test fun dynamicLabelsDistinguishIdsAndMissingData() {
        val issue = Issue("ENG-1", "Example", "Atlas", "Todo", "Queue", 2, null,
            labels = listOf(IssueLabel("a", "QA")), labelsComplete = true)
        val duplicateName = issue.copy(id = "ENG-2", labels = listOf(IssueLabel("b", "QA")))
        assertTrue(matchesLabel(issue, "label:a"))
        assertFalse(matchesLabel(issue, "label:b"))
        assertEquals(2, labelOptions(listOf(issue, duplicateName)).count { it.first.startsWith("label:") })
        assertFalse(matchesLabel(issue.copy(labels = emptyList(), labelsComplete = false), "none"))
        assertTrue(matchesLabel(issue.copy(labels = emptyList()), "none"))
        assertTrue(matchesLabel(issue.copy(labelsComplete = false), "unknown"))
    }
    @Test fun multiLabelSelectionAnyAllAndExclusiveSpecialChoices() {
        val issue = Issue("ENG-1", "Example", "Atlas", "Todo", "Queue", 2, null,
            labels = listOf(IssueLabel("a", "QA")), labelsComplete = false)
        val selected = toggleLabel(toggleLabel(LabelSelection(), "label:a"), "label:b")
        assertTrue(matchesLabels(issue, selected))
        assertFalse(matchesLabels(issue, selected.copy(matchAll = true)))
        assertTrue(matchesLabels(issue.copy(labels = issue.labels + IssueLabel("b", "Feature")), selected.copy(matchAll = true)))
        assertEquals(setOf("none"), toggleLabel(selected, "none").keys)
        assertFalse(matchesLabels(issue, toggleLabel(selected, "none")))
        assertTrue(matchesLabels(issue, toggleLabel(selected, "unknown")))
        assertEquals(setOf("label:a"), toggleLabel(toggleLabel(selected, "none"), "label:a").keys)
        assertTrue(toggleLabel(selected, "all").keys.isEmpty())
    }

    @Test fun workspacesUseOpaqueIdsAndKeepUnknownSeparate() {
        val a = Agent("a", "Atlas / Lead", "codex", "done", null, false, null, false,
            workspaceId = "a".repeat(64), workspaceName = "Atlas")
        val b = a.copy(id = "b", workspaceId = "b".repeat(64), state = "blocked", attention = "Approval requested")
        val unknown = a.copy(id = "c", workspaceId = null, workspaceName = null)
        val agents = listOf(a, b, unknown)
        val choices = agentWorkspaceOptions(agents)
        assertEquals(4, choices.size)
        assertEquals(4, choices.map { it.second }.distinct().size)
        assertEquals(listOf(b), workspaceAgents(agents, b.workspaceId!!))
        assertEquals(listOf(unknown), workspaceAgents(agents, "unknown"))
        assertEquals(3, workspaceAgentGroups(agents, choices).size)
        assertTrue(agentReviewGuidance(b)!!.contains("original agent terminal"))
    }
    @Test fun commandApprovalCapabilityNeverInfersActionsFromNativePermission() {
        val snapshot = Snapshot(false, "", emptyList(), "Current", "Current", "Current",
            null, null, emptyList(), emptyList(), emptyList())
        assertTrue(approvalCapabilityMessage(snapshot)!!.contains("disabled"))
        assertTrue(approvalCapabilityMessage(snapshot.copy(approvalsEnabled = true))!!.contains("No pending supported"))
        assertTrue(approvalCapabilityMessage(snapshot.copy(core = "Cached"))!!.contains("not verified"))
    }
}
