package com.solveitag.herdropsmobile

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AlertFeedTest {
    private val approval = AlertEvent("a".repeat(64), "approvals", "command_approval")
    private val question = AlertEvent("b".repeat(64), "core", "agent_question")
    private val failed = AlertEvent("c".repeat(64), "github", "ci_failed")
    private val sources = setOf("approvals", "core", "github")

    @Test fun deduplicatesAndRearmsOnlyAfterVerifiedResolution() {
        val tracker = AlertTracker()
        val initial = AlertFeed(false, sources, listOf(approval, question, failed))
        assertEquals(initial.events.toSet(), tracker.observe(initial).toSet())
        assertTrue(tracker.observe(initial).isEmpty())
        // GitHub unavailable is not a resolution.
        assertTrue(tracker.observe(AlertFeed(false, setOf("approvals", "core"), listOf(approval, question))).isEmpty())
        assertTrue(tracker.observe(initial).isEmpty())
        // A current empty result clears the episode.
        assertTrue(tracker.observe(AlertFeed(false, sources, listOf(approval, question))).isEmpty())
        assertEquals(listOf(failed), tracker.observe(initial))
        assertTrue(tracker.observe(AlertFeed(true, emptySet(), emptyList())).isEmpty())
    }

    @Test fun parserRejectsStaleUnknownDuplicateAndLeakedFields() {
        val valid = JSONObject().put("version", 1).put("demo", false)
            .put("sources", JSONObject().put("approvals", true).put("core", true).put("github", false))
        val entry = JSONObject().put("id", approval.id).put("source", "approvals").put("kind", "command_approval")
        valid.put("events", JSONArray().put(entry))
        assertEquals(listOf(approval), parseAlertFeed(valid.toString()).events)
        entry.put("details", "private command")
        assertThrows(IllegalArgumentException::class.java) { parseAlertFeed(valid.toString()) }
        entry.remove("details")
        entry.put("source", "github").put("kind", "ci_failed")
        assertThrows(IllegalArgumentException::class.java) { parseAlertFeed(valid.toString()) }
        entry.put("source", "approvals").put("kind", "unknown")
        assertThrows(IllegalArgumentException::class.java) { parseAlertFeed(valid.toString()) }
        entry.put("kind", "command_approval")
        valid.put("events", JSONArray().put(entry).put(entry))
        assertThrows(IllegalArgumentException::class.java) { parseAlertFeed(valid.toString()) }
    }

    @Test fun notificationTitlesDoNotUsePayloadOrIdentifiers() {
        assertEquals("Approval required", alertTitle(listOf(approval)))
        assertEquals("Agent question", alertTitle(listOf(question)))
        assertEquals("CI check failed", alertTitle(listOf(failed)))
        assertEquals("Engineering Ops needs attention", alertTitle(listOf(approval, failed)))
    }

    @Test fun optionalNotificationCategoriesNeverMuteApprovalsOrReplayObservedAlerts() {
        val decision = AlertEvent("d".repeat(64), "core", "agent_decision")
        val permission = AlertEvent("f".repeat(64), "core", "agent_permission")
        val events = listOf(approval, question, failed, decision, permission)
        val tracker = AlertTracker()
        val feed = AlertFeed(false, setOf("approvals", "core", "github"), events)
        val muted = NotificationPreferences(ci = false, pr = false, decisions = false)
        assertEquals(setOf(approval, question, permission), notificationEvents(tracker.observe(feed), muted).toSet())
        assertTrue(notificationEvents(tracker.observe(feed), NotificationPreferences()).isEmpty())
    }
}
