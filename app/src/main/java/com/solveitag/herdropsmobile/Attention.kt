package com.solveitag.herdropsmobile

// A typed identity is only a same-session navigation target, never an approval.
data class AttentionTarget(val source: String, val identity: String)
sealed class AttentionEntry(val target: AttentionTarget, val refs: List<String>, val rank: Int) {
    class Request(val request: Approval) : AttentionEntry(
        AttentionTarget("approvals", request.id), request.attentionRefs, 0)
    class Person(val agent: Agent) : AttentionEntry(
        AttentionTarget("core", agent.id), agent.attentionRefs, when (agent.attention) {
            "Approval requested" -> 1
            "Question", "Auth needed" -> 2
            "Agent error" -> 3
            "Needs you" -> 4
            else -> 5
        })
    class Review(val pr: Pull) : AttentionEntry(
        AttentionTarget("github", pr.url ?: "${pr.project}:${pr.number}"), pr.attentionRefs,
        if (pr.checks in setOf("FAILURE", "ERROR") || pr.mergeable == "CONFLICTING") 6
        else if (pr.review == "CHANGES_REQUESTED") 7 else 8)
}

// Each row represents a current target, even when it carries several signals.
fun attentionEntries(data: Snapshot): List<AttentionEntry> = buildList<AttentionEntry> {
    if (data.approvalsEnabled && !data.demo) addAll(data.approvals.filter { it.reviewable }.map { AttentionEntry.Request(it) })
    if (coreCurrent(data)) addAll(data.agents.filter(::agentNeedsAttention).map { AttentionEntry.Person(it) })
    if (githubCurrent(data)) addAll(data.prs.filter { pullAttention(it, true).isNotEmpty() }.map { AttentionEntry.Review(it) })
}.sortedBy { it.rank }

fun attentionMatches(entry: AttentionEntry, data: Snapshot, query: String): Boolean = when (entry) {
    is AttentionEntry.Request -> matches(query, entry.request.app, entry.request.name)
    is AttentionEntry.Person -> matches(query, entry.agent.name, entry.agent.app, entry.agent.ticket,
        data.issues.singleOrNull { it.id == entry.agent.ticket }?.title, entry.agent.attention)
    is AttentionEntry.Review -> matches(query, entry.pr.title, entry.pr.ticket, "#${entry.pr.number}", entry.pr.project)
}

fun findAttention(data: Snapshot, target: AttentionTarget): AttentionEntry? =
    attentionEntries(data).singleOrNull { it.target == target }

// Every event in the notice must still be current and refer to a single,
// unambiguous target. Missing refs (including old bridges) fall back to the list.
fun resolveNotice(data: Snapshot, ids: Set<String>): AttentionTarget? {
    if (data.demo || ids.isEmpty() || ids.any { !validTerminalRef(it) }) return null
    val entries = attentionEntries(data)
    val hits = ids.map { id -> entries.singleOrNull { id in it.refs } ?: return null }
    return hits.first().target.takeIf { target ->
        hits.all { it.target == target } && entries.count { it.target == target } == 1
    }
}

// Only an explicit unique scoped ticket association connects these contexts.
// Cached PRs are not used as current review signals.
fun relatedPulls(data: Snapshot, agent: Agent): List<Pull> {
    if (!coreCurrent(data) || !githubCurrent(data) || agent.unmatched ||
        data.agents.count { it.id == agent.id } != 1 || data.linear !in setOf("Current", "Demo")) return emptyList()
    val issue = data.issues.singleOrNull { it.id == agent.ticket } ?: return emptyList()
    return data.prs.filter { it.ticket == issue.id && it.project == issue.project && it.state == "OPEN" }
}
