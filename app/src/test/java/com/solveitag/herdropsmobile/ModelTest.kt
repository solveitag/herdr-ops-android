package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun linksRejectWrongHostOrCredentials() {
        assertEquals("https://linear.app/atlas/issue/ENG-1/hello", safeLink("https://linear.app/atlas/issue/ENG-1/hello", "linear.app"))
        assertNull(safeLink("https://linear.app.evil.test/atlas/issue/ENG-1", "linear.app"))
        assertNull(safeLink("https://user@linear.app/atlas/issue/ENG-1", "linear.app"))
        assertNull(safeLink("http://linear.app/atlas/issue/ENG-1", "linear.app"))
        assertNull(safeLink("https://linear.app/atlas/issue/ENG-1?token=secret", "linear.app"))
        assertNull(safeLink("https://github.com/org/repo/issues/1", "github.com"))
    }
    @Test fun staleCIIsNotAttention() {
        val p = Pull(1, "Example", "Atlas", "ENG-1", "OPEN", false, "FAILURE", "REVIEW_REQUIRED", "MERGEABLE", null)
        assertEquals(listOf("CI failed", "Review required"), pullAttention(p, true))
        assertTrue(pullAttention(p, false).isEmpty())
        assertTrue(pullAttention(p.copy(state = "MERGED"), true).isEmpty())
    }
    @Test fun screenshotPreferenceDoesNotExposeSettingsOrBackground() {
        for (live in listOf(false, true)) for (allow in listOf(false, true)) {
            assertTrue(shouldSecureWindow(live, true, true, allow))
            assertTrue(shouldSecureWindow(live, false, false, allow))
        }
        assertTrue(shouldSecureWindow(true, false, true, false))
        assertFalse(shouldSecureWindow(true, false, true, true))
        assertFalse(shouldSecureWindow(false, false, true, false))
    }
    @Test fun searchesFields() {
        assertTrue(matches("eng-1", "Example", "ENG-101"))
        assertTrue(matches("product engineering", "Product Engineering", null))
        assertFalse(matches("other", "Example", null))
    }
    @Test fun nativeApprovalsAreExplicitAndNeverAvailableInDemo() {
        val j = org.json.JSONObject("""{"version":1,"demo":false,"collectedAt":"2026-01-01T00:00:00Z","projects":[],"linear":"Unavailable","github":"Unavailable","core":"Current","issues":[],"agents":[],"prs":[],"approvalsEnabled":true}""")
        val request = org.json.JSONObject().put("id", "a".repeat(32)).put("app", "Codex")
            .put("name", "Example").put("cwd", "/fictional").put("session", "example")
            .put("details", """{"command":"printf fictional"}""").put("secondsLeft", 42)
        j.put("approvals", org.json.JSONArray().put(request))
        val parsed = parseSnapshot(j.toString())
        assertTrue(parsed.approvalsEnabled)
        assertEquals(1, attentionCount(parsed))
        assertEquals(request.getString("details"), parsed.approvals.single().details)
        assertTrue(parsed.approvals.single().reviewable)
        request.put("secondsLeft", 0)
        assertFalse(parseSnapshot(j.toString()).approvals.single().reviewable)
        request.put("pending", true)
        assertTrue(parseSnapshot(j.toString()).approvals.single().reviewable)
        request.remove("secondsLeft")
        assertTrue(parseSnapshot(j.toString()).approvals.single().reviewable)
        request.put("pending", false)
        assertFalse(parseSnapshot(j.toString()).approvals.single().reviewable)
        request.put("pending", true)
        assertTrue(parseSnapshot(j.put("demo", true).toString()).approvals.isEmpty())
        j.put("demo", false).put("approvalsEnabled", false)
        assertTrue(parseSnapshot(j.toString()).approvals.isEmpty())
        j.put("approvalsEnabled", true).put("approvals", org.json.JSONArray().put(request).put(request))
        assertThrows(IllegalArgumentException::class.java) { parseSnapshot(j.toString()) }
    }
    @Test fun currentAssignmentOnlyUsesFreshScopedTicket() {
        val j = org.json.JSONObject("""{"version":1,"demo":false,"collectedAt":"2026-01-01T00:00:00Z","projects":["Atlas"],"linear":"Current","github":"Unavailable","core":"Current","issues":[],"agents":[],"prs":[]}""")
        val issue = org.json.JSONObject("""{"id":"ENG-1","title":"New title","project":"Atlas","status":"In Progress","lane":"In Progress","priority":2}""")
        val agent = org.json.JSONObject("""{"id":"fictional/1","name":"Example","app":"Codex","state":"working","ticket":"ENG-1","unmatched":false,"attention":null,"decision":false,"ticketReport":"reported"}""")
        j.put("issues", org.json.JSONArray().put(issue)).put("agents", org.json.JSONArray().put(agent))
        assertNull(parseSnapshot(j.toString()).agents.single().ticket)
        assertEquals("ENG-1", parseSnapshot(j.toString()).agents.single().lastReportedTicket)
        agent.put("ticketReport", "current")
        val parsed = parseSnapshot(j.toString())
        assertEquals("ENG-1", parsed.agents.single().ticket)
        assertEquals("New title", parsed.issues.single().title)
        agent.put("ticket", "ENG-99")
        assertNull(parseSnapshot(j.toString()).agents.single().ticket)
        agent.put("ticket", org.json.JSONObject.NULL).put("ticketReport", "none")
        assertEquals("legacy", parseSnapshot(j.toString()).agents.single().ticketReport)
        agent.put("ticketReport", "current-none")
        assertEquals("none", parseSnapshot(j.toString()).agents.single().ticketReport)
    }
    @Test fun optionalAttentionRefsAreCurrentAndValidated() {
        val j = org.json.JSONObject("""{"version":1,"demo":false,"collectedAt":"2026-01-01T00:00:00Z","projects":[],"linear":"Unavailable","github":"Unavailable","core":"Current","issues":[],"agents":[],"prs":[]}""")
        val row = org.json.JSONObject("""{"id":"fictional/1","name":"Example","app":"Codex","state":"blocked","ticket":null,"unmatched":false,"attention":"Question","decision":false}""")
        j.put("agents", org.json.JSONArray().put(row))
        assertTrue(parseSnapshot(j.toString()).agents.single().attentionRefs.isEmpty())
        val ref = "a".repeat(64)
        row.put("attentionRefs", org.json.JSONArray().put(ref))
        assertEquals(listOf(ref), parseSnapshot(j.toString()).agents.single().attentionRefs)
        row.put("attentionRefs", org.json.JSONArray().put(ref).put(ref))
        assertTrue(parseSnapshot(j.toString()).agents.single().attentionRefs.isEmpty())
        row.put("attentionRefs", org.json.JSONArray().put("invalid"))
        assertTrue(parseSnapshot(j.toString()).agents.single().attentionRefs.isEmpty())
        row.put("attentionRefs", org.json.JSONArray().put(ref))
        j.put("core", "Cached")
        assertTrue(parseSnapshot(j.toString()).agents.single().attentionRefs.isEmpty())
    }

    @Test fun structuredReportsRequireCurrentScopeAndValidatePayloads() {
        val j = org.json.JSONObject("""{"version":1,"demo":false,"collectedAt":"2026-01-01T00:00:00Z","projects":["Atlas"],"linear":"Current","github":"Not configured","core":"Current","issues":[{"id":"ENG-1","title":"Example","project":"Atlas","status":"Todo","lane":"Queue","priority":2}],"agents":[{"id":"t1","name":"Example","app":"codex","state":"working","ticket":"ENG-1","unmatched":false,"decision":true,"structuredDecision":true,"ticketReport":"current","structuredReports":{"decision":{"question":"Choose approach?","options":["Queue","Inline"],"recommendation":1,"reason":"Timeout risk"},"progress":{"state":"ready-for-review","summary":"Example","tests":"passed","next":"Review"},"handoff":{"recipient":"Review","summary":"Example","verification":"Tests passed","next":"Review"}}}],"prs":[]}""")
        val parsed = parseSnapshot(j.toString())
        assertEquals(listOf("decision","progress","handoff"), parsed.agents.single().structuredReports.map { it.kind })
        assertTrue(parsed.agents.single().decision)
        assertTrue(dashboardSnapshot(parsed,false)!!.agents.single().structuredReports.isEmpty())
        assertFalse(dashboardSnapshot(parsed,false)!!.agents.single().decision)
        j.put("linear","Cached")
        assertTrue(parseSnapshot(j.toString()).agents.single().structuredReports.isEmpty())
        j.put("linear","Current")
        j.getJSONArray("agents").getJSONObject(0).getJSONObject("structuredReports").getJSONObject("decision").put("recommendation",99)
        assertEquals(listOf("progress","handoff"), parseSnapshot(j.toString()).agents.single().structuredReports.map { it.kind })
        assertFalse(parseSnapshot(j.toString()).agents.single().decision)
    }
}
