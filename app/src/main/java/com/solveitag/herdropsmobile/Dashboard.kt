package com.solveitag.herdropsmobile

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Display-only selectors: do not modify source state or infer ticket assignments.
val boardLanes = listOf("Queue", "In Progress", "In Review", "Done", "Backlog")
fun laneLabel(lane: String): String = when (lane) {
    "In Progress" -> "Active"
    "In Review" -> "Review"
    else -> lane
}
fun boardIssues(data: Snapshot, project: String, query: String): List<Issue> = data.issues.filter { issue ->
    (project == "All" || project == issue.project) &&
        matches(query, issue.id, issue.title, issue.project, *data.agents.filter { it.ticket == issue.id }.map { it.name }.toTypedArray())
}.sortedBy { issue ->
    if ((data.demo || data.core == "Current") && data.agents.any {
        it.ticket == issue.id && (it.state == "working" || agentNeedsAttention(it))
    }) 0 else 1
}
fun visibleLanes(lane: String, query: String): List<String> =
    if (query.isBlank()) listOf(lane).filter { it in boardLanes } else boardLanes
fun agentNeedsAttention(agent: Agent): Boolean = agent.attention != null || agent.decision
fun agentPriority(agent: Agent): Int = when {
    agentNeedsAttention(agent) -> 0
    agent.state == "working" -> 1
    agent.state == "done" -> 2
    else -> 3
}
fun searchableAgents(data: Snapshot, query: String): List<Agent> = data.agents.filter {
    matches(query, it.name, it.app, it.ticket, data.issues.find { issue -> issue.id == it.ticket }?.title)
}.sortedBy(::agentPriority)
fun agentGroups(agents: List<Agent>): List<Pair<String, List<Agent>>> =
    listOf("Needs attention", "Working", "Done", "Idle").mapIndexedNotNull { priority, label ->
        val group = agents.filter { agentPriority(it) == priority }
        if (group.isEmpty()) null else label to group
    }
fun animateAgent(data: Snapshot, agent: Agent): Boolean = coreCurrent(data) && agent.state == "working"
fun githubCurrent(data: Snapshot): Boolean = data.demo || data.github == "Current"
fun coreCurrent(data: Snapshot): Boolean = data.demo || data.core == "Current"

// A prior foreground visit or manual refresh cannot authorize a new review.
fun snapshotVerified(live: Boolean, foreground: Boolean, visit: Int, refresh: Int,
    verifiedVisit: Int, verifiedRefresh: Int, error: String?): Boolean =
    live && foreground && visit == verifiedVisit && refresh == verifiedRefresh && error == null

// Retained snapshots are display-only until this foreground visit is verified.
// Never retain or expose the prior review payload as an actionable request.
fun dashboardSnapshot(snapshot: Snapshot?, verified: Boolean): Snapshot? {
    if (snapshot == null || verified || snapshot.demo) return snapshot
    fun cached(state: String) = if (state == "Current") "Cached" else state
    return snapshot.copy(linear = cached(snapshot.linear), github = cached(snapshot.github),
        core = cached(snapshot.core), approvalsEnabled = false, approvals = emptyList(),
        terminalViewEnabled = false, agents = snapshot.agents.map { it.copy(terminalRef = null, attentionRefs = emptyList(), structuredReports = emptyList(), decision = it.decision && !it.structuredDecisionOnly) },
        prs = snapshot.prs.map { it.copy(attentionRefs = emptyList()) })
}
fun attentionCount(data: Snapshot): Int = attentionEntries(data).size
fun attentionPartial(data: Snapshot): Boolean = !data.demo &&
    (data.core != "Current" || data.github !in setOf("Current", "Not configured"))
fun integrationSummary(data: Snapshot): String = when {
    data.demo -> "Demo"
    listOf(data.linear, data.github, data.core).all { it == "Current" } -> "All current"
    data.linear == "Current" && data.core == "Current" && data.github == "Not configured" -> "GitHub not set up"
    else -> "Partial sync"
}
fun lastUpdated(value: String, zone: ZoneId = ZoneId.systemDefault()): String? = try {
    DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).withZone(zone).format(Instant.parse(value))
} catch (_: Exception) { null }
fun agentDisplayName(name: String): String = name.replace(Regex("\\s*/\\s*1$"), "")
fun humanState(state: String): String = when (state) {
    "blocked" -> "Needs you"
    "working" -> "Working"
    "done" -> "Done"
    "idle" -> "Idle"
    "error" -> "Error"
    else -> state.replaceFirstChar { it.uppercase() }
}

fun agentTicketSummary(agent: Agent): String = when {
    agent.unmatched -> "Reported ticket not in visible snapshot"
    agent.ticketReport == "unavailable" -> "Ticket details unavailable"
    agent.ticketReport == "none" -> "No current ticket"
    agent.ticketReport in setOf("legacy", "stale", "invalid") -> "Current ticket unknown"
    else -> "No ticket reported"
}
fun agentAssignmentGuidance(agent: Agent): String? =
    if (agent.ticketReport in setOf("legacy", "stale", "invalid"))
        agent.lastReportedTicket?.let { "Last reported: $it · Awaiting current assignment report" }
            ?: "Awaiting current assignment ticket report"
    else null

fun agentReviewGuidance(agent: Agent): String? = when {
    agent.attention == "Approval requested" -> "Open this agent in Herdr Mobile to review and approve or deny."
    agent.attention == "Question" -> "Open this agent in Herdr Mobile to answer."
    agent.attention == "Auth needed" -> "Open this agent in Herdr Mobile to authenticate."
    agent.decision -> "Open this agent in Herdr Mobile to review the decision."
    agentNeedsAttention(agent) -> "Open this agent in Herdr Mobile to inspect."
    else -> null
}

// Keep the provider's last-known state visibly distinct from fresh CI and PR status.
fun prStateLabel(pr: Pull, current: Boolean): String {
    val state = if (pr.draft) "Draft" else pr.state.lowercase().replaceFirstChar { it.uppercase() }
    return if (current) state else "Last seen: $state"
}
fun prCiLabel(pr: Pull, current: Boolean): String =
    if (current) "CI: ${pr.checks.lowercase()}" else "CI cached"

// Do not repeat an explicitly linked ticket when the identical identifier is already
// shown in the title. A title alone is never used to establish a ticket association.
fun prCardMetadata(pr: Pull): String =
    pr.project + (pr.ticket?.takeUnless { pr.title.startsWith("$it:") }?.let { " · $it" } ?: "")
