package com.solveitag.herdropsmobile

import org.json.JSONObject

private val alertKinds = mapOf(
    "approvals" to setOf("command_approval"),
    "core" to setOf("agent_permission", "agent_question", "agent_auth", "agent_blocked", "agent_error", "agent_decision"),
    "github" to setOf("ci_failed", "pr_review", "pr_changes", "pr_conflict")
)
data class AlertEvent(val id: String, val source: String, val kind: String)
data class AlertFeed(val demo: Boolean, val currentSources: Set<String>, val events: List<AlertEvent>)

fun parseAlertFeed(raw: String): AlertFeed {
    val json = JSONObject(raw)
    require(json.getInt("version") == 1)
    val demo = json.getBoolean("demo")
    val sources = json.getJSONObject("sources")
    require(sources.keys().asSequence().toSet() == alertKinds.keys)
    val current = alertKinds.keys.filter { sources.getBoolean(it) }.toSet()
    val array = json.getJSONArray("events")
    require(array.length() <= 6008)
    val events = (0 until array.length()).map { n ->
        val entry = array.getJSONObject(n)
        require(entry.keys().asSequence().toSet() == setOf("id", "source", "kind"))
        val id = entry.getString("id")
        val source = entry.getString("source")
        val kind = entry.getString("kind")
        require(Regex("[0-9a-f]{64}").matches(id) && source in current && kind in alertKinds.getValue(source))
        AlertEvent(id, source, kind)
    }
    require(events.map { it.id }.distinct().size == events.size)
    require(!demo || (current.isEmpty() && events.isEmpty()))
    return AlertFeed(demo, current, events)
}

// Keep only ephemeral opaque IDs. Unknown sources never clear their previous
// baseline; reconnecting therefore cannot turn cached alerts into new alerts.
class AlertTracker {
    private val observed = mutableMapOf<String, Set<String>>()

    fun observe(feed: AlertFeed): List<AlertEvent> {
        if (feed.demo) return emptyList()
        val fresh = mutableListOf<AlertEvent>()
        for (source in feed.currentSources) {
            val current = feed.events.filter { it.source == source }
            val previous = observed[source].orEmpty()
            fresh += current.filter { it.id !in previous }
            observed[source] = current.map { it.id }.toSet()
        }
        return fresh
    }
}

// Notification text is selected from constants only, not request details.
fun alertTitle(events: List<AlertEvent>): String {
    val kinds = events.map { it.kind }.toSet()
    return when {
        kinds.isNotEmpty() && kinds.all { it in setOf("command_approval", "agent_permission") } -> "Approval required"
        kinds == setOf("agent_question") -> "Agent question"
        kinds == setOf("agent_blocked") -> "Agent needs attention"
        kinds == setOf("ci_failed") -> "CI check failed"
        kinds == setOf("pr_review") -> "PR review required"
        else -> "Engineering Ops needs attention"
    }
}

// Filtering happens after observation, so muted fingerprints remain in the
// baseline and unmuting does not replay already-observed requests.
data class NotificationPreferences(val ci: Boolean = true, val pr: Boolean = true, val decisions: Boolean = true)
fun notificationEvents(events: List<AlertEvent>, prefs: NotificationPreferences): List<AlertEvent> =
    events.filter { event ->
        when (event.kind) {
            "ci_failed" -> prefs.ci
            "pr_review", "pr_changes", "pr_conflict" -> prefs.pr
            "agent_decision" -> prefs.decisions
            else -> true // All native permission, command approval and agent attention signals remain enabled.
        }
    }
