package com.solveitag.herdropsmobile

import org.json.JSONObject
import java.net.URI
import java.time.Instant

data class IssueLabel(val id: String, val name: String)
data class Issue(val id: String, val title: String, val project: String, val status: String,
                 val lane: String, val priority: Int, val url: String?, val completedAt: String? = null,
                 val labels: List<IssueLabel> = emptyList(), val labelsComplete: Boolean = false)
data class Agent(val id: String, val name: String, val app: String, val state: String,
                 val ticket: String?, val unmatched: Boolean, val attention: String?, val decision: Boolean,
                 val ticketReport: String = "not-reported", val terminalRef: String? = null,
                 val attentionRefs: List<String> = emptyList(), val lastReportedTicket: String? = null,
                 val structuredReports: List<StructuredReport> = emptyList(), val structuredDecisionOnly: Boolean = false,
                 val workspaceId: String? = null, val workspaceName: String? = null)

data class StructuredReport(val kind: String, val fields: List<Pair<String, String>>)

private fun parseStructuredReports(obj: JSONObject?): List<StructuredReport> {
    if (obj == null) return emptyList()
    fun JSONObject.exact(vararg names: String) = keys().asSequence().toSet() == names.toSet()
    fun plain(value: Any?, limit: Int = 160): String? = (value as? String)?.takeIf {
        it.length in 1..limit && it == it.trim() && it.all { c -> c.code in 32..126 && c != '<' && c != '>' }
    }
    return listOf("decision", "progress", "handoff").mapNotNull { kind ->
        val p = obj.optJSONObject(kind) ?: return@mapNotNull null
        fun field(key: String, n: Int = 160) = plain(p.opt(key), n)
        val fields = when (kind) {
            "decision" -> {
                if (!p.exact("question", "options", "recommendation", "reason")) return@mapNotNull null
                val options = p.optJSONArray("options") ?: return@mapNotNull null
                if (options.length() !in 2..3) return@mapNotNull null
                val values = (0 until options.length()).map { plain(options.opt(it), 100) ?: return@mapNotNull null }
                val rec = p.opt("recommendation") as? Int ?: return@mapNotNull null
                if (values.distinct().size != values.size || rec !in 1..values.size) return@mapNotNull null
                listOf("Question" to (field("question") ?: return@mapNotNull null)) +
                    values.mapIndexed { i, value -> (if (i+1 == rec) "Recommended option" else "Alternative") to value } +
                    listOf("Reason" to (field("reason") ?: return@mapNotNull null))
            }
            "progress" -> {
                if (!p.exact("state", "summary", "tests", "next")) return@mapNotNull null
                val state = field("state")?.takeIf { it in setOf("working", "blocked", "ready-for-review", "reported-complete") } ?: return@mapNotNull null
                val tests = field("tests")?.takeIf { it in setOf("passed", "failed", "not-run", "unknown") } ?: return@mapNotNull null
                listOf("Reported status" to state.replace('-', ' '), "Progress" to (field("summary") ?: return@mapNotNull null),
                    "Tests (agent reported)" to tests.replace('-', ' '), "Next" to (field("next") ?: return@mapNotNull null))
            }
            else -> {
                if (!p.exact("recipient", "summary", "verification", "next")) return@mapNotNull null
                listOf("Intended recipient" to (field("recipient", 80) ?: return@mapNotNull null),
                    "Handoff" to (field("summary") ?: return@mapNotNull null),
                    "Verification (agent reported)" to (field("verification") ?: return@mapNotNull null),
                    "Next" to (field("next") ?: return@mapNotNull null))
            }
        }
        StructuredReport(kind, fields)
    }
}

data class Pull(val number: Int, val title: String, val project: String, val ticket: String?,
                val state: String, val draft: Boolean, val checks: String, val review: String,
                val mergeable: String, val url: String?, val attentionRefs: List<String> = emptyList(), val closedAt: String? = null)
data class Approval(val id: String, val app: String, val name: String, val cwd: String,
                    val session: String, val details: String, val reviewable: Boolean = true,
                    val attentionRefs: List<String> = emptyList())
data class Snapshot(
    val demo: Boolean, val collectedAt: String, val projects: List<String>, val linear: String,
    val github: String, val core: String, val linearAt: String?, val githubAt: String?,
    val issues: List<Issue>, val agents: List<Agent>, val prs: List<Pull>,
    val approvalsEnabled: Boolean = false, val approvals: List<Approval> = emptyList(),
    val terminalViewEnabled: Boolean = false, val activityScope: String? = null,
    val coreActivity: CoreActivityFeed? = null,
    val reportingVersion: Int = 0, val githubProject: String? = null,
    val savedHistory: SavedHistory? = null
)

private fun JSONObject.optional(key: String): String? =
    if (isNull(key)) null else getString(key)
private fun JSONObject.reportDate(key: String): String? =
    (opt(key) as? String)?.takeIf { it.length <= 40 && runCatching { Instant.parse(it) }.isSuccess }
private fun JSONObject.rows(key: String, max: Int): List<JSONObject> {
    val array = getJSONArray(key)
    require(array.length() <= max)
    return (0 until array.length()).map { array.getJSONObject(it) }
}

// Optional on older bridges. Invalid or ambiguous reference metadata is never actionable.
private fun JSONObject.attentionRefs(): List<String> {
    val a = optJSONArray("attentionRefs") ?: return emptyList()
    if (a.length() > 4) return emptyList()
    val refs = (0 until a.length()).map { a.opt(it) as? String ?: return emptyList() }
    return refs.takeIf { it.distinct().size == it.size && it.all(::validTerminalRef) } ?: emptyList()
}

fun safeLink(raw: String?, host: String): String? {
    if (raw == null || raw.length > 2048) return null
    return try {
        val u = URI(raw)
        if (u.scheme != "https" || u.host != host || u.userInfo != null || u.port != -1 ||
            u.query != null || u.fragment != null) null
        else if (host == "linear.app" && Regex("/[A-Za-z0-9_-]+/issue/[A-Z][A-Z0-9]{1,11}-[0-9]+(/[A-Za-z0-9_-]+)?").matches(u.rawPath)) raw
        else if (host == "github.com" && Regex("/[a-z0-9-]+/[a-z0-9._-]+/pull/[0-9]+").matches(u.rawPath)) raw
        else null
    } catch (_: Exception) { null }
}

fun parseSnapshot(raw: String): Snapshot {
    val j = JSONObject(raw)
    require(j.getInt("version") == 1)
    val projects = j.getJSONArray("projects").let { a ->
        require(a.length() <= 20); (0 until a.length()).map { a.getString(it) }
    }
    val demo = j.getBoolean("demo")
    val issues = j.rows("issues", 10000).map {
        val id = it.getString("id")
        val url = if (demo) null else safeLink(it.optional("url"), "linear.app")
            ?.takeIf { link -> URI(link).rawPath.split("/").getOrNull(3) == id }
        val rawLabels = it.optJSONArray("labels")
        val labels = (0 until minOf(rawLabels?.length() ?: 0, 32)).mapNotNull { index ->
            val row = rawLabels?.optJSONObject(index) ?: return@mapNotNull null
            val key = row.opt("id") as? String ?: return@mapNotNull null
            val name = row.opt("name") as? String ?: return@mapNotNull null
            if (!Regex("[A-Za-z0-9_-]{1,80}").matches(key) || name.isBlank() ||
                name.codePointCount(0, name.length) > 120 || name.any { c -> c.code < 32 || c.code in 127..159 }) null
            else IssueLabel(key, name)
        }.distinctBy { row -> row.id }
        val complete = it.opt("labelsComplete") == true && rawLabels != null && rawLabels.length() == labels.size
        Issue(id, it.getString("title"), it.getString("project"),
            it.getString("status"), it.getString("lane"), it.getInt("priority"), url, it.reportDate("completedAt"), labels, complete)
    }
    val terminalViewEnabled = !demo && j.optBoolean("terminalViewEnabled", false)
    val agents = j.rows("agents", 1000).map {
        // Old bridge snapshots have no turn-bound evidence. Keep their reported ID historical.
        val rawTicket = it.optional("ticket")?.takeIf { id -> issues.any { issue -> issue.id == id } }
        val rawReport = it.optString("ticketReport", "not-reported")
        val report = when {
            demo -> rawReport
            rawReport == "current" -> "current"
            rawReport == "current-none" -> "none"
            rawReport == "none" -> "legacy"
            rawReport in setOf("unavailable", "legacy", "stale", "invalid") -> rawReport
            rawTicket != null || rawReport == "reported" -> "legacy"
            else -> "not-reported"
        }
        val currentTicket = rawTicket?.takeIf { demo || report == "current" }
        val historical = it.optional("lastReportedTicket")?.takeIf { id -> issues.any { issue -> issue.id == id } }
            ?: rawTicket?.takeIf { report == "legacy" || report == "stale" }
        val structured = if (!demo && currentTicket != null && report == "current" &&
            j.getString("core") == "Current" && j.getString("linear") == "Current" &&
            it.getString("app") in setOf("codex", "claude-code"))
            parseStructuredReports(it.optJSONObject("structuredReports")) else emptyList()
        Agent(it.getString("id"), it.getString("name"), it.getString("app"), it.getString("state"),
            currentTicket, it.getBoolean("unmatched") && (demo || report == "current"), it.optional("attention"), (it.getBoolean("decision") && !it.optBoolean("structuredDecision")) || structured.any { r -> r.kind == "decision" },
            report,
            if (terminalViewEnabled) it.optional("terminalRef")?.takeIf(::validTerminalRef) else null,
            if (!demo && j.getString("core") == "Current") it.attentionRefs() else emptyList(), historical, structured, it.optBoolean("structuredDecision"),
            it.optional("workspaceId")?.takeIf { id -> Regex("[0-9a-f]{64}").matches(id) },
            it.optional("workspaceName")?.takeIf { name -> name.length in 1..120 && name.none { c -> c.isISOControl() } })
    }
    val prs = j.rows("prs", 1000).map {
        val number = it.getInt("number")
        val url = if (demo) null else safeLink(it.optional("url"), "github.com")
            ?.takeIf { link -> URI(link).rawPath.substringAfterLast("/") == number.toString() }
        Pull(number, it.getString("title"), it.getString("project"), it.optional("ticket"),
            it.getString("state"), it.getBoolean("draft"), it.getString("checks"), it.getString("review"),
            it.getString("mergeable"), url, if (!demo && j.getString("github") == "Current") it.attentionRefs() else emptyList(), it.reportDate("closedAt"))
    }
    require(issues.all { it.project in projects } && prs.all { it.project in projects })
    val validHealth = setOf("Current", "Cached", "Unavailable", "Not configured", "Demo")
    require(listOf("linear", "github", "core").all { j.getString(it) in validHealth })
    val approvalsEnabled = !demo && j.optBoolean("approvalsEnabled", false)
    val approvals = if (approvalsEnabled && j.has("approvals")) j.rows("approvals", 8).map {
        val id = it.getString("id")
        require(Regex("[A-Za-z0-9_-]{32}").matches(id))
        val app = it.getString("app")
        require(app in setOf("Codex", "Claude Code"))
        val name = it.getString("name")
        val cwd = it.getString("cwd")
        val session = it.getString("session")
        val details = it.getString("details")
        // New bridges report pending, not a client-side time limit. Old
        // bridge snapshots can still use their legacy eligibility value.
        val reviewable = if (it.has("pending")) it.getBoolean("pending") else it.getInt("secondsLeft") in 1..60
        require(name.length in 1..80 && cwd.isNotEmpty() && session.isNotEmpty() &&
            details.length in 1..16384)
        Approval(id, app, name, cwd, session, details, reviewable, if (reviewable) it.attentionRefs() else emptyList())
    }.also { require(it.map { approval -> approval.id }.distinct().size == it.size) } else emptyList()
    return Snapshot(demo, j.getString("collectedAt"), projects, j.getString("linear"),
        j.getString("github"), j.getString("core"), j.optional("linearAt"), j.optional("githubAt"), issues, agents, prs, approvalsEnabled, approvals, terminalViewEnabled,
        j.optional("activityScope")?.takeIf { Regex("[0-9a-f]{64}").matches(it) },
        if (!demo && j.optional("activityScope")?.let { Regex("[0-9a-f]{64}").matches(it) } == true)
            parseCoreActivity(j.optJSONObject("coreActivity"), if (j.getString("linear") == "Current") issues else emptyList()) else null,
        if (j.optInt("reportingVersion") == 1 && j.has("githubProject") &&
            (j.isNull("githubProject") && prs.isEmpty() || j.optString("githubProject") in projects && prs.all { it.project == j.optString("githubProject") })) 1 else 0,
        (j.opt("githubProject") as? String)?.takeIf { it in projects },
        if (!demo && j.optional("activityScope")?.let { Regex("[0-9a-f]{64}").matches(it) } == true)
            parseSavedHistory(j.optJSONObject("savedHistory"), projects, (j.opt("githubProject") as? String)?.takeIf { it in projects }) else null)
}

fun matches(query: String, vararg fields: String?): Boolean =
    query.isBlank() || fields.any { it?.contains(query.trim(), ignoreCase = true) == true }

fun pullAttention(p: Pull, current: Boolean): List<String> {
    if (!current || p.state != "OPEN") return emptyList()
    return buildList {
        if (p.checks in setOf("FAILURE", "ERROR")) add("CI failed")
        if (p.review == "CHANGES_REQUESTED") add("Changes requested")
        if (p.mergeable == "CONFLICTING") add("Merge conflict")
        if (!p.draft && p.review == "REVIEW_REQUIRED") add("Review required")
    }
}

// Only an explicit session opt-in permits captures of foreground live data.
fun shouldSecureWindow(live: Boolean, settings: Boolean, foreground: Boolean, allowScreenshots: Boolean): Boolean =
    settings || !foreground || (live && !allowScreenshots)
