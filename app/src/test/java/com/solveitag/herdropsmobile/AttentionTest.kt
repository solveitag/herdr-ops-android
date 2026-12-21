package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class AttentionTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val d = "d".repeat(64)
    private val person = Agent("fictional/1", "Product", "Codex", "blocked",
        "ENG-1", false, "Question", true, attentionRefs = listOf(a, b))
    private val issue = Issue("ENG-1", "Example work", "Atlas", "In Progress", "In Progress", 2, null)
    private val pr = Pull(7, "Example PR", "Atlas", "ENG-1", "OPEN", false, "FAILURE",
        "REVIEW_REQUIRED", "MERGEABLE", "https://github.com/example-org/example/pull/7", listOf(c))
    private val request = Approval("x".repeat(32), "Codex", "Example", "/fictional",
        "example", "fictional request", attentionRefs = listOf(d))
    private val snapshot = Snapshot(false, "2026-01-01T00:00:00Z", listOf("Atlas", "Horizon"),
        "Current", "Current", "Current", null, null, listOf(issue), listOf(person), listOf(pr),
        true, listOf(request))
    @Test fun priorityAndGroupingKeepAgentTicketAndPrIndependent() {
        val entries = attentionEntries(snapshot)
        assertEquals(3, entries.size)
        assertTrue(entries[0] is AttentionEntry.Request)
        assertTrue(entries[1] is AttentionEntry.Person)
        assertTrue(entries[2] is AttentionEntry.Review)
        assertEquals(listOf(pr), relatedPulls(snapshot, person))
        assertTrue(relatedPulls(snapshot.copy(linear = "Cached"), person).isEmpty())
        assertTrue(relatedPulls(snapshot.copy(prs = listOf(pr.copy(project = "Horizon"))), person).isEmpty())
        assertTrue(relatedPulls(snapshot, person.copy(unmatched = true)).isEmpty())
    }
    @Test fun exactCurrentSingleTargetOnly() {
        assertEquals(AttentionTarget("core", person.id), resolveNotice(snapshot, setOf(a, b)))
        assertEquals(AttentionTarget("approvals", request.id), resolveNotice(snapshot, setOf(d)))
        assertEquals(AttentionTarget("github", pr.url!!), resolveNotice(snapshot, setOf(c)))
        assertNull(resolveNotice(snapshot, setOf(a, c)))
        assertNull(resolveNotice(snapshot, setOf(a, "f".repeat(64))))
        assertNull(resolveNotice(snapshot, setOf("invalid")))
        assertNull(resolveNotice(snapshot.copy(core = "Unavailable"), setOf(a)))
        assertNull(resolveNotice(snapshot.copy(github = "Cached"), setOf(c)))
        assertNull(resolveNotice(snapshot.copy(approvals = emptyList()), setOf(d)))
        assertNull(resolveNotice(snapshot.copy(agents = listOf(person.copy(attention = null, decision = false))), setOf(a)))
        assertNull(resolveNotice(snapshot.copy(agents = listOf(person, person.copy(id = "fictional/2"))), setOf(a)))
        assertNull(resolveNotice(snapshot.copy(agents = listOf(person.copy(attentionRefs = emptyList()))), setOf(a)))
        assertNull(resolveNotice(dashboardSnapshot(snapshot, false)!!, setOf(a)))
        assertNull(resolveNotice(snapshot.copy(demo = true), setOf(a)))
    }
    @Test fun cachedSnapshotsStripReferencesAndPendingRequests() {
        val stale = dashboardSnapshot(snapshot, false)!!
        assertTrue(stale.agents.single().attentionRefs.isEmpty())
        assertTrue(stale.prs.single().attentionRefs.isEmpty())
        assertTrue(stale.approvals.isEmpty())
        assertTrue(attentionEntries(stale).isEmpty())
    }
}
