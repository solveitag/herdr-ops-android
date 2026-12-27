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
fun matchesLabel(issue: Issue, filter: String): Boolean = when (filter) {
    "all" -> true
    "none" -> issue.labelsComplete && issue.labels.isEmpty()
    "unknown" -> !issue.labelsComplete
    else -> issue.labels.any { "label:" + it.id == filter }
}
data class LabelSelection(val keys: Set<String> = emptySet(), val matchAll: Boolean = false)
fun toggleLabel(selection: LabelSelection, id: String): LabelSelection {
    val keys = when {
        id == "all" -> emptySet()
        id in selection.keys -> selection.keys - id
        id == "none" || id == "unknown" -> setOf(id)
        else -> selection.keys.filter { it.startsWith("label:") }.toSet() + id
    }
    return selection.copy(keys = keys)
}
fun matchesLabels(issue: Issue, selection: LabelSelection): Boolean =
    selection.keys.isEmpty() || if (selection.matchAll) selection.keys.all { matchesLabel(issue, it) }
        else selection.keys.any { matchesLabel(issue, it) }
fun labelOptions(issues: List<Issue>): List<Pair<String, String>> {
    val labels = issues.flatMap { it.labels }.distinctBy { it.id }
    val names = labels.groupingBy { it.name }.eachCount()
    return listOf("all" to "All labels", "none" to "No labels") +
        (if (issues.any { !it.labelsComplete }) listOf("unknown" to "Labels unknown") else emptyList()) +
        labels.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id })).map {
            "label:${it.id}" to if ((names[it.name] ?: 0) > 1) "${it.name} (${it.id.take(8)})" else it.name
        }
}
val prFilters = listOf("all" to "All PRs", "open" to "Open", "draft" to "Draft", "review" to "Review required",
    "failed" to "CI failed", "pending" to "CI pending", "approved" to "Approved", "changes" to "Changes requested",
    "conflicts" to "Conflicts", "unlinked" to "Unlinked", "merged" to "Merged", "closed" to "Closed")
fun prFilterNeedsCurrent(filter: String) = filter in setOf("review", "failed", "pending", "approved", "changes", "conflicts")
fun matchesPullFilter(p: Pull, filter: String, current: Boolean): Boolean {
    if (!current && prFilterNeedsCurrent(filter)) return false
    return when (filter) {
        "all" -> true
        "open" -> p.state == "OPEN"
        "draft" -> p.state == "OPEN" && p.draft
        "review" -> p.state == "OPEN" && !p.draft && p.review == "REVIEW_REQUIRED"
        "failed" -> p.state == "OPEN" && p.checks in setOf("FAILURE", "ERROR")
        "pending" -> p.state == "OPEN" && p.checks in setOf("PENDING", "EXPECTED")
        "approved" -> p.state == "OPEN" && p.review == "APPROVED"
        "changes" -> p.state == "OPEN" && p.review == "CHANGES_REQUESTED"
        "conflicts" -> p.state == "OPEN" && p.mergeable == "CONFLICTING"
        "unlinked" -> p.ticket == null
        "merged" -> p.state == "MERGED"
        "closed" -> p.state == "CLOSED"
        else -> false
    }
}
fun matchesPullSearch(p: Pull, query: String): Boolean =
    query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { term ->
        if (Regex("#?[0-9]+").matches(term)) p.number.toString() == term.removePrefix("#")
        else if (Regex("[A-Za-z][A-Za-z0-9]{1,11}-[0-9]+").matches(term)) p.ticket.equals(term, ignoreCase = true)
        else matches(term, p.title, p.ticket)
    }
fun boardIssues(data: Snapshot, project: String, query: String, labelFilter: LabelSelection = LabelSelection()): List<Issue> = data.issues.filter { issue ->
    (project == "All" || project == issue.project) &&
        matchesLabels(issue, labelFilter) &&
        matches(query, issue.id, issue.title, issue.project, *issue.labels.map { it.name }.toTypedArray(), *data.agents.filter { it.ticket == issue.id }.map { it.name }.toTypedArray())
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
    matches(query, it.name, it.app, it.ticket, it.workspaceName, data.issues.find { issue -> issue.id == it.ticket }?.title)
}.sortedBy(::agentPriority)
fun agentGroups(agents: List<Agent>): List<Pair<String, List<Agent>>> =
    listOf("Needs attention", "Working", "Done", "Idle").mapIndexedNotNull { priority, label ->
        val group = agents.filter { agentPriority(it) == priority }
        if (group.isEmpty()) null else label to group
    }
// IDs are opaque, stable across bridge refreshes and distinct across machines.
// Do not guess from a role, ticket project, or name on an older bridge.
fun agentWorkspaceOptions(agents: List<Agent>): List<Pair<String, String>> {
    val groups = agents.filter { it.workspaceId != null && it.workspaceName != null }.groupBy { it.workspaceId!! }
    val names = groups.mapValues { (_, rows) -> rows.mapNotNull { it.workspaceName }.distinct().singleOrNull() ?: "Workspace (name changing)" }
    val duplicates = names.values.groupingBy { it }.eachCount()
    return listOf("all" to "All workspaces") + names.entries.sortedWith(compareBy({ it.value.lowercase() }, { it.key })).map {
        it.key to (if ((duplicates[it.value] ?: 0) > 1) "${it.value} (${it.key.take(6)})" else it.value)
    } + if (agents.any { it.workspaceId == null || it.workspaceName == null }) listOf("unknown" to "Workspace unknown") else emptyList()
}
fun workspaceAgents(agents: List<Agent>, selected: String): List<Agent> = agents.filter {
    selected == "all" || if (selected == "unknown") it.workspaceId == null || it.workspaceName == null
    else it.workspaceName != null && it.workspaceId == selected
}
fun workspaceAgentGroups(agents: List<Agent>, options: List<Pair<String, String>>): List<Pair<String, List<Agent>>> =
    options.filter { it.first != "all" }.mapNotNull { (id, name) ->
        val rows = workspaceAgents(agents, id).sortedBy(::agentPriority)
        if (rows.isEmpty()) null else name to rows
    }

fun approvalCapabilityMessage(data: Snapshot): String? = when {
    data.demo -> null
    data.core != "Current" -> "Approval availability is not verified. Refresh the connection."
    !data.approvalsEnabled -> "Command approvals are disabled on the bridge. Native permission requests require the original agent terminal."
    data.approvals.isEmpty() -> "Command approvals enabled. No pending supported command requests. Native permission requests require the original agent terminal."
    else -> "Review the pending command requests below. Other native permission requests require the original agent terminal."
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
    agent.attention == "Approval requested" -> "Native permission request. Review the actual prompt and approve or deny in the original agent terminal. Supported command approvals are separate."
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

// Local view presets are display-only and do not capture searches or provider records.
data class SavedView(val project: String, val lane: String, val labels: LabelSelection, val prFilter: String)
fun validSavedView(view: SavedView, data: Snapshot): Boolean =
    (view.project == "All" || view.project in data.projects) && view.lane in boardLanes &&
    view.prFilter in prFilters.map { it.first } && view.labels.keys.size <= 100 &&
    view.labels.keys.all { key -> key in labelOptions(data.issues.filter { view.project == "All" || it.project == view.project }).map { it.first } && key != "all" } &&
    (view.labels.keys.none { it in setOf("none", "unknown") } || view.labels.keys.size == 1)

data class WorkspaceSummary(val id: String, val name: String, val agents: List<Agent>,
    val working: Int?, val attention: Int?, val linkedTickets: Int?, val linkedOpenPRs: Int?)
fun workspaceDashboard(data: Snapshot): List<WorkspaceSummary> =
    agentWorkspaceOptions(data.agents).filter { it.first != "all" }.map { (id, name) ->
        val agents = workspaceAgents(data.agents, id)
        val current = coreCurrent(data) && id != "unknown"
        val linearCurrent = data.demo || data.linear == "Current"
        val keys = agents.filter { data.demo || it.ticketReport == "current" }.mapNotNull { it.ticket }
            .filter { ticket -> data.issues.any { it.id == ticket } }.toSet()
        WorkspaceSummary(id, name, agents, if (current) agents.count { it.state == "working" } else null,
            if (current) agents.count { it.attention != null || it.decision || it.state in setOf("blocked", "error") } else null,
            if (current && linearCurrent) keys.size else null,
            if (current && linearCurrent && githubCurrent(data)) data.prs.count { it.state == "OPEN" && it.ticket in keys } else null)
    }
