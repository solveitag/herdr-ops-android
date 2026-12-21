package com.solveitag.herdropsmobile

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Only consecutive current observations can establish a change. No raw titles,
// terminal content, approval payloads, or inferred approval outcomes are stored.
enum class ActivitySource(val label: String) {
    Core("Agents"), Linear("Tickets"), GitHub("PRs"), Requests("Requests")
}
data class ActivityRow(val key: String, val label: String, val project: String?, val ticket: String?,
                       val fields: Map<String, String>)
data class ActivityEvent(val source: ActivitySource, val key: String, val label: String,
                         val project: String?, val ticket: String?, val field: String,
                         val before: String?, val after: String, val observedAt: String,
                         val streamSerial: Long? = null)
data class ActivityTimeline(val scope: String? = null,
                            val baseline: Map<ActivitySource, Map<String, ActivityRow>> = emptyMap(),
                            val events: List<ActivityEvent> = emptyList()) {
    fun gap() = copy(baseline = emptyMap())
    fun observe(nextScope: String?, samples: Map<ActivitySource, List<ActivityRow>>, at: String): ActivityTimeline {
        if (nextScope == null) return ActivityTimeline()
        val prior = if (scope == nextScope) this else ActivityTimeline(nextScope)
        val next = mutableMapOf<ActivitySource, Map<String, ActivityRow>>()
        val changes = mutableListOf<ActivityEvent>()
        for ((source, rows) in samples) {
            if (rows.size > 10000 || rows.map { it.key }.distinct().size != rows.size) continue
            next[source] = rows.associateBy { it.key }
            val old = prior.baseline[source] ?: continue
            for (row in rows) {
                val previous = old[row.key]
                if (previous == null && source == ActivitySource.Requests) {
                    changes.add(ActivityEvent(source, row.key, row.label, null, null, "Request", null, "Pending request observed", at))
                } else if (previous != null) {
                    for ((field, value) in row.fields) {
                        val before = previous.fields[field] ?: continue
                        if (before != value) changes.add(ActivityEvent(source, row.key, row.label, row.project, row.ticket, field, before, value, at))
                    }
                }
            }
            // A vanished request tells us nothing about the owner's decision.
            if (source == ActivitySource.Requests) for (row in old.values) {
                if (row.key !in next.getValue(source)) changes.add(ActivityEvent(source, row.key, row.label, null, null,
                    "Request", null, "No longer reported pending; outcome unknown", at))
            }
        }
        return ActivityTimeline(nextScope, next, (changes.asReversed() + prior.events).take(80))
    }
}

fun activitySamples(s: Snapshot): Map<ActivitySource, List<ActivityRow>> = buildMap {
    val projects = if (s.linear == "Current" || s.demo) s.issues.associate { it.id to it.project } else emptyMap()
    if (s.core == "Current" || s.demo) put(ActivitySource.Core, s.agents.map { a ->
        ActivityRow(activityAgentKey(a.id, a.app, a.name), a.name.take(160),
            a.ticket?.let { projects[it] }, a.ticket, buildMap {
                if (s.coreActivity?.status != "Current") put("Status", a.state)
                if (a.ticketReport != "unavailable") {
                    if (s.coreActivity?.status != "Current") put("Attention", a.attention ?: "Not reported")
                    put("Decision needed", if (a.decision) "Reported" else "Not reported")
                }
            })
    })
    if (s.linear == "Current" || s.demo) put(ActivitySource.Linear, s.issues.map { i ->
        ActivityRow(i.id, i.id, i.project, i.id, mapOf("Status" to i.status))
    })
    if (s.github == "Current" || s.demo) put(ActivitySource.GitHub, s.prs.map { p ->
        ActivityRow(p.number.toString(), "PR #${p.number}", p.project, p.ticket,
            mapOf("State" to p.state, "Draft" to if (p.draft) "Yes" else "No", "CI" to p.checks,
                "Review" to p.review, "Mergeability" to p.mergeable))
    })
    if (s.approvalsEnabled && !s.demo) put(ActivitySource.Requests, s.approvals.filter { it.reviewable }.map {
        ActivityRow(it.id, "Command request", null, null, emptyMap())
    })
}

fun activityDestination(event: ActivityEvent, data: Snapshot, verified: Boolean): Boolean {
    if (!verified || data.demo || data.activityScope == null) return false
    return activitySamples(data)[event.source]?.count { it.key == event.key } == 1
}

data class CoreActivityFeed(val status: String, val events: List<ActivityEvent>, val reason: String? = null)

// Optional metadata: malformed feeds degrade to snapshot observations rather
// than invalidating the dashboard. Never parse raw terminal records/messages.
fun parseCoreActivity(json: JSONObject?, issues: List<Issue>): CoreActivityFeed? {
    if (json == null) return null
    return try {
        val status = json.getString("status")
        require(status in setOf("Current", "Unavailable"))
        val array = json.getJSONArray("events")
        require(array.length() <= 80)
        val validIssues = issues.associateBy { it.id }
        val states = setOf("idle", "working", "done", "blocked", "error")
        val attention = setOf("Approval requested", "Question", "Auth needed", "Needs you", "Agent error", "Not reported")
        val rows = (0 until array.length()).map { n ->
            val row = array.getJSONObject(n)
            val serial = row.getLong("serial")
            require(serial > 0)
            val address = row.getString("address")
            require(Regex("(?:[A-Za-z0-9][A-Za-z0-9_.-]{0,127}/)?t[0-9]{1,20}").matches(address))
            val app = row.getString("app")
            val name = row.getString("name")
            require(app.length in 1..100 && name.length in 1..160 && (app+name).none { Character.isISOControl(it) })
            val ticket = if (row.isNull("ticket")) null else row.getString("ticket").takeIf { it in validIssues }
            val project = ticket?.let { validIssues[it]?.project }
            val field = row.getString("field")
            val before = if (row.isNull("before")) null else row.getString("before")
            val after = row.getString("after")
            require(when (field) {
                "Status" -> before != null && before in states && after in states && before != after
                "Attention" -> before != null && before in attention && after in attention && before != after
                "Turn" -> before == null && Regex("Turn [0-9]{1,16}: (idle|working|done|blocked|error)").matches(after)
                else -> false
            })
            val at = row.getString("observedAt")
            Instant.parse(at)
            ActivityEvent(ActivitySource.Core, activityAgentKey(address, app, name), name, project, ticket, field, before, after, at, serial)
        }
        require(rows.zipWithNext().all { (a,b) -> a.streamSerial!! < b.streamSerial!! })
        CoreActivityFeed(status, rows, json.optString("reason", "").takeIf {
            it in setOf("Connecting", "Reconnecting", "Executable unavailable", "Stream ended", "Stream timed out",
                "Sequence gap", "Invalid stream", "Scope changed", "Stream cleanup failed")
        })
    } catch (_: Exception) { null }
}

fun activityAgentKey(id: String, app: String, name: String) =
    listOf(id, app, name).joinToString("|") { "${it.length}:$it" }

fun displayedActivity(timeline: ActivityTimeline, data: Snapshot): List<ActivityEvent> {
    val stream = data.coreActivity?.events ?: emptyList()
    fun time(event: ActivityEvent) = runCatching { Instant.parse(event.observedAt) }.getOrDefault(Instant.EPOCH)
    // Drop only overlapping cross-channel duplicates, not repeated actual Core events.
    val sampled = timeline.events.filterNot { e -> e.source == ActivitySource.Core && stream.any { s ->
        s.key == e.key && s.field == e.field && s.before == e.before && s.after == e.after &&
            kotlin.math.abs(time(s).epochSecond - time(e).epochSecond) <= 20
    } }
    return (sampled + stream).sortedByDescending(::time).take(80)
}

// Context is explicitly CURRENT, never evidence of what the agent actually ran.
data class ActivityContext(val issue: Issue?, val pulls: List<Pull>, val currentPull: Pull? = null)
fun activityContext(event: ActivityEvent, data: Snapshot, verified: Boolean): ActivityContext {
    if (!verified || data.demo) return ActivityContext(null, emptyList())
    val issue = if (data.linear == "Current") data.issues.singleOrNull { it.id == event.ticket && it.project == event.project } else null
    val currentPull = if (event.source == ActivitySource.GitHub && data.github == "Current") data.prs.singleOrNull { it.number.toString() == event.key && it.project == event.project } else null
    val pulls = if (issue != null && data.github == "Current") data.prs.filter { it.ticket == issue.id && it.project == issue.project }.take(3) else emptyList()
    return ActivityContext(issue, pulls, currentPull)
}

fun activityHeadline(event: ActivityEvent): String = when {
    event.source == ActivitySource.Core && event.field == "Status" && event.after == "done" -> "${event.label} finished working"
    event.source == ActivitySource.Core && event.field == "Status" && event.after == "working" -> "${event.label} started working"
    event.source == ActivitySource.Core && event.field == "Status" && event.after == "blocked" -> "${event.label} needs attention"
    event.source == ActivitySource.Core && event.field == "Turn" -> "${event.label}: agent reported a turn"
    event.source == ActivitySource.Core -> "${event.label}: ${event.field} changed"
    event.source == ActivitySource.Requests -> event.after
    else -> "${event.label}: ${event.field} changed"
}

// Compact presentation never substitutes current provider state for an observed event.
fun activityCardHeadline(event: ActivityEvent): String =
    if (event.source in setOf(ActivitySource.Linear, ActivitySource.Core) && event.field == "Status") event.label else activityHeadline(event)

fun activityTransition(event: ActivityEvent): String? = when {
    event.source == ActivitySource.Requests && event.before == null -> null // headline already says this
    event.before == null -> event.after
    event.field == "Status" -> "${activityState(event.before)} → ${activityState(event.after)}"
    else -> "${event.field}: ${event.before} → ${event.after}"
}

fun activityCurrentIssueStatus(event: ActivityEvent, issue: Issue): String? =
    if (event.source == ActivitySource.Linear && event.field == "Status" &&
        event.key == issue.id && event.project == issue.project && event.after == issue.status) null
    else "Linear now: ${issue.status}"

private fun activityState(value: String): String =
    if (value in setOf("idle", "working", "done", "blocked", "error")) value.replaceFirstChar { it.titlecase(Locale.ROOT) } else value

fun activityTime(value: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String =
    runCatching {
        val at = Instant.parse(value)
        val pattern = if (at.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()) "h:mm a" else "MMM d, yyyy h:mm a"
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).withZone(zone).format(at)
    }.getOrDefault("Unknown")
