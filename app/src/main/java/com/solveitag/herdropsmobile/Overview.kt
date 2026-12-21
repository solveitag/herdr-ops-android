package com.solveitag.herdropsmobile

// Read-only counts from the existing reduced snapshot, never an independent provider query.
// A null count means unavailable, not zero. A cached count is explicitly last observed.
data class OverviewMetric(val label: String, val count: Int?, val state: String) {
    val value: String get() = when {
        count == null -> state
        state == "Cached" -> "$count (last seen)"
        else -> count.toString()
    }
}
data class OverviewSection(val title: String, val source: String, val metrics: List<OverviewMetric>)
data class EngineeringOverview(val projects: OverviewMetric, val sections: List<OverviewSection>)

fun engineeringOverview(data: Snapshot, verified: Boolean): EngineeringOverview {
    // Defensive conversion ensures even a caller passing an unverified raw snapshot cannot show live counts.
    val shown = dashboardSnapshot(data, verified)!!
    fun state(source: String) = if (shown.demo) "Demo" else source
    fun metric(label: String, source: String, count: Int, currentOnly: Boolean = false): OverviewMetric {
        val health = state(source)
        return OverviewMetric(label, count.takeIf { health in setOf("Current", "Demo") ||
            (health == "Cached" && !currentOnly) }, if (health == "Cached" && currentOnly) "Not current" else health)
    }
    val open = shown.prs.filter { it.state == "OPEN" }
    val attention = attentionEntries(shown)
    val approvalMetric = when {
        shown.demo -> OverviewMetric("Pending command requests", null, "Not simulated")
        !verified -> OverviewMetric("Pending command requests", null, "Not current")
        !shown.approvalsEnabled -> OverviewMetric("Pending command requests", null, "Not enabled")
        else -> OverviewMetric("Pending command requests", attention.count { it is AttentionEntry.Request }, "Current")
    }
    // Roster scope is the returned Core roster, not inferred per-project assignments.
    // Agent categories match the existing Agents view (attention takes priority over working).
    return EngineeringOverview(metric("Selected projects", shown.linear, shown.projects.size), listOf(
        OverviewSection("Needs attention", "Current targets only; categories may overlap", listOf(
            approvalMetric,
            metric("Agents needing attention", shown.core, attention.count { it is AttentionEntry.Person }, true),
            metric("Actionable open PRs", shown.github, attention.count { it is AttentionEntry.Review }, true)
        )),
        OverviewSection("Agents", "Herdr Core roster · ${state(shown.core)}", listOf(
            metric("Working", shown.core, shown.agents.count { agentPriority(it) == 1 }),
            metric("Needs attention", shown.core, shown.agents.count(::agentNeedsAttention)),
            metric("Done", shown.core, shown.agents.count { agentPriority(it) == 2 }),
            metric("Idle / other", shown.core, shown.agents.count { agentPriority(it) == 3 })
        )),
        OverviewSection("Ticket flow", "Selected Linear projects · ${state(shown.linear)}", boardLanes.map { lane ->
            metric(if (lane == "Done") "Done (last 7 days)" else laneLabel(lane), shown.linear,
                shown.issues.count { it.lane == lane })
        }),
        OverviewSection("Pull requests", "Configured GitHub repository · ${state(shown.github)}", listOf(
            metric("Open PRs", shown.github, open.size),
            metric("Reported failing CI", shown.github, open.count { it.checks in setOf("FAILURE", "ERROR") }),
            metric("Reported pending CI", shown.github, open.count { it.checks in setOf("PENDING", "EXPECTED") }),
            metric("Unknown CI status", shown.github, open.count { it.checks == "UNKNOWN" })
        ))
    ))
}
