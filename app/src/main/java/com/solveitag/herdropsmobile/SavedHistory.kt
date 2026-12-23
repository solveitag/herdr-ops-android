package com.solveitag.herdropsmobile

import org.json.JSONObject
import java.time.Instant
import kotlin.math.abs

/** Saved desktop observations are separate from live agent identities and actions. */
data class SavedObservation(val source: ActivitySource, val key: String?, val label: String,
                            val project: String?, val ticket: String?, val field: String,
                            val before: String, val after: String, val observedAt: String)
data class SavedHistory(val status: String, val days: Int, val events: List<SavedObservation>)

private val savedKeys = setOf("source", "key", "label", "project", "ticket", "field", "before", "after", "observedAt")
private val coreTransitions = mapOf(
    "Status" to setOf("idle", "working", "done", "blocked", "error", "Unknown"),
    "Attention" to setOf("Not reported", "Approval requested", "Question", "Auth needed", "Agent error", "Blocked", "Needs you"),
    "Decision needed" to setOf("Reported", "Not reported")
)
private val githubTransitions = mapOf(
    "State" to setOf("OPEN", "MERGED", "CLOSED"), "Draft" to setOf("Yes", "No"),
    "CI" to setOf("SUCCESS", "FAILURE", "ERROR", "PENDING", "EXPECTED", "NONE", "UNKNOWN"),
    "Review" to setOf("APPROVED", "CHANGES_REQUESTED", "REVIEW_REQUIRED", "UNKNOWN"),
    "Mergeability" to setOf("MERGEABLE", "CONFLICTING", "UNKNOWN")
)
private fun JSONObject.exactString(key: String, max: Int = 160): String =
    (opt(key) as? String)?.takeIf { it.length in 1..max && it.none { c -> Character.isISOControl(c) } }
        ?: throw IllegalArgumentException("Invalid saved history field")
private fun JSONObject.nullableString(key: String, max: Int = 160): String? =
    if (isNull(key)) null else exactString(key, max)

fun parseSavedHistory(raw: JSONObject?, projects: List<String>, githubProject: String?): SavedHistory? {
    if (raw == null) return null // Older bridge.
    return try {
        require(raw.keys().asSequence().toSet() == setOf("version", "status", "days", "events") && raw.opt("version") == 1)
        val status = raw.exactString("status")
        val days = raw.opt("days") as? Int ?: throw IllegalArgumentException("Invalid retention")
        val rows = raw.getJSONArray("events")
        require(rows.length() <= 500)
        if (status != "Saved") {
            require(status in setOf("Off", "Unavailable") && days == 0 && rows.length() == 0)
            SavedHistory(status, 0, emptyList())
        } else {
            require(days in setOf(1, 7, 30))
            val events = (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                require(row.keys().asSequence().toSet() == savedKeys)
                val source = ActivitySource.valueOf(row.exactString("source"))
                val key = row.nullableString("key")
                val label = row.exactString("label")
                val project = row.nullableString("project", 120)
                val ticket = row.nullableString("ticket", 32)
                val field = row.exactString("field")
                val before = row.exactString("before")
                val after = row.exactString("after")
                val at = row.exactString("observedAt", 32)
                require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z").matches(at))
                Instant.parse(at)
                require(before != after && (project == null || project in projects))
                require(ticket == null || (project != null && Regex("[A-Z][A-Z0-9]{1,11}-[0-9]+").matches(ticket)))
                require(when (source) {
                    ActivitySource.Core -> key == null && if (field == "Turn counter")
                        Regex("[0-9]{1,16}").matches(before) && Regex("[0-9]{1,16}").matches(after) &&
                            after.toLong() > before.toLong()
                    else coreTransitions[field]?.containsAll(listOf(before, after)) == true
                    ActivitySource.Linear -> field == "Status" && ticket != null && key == ticket && label == ticket
                    ActivitySource.GitHub -> project != null && project == githubProject && key != null &&
                        Regex("[0-9]{1,12}").matches(key) && key.toLong() > 0 && label == "PR #$key" &&
                        githubTransitions[field]?.containsAll(listOf(before, after)) == true
                    ActivitySource.Requests -> false
                })
                SavedObservation(source, key, label, project, ticket, field, before, after, at)
            }.distinct().sortedByDescending { Instant.parse(it.observedAt) }
            SavedHistory(status, days, events)
        }
    } catch (_: Exception) { SavedHistory("Unavailable", 0, emptyList()) }
}

/** Only stable provider identities can establish a cross-channel duplicate.
 * Core history intentionally has no terminal identity; do not guess from names.
 */
fun savedActivity(history: SavedHistory?, session: List<ActivityEvent>): List<SavedObservation> =
    history?.events.orEmpty().filterNot { row -> row.key != null && session.any { event ->
        event.source == row.source && event.key == row.key && event.project == row.project &&
            event.field == row.field && event.before == row.before && event.after == row.after &&
            runCatching { abs(Instant.parse(event.observedAt).epochSecond - Instant.parse(row.observedAt).epochSecond) <= 20 }
                .getOrDefault(false)
    } }
