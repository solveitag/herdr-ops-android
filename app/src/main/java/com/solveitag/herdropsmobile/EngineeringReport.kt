package com.solveitag.herdropsmobile

import java.time.Instant
import java.time.ZoneId

// Reports are local selectors over verified snapshots. Missing or cached
// sources never become zero; old bridges cannot provide dated delivery counts.
data class ProjectReport(
    val name: String, val linear: String, val github: String, val core: String,
    val lanes: Map<String, Int?>, val completed: Int?, val merged: Int?,
    val open: Int?, val failed: Int?, val actionable: Int?,
    val working: Int?, val attention: Int?,
    val completedRows: List<Issue>, val mergedRows: List<Pull>
)
data class EngineeringReport(val summary: ProjectReport, val projects: List<ProjectReport>,
    val observed: Int, val unassigned: Int?)

fun engineeringReport(data: Snapshot, verified: Boolean, events: List<ActivityEvent>,
    project: String = "All", week: Boolean = false, now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault()): EngineeringReport {
    val shown = dashboardSnapshot(data, verified)!!
    val projects = shown.projects.filter { project == "All" || it == project }
    fun parse(value: String?) = value?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val clock = if (shown.demo) parse(shown.collectedAt) ?: now else now
    val start = if (week) clock.minusSeconds(7 * 86400L) else clock.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
    fun inPeriod(value: String?) = parse(value)?.let { it >= start && it <= clock } == true
    val linearCurrent = shown.linear == "Current" || shown.demo
    val githubCurrent = shown.github == "Current" || shown.demo
    val coreCurrent = shown.core == "Current" || shown.demo
    val datesSupported = shown.reportingVersion == 1
    val issues = if (linearCurrent) shown.issues.filter { it.project in projects } else emptyList()
    val pulls = if (githubCurrent) shown.prs.filter { it.project in projects } else emptyList()
    // Ambiguous tickets and unmatched/no-report agents never imply assignment.
    val assignment = issues.groupBy { it.id }.mapValues { (_, rows) -> rows.singleOrNull()?.project }
    val linked = if (linearCurrent && coreCurrent) shown.agents.filter {
        !it.unmatched && it.ticketReport != "unavailable" && it.ticket?.let { ticket -> assignment[ticket] } != null
    } else emptyList()
    fun group(name: String, rows: List<Issue>, prs: List<Pull>, agents: List<Agent>, configured: Boolean?): ProjectReport {
        val gh = when {
            configured == false -> "Not configured"
            configured == null -> "Bridge update needed"
            !githubCurrent -> "Not current"
            else -> if (shown.demo) "Demo" else "Current"
        }
        val l = if (linearCurrent) if (shown.demo) "Demo" else "Current" else "Not current"
        val a = if (linearCurrent && coreCurrent) if (shown.demo) "Demo" else "Current" else "Not current"
        val validGh = configured == true && githubCurrent
        val done = rows.filter { it.lane == "Done" }
        val merged = prs.filter { it.state == "MERGED" }
        val doneDates = linearCurrent && datesSupported && done.all { parse(it.completedAt) != null }
        val mergedDates = validGh && datesSupported && merged.all { parse(it.closedAt) != null }
        val completedRows = if (doneDates) done.filter { inPeriod(it.completedAt) }.sortedByDescending { parse(it.completedAt) } else emptyList()
        val mergedRows = if (mergedDates) merged.filter { inPeriod(it.closedAt) }.sortedByDescending { parse(it.closedAt) } else emptyList()
        val open = prs.filter { it.state == "OPEN" }
        return ProjectReport(name, l, gh, a,
            boardLanes.filter { it != "Done" }.associateWith { lane -> rows.count { it.lane == lane }.takeIf { linearCurrent } },
            completedRows.size.takeIf { doneDates }, mergedRows.size.takeIf { mergedDates },
            open.size.takeIf { validGh }, open.count { it.checks in setOf("FAILURE", "ERROR") }.takeIf { validGh },
            open.count { pullAttention(it, true).isNotEmpty() }.takeIf { validGh },
            agents.count { agentPriority(it) == 1 }.takeIf { linearCurrent && coreCurrent },
            agents.count(::agentNeedsAttention).takeIf { linearCurrent && coreCurrent },
            completedRows.take(8), mergedRows.take(8))
    }
    fun githubConfigured(p: String): Boolean? = when {
        datesSupported -> shown.githubProject == p
        shown.github == "Not configured" -> false
        project == "All" && p == "All" -> true
        else -> null
    }
    val groups = projects.map { p -> group(p, issues.filter { it.project == p }, pulls.filter { it.project == p },
        linked.filter { it.ticket?.let { ticket -> assignment[ticket] } == p }, githubConfigured(p)) }
    val summaryConfig = if (datesSupported) shown.githubProject?.let { it in projects } == true else githubConfigured(project)
    val summary = group("Selected projects", issues, pulls, linked, summaryConfig)
    val observed = events.count { it.source == ActivitySource.Core && it.field == "Status" &&
        inPeriod(it.observedAt) && (project == "All" || it.project in projects) }
    return EngineeringReport(summary, groups, observed,
        (shown.agents.size - linked.size).takeIf { project == "All" && linearCurrent && coreCurrent })
}

// All bars in a project use the same maximum. Unknown is not represented as zero.
fun ticketFlowFractions(lanes: Map<String, Int?>): Map<String, Float?> {
    val maximum = (lanes.values.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1)
    return lanes.mapValues { (_, count) -> count?.let { (it.toFloat() / maximum).coerceIn(0f, 1f) } }
}
