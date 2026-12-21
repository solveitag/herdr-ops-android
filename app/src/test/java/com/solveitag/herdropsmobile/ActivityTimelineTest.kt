package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class ActivityTimelineTest {
    private val a = ActivityRow("ENG-1", "ENG-1", "Atlas", "ENG-1", mapOf("Status" to "Queue"))
    private fun sample(row: ActivityRow = a) = mapOf(ActivitySource.Linear to listOf(row))
    @Test fun baselineDedupGapAndScope() {
        var t = ActivityTimeline().observe("a", sample(), "1")
        assertTrue(t.events.isEmpty())
        val working = a.copy(fields = mapOf("Status" to "In Progress"))
        t = t.observe("a", sample(working), "2")
        assertEquals("Queue", t.events.single().before)
        assertEquals("In Progress", t.events.single().after)
        assertEquals("2", t.events.single().observedAt)
        assertEquals(t.events, t.observe("a", sample(working), "3").events)
        assertEquals(t.events, t.gap().observe("a", sample(), "4").events)
        assertEquals(t.events, t.observe("a", emptyMap(), "4").observe("a", sample(), "5").events)
        assertTrue(t.observe("b", sample(), "6").events.isEmpty())
        assertTrue(t.observe(null, sample(), "7").events.isEmpty())
        assertEquals(t.events, t.observe("a", mapOf(ActivitySource.Linear to listOf(a,a)), "8").observe("a", sample(), "9").events)
    }
    @Test fun requestDisappearanceAndLimit() {
        val request = ActivityRow("opaque", "Command request", null, null, emptyMap())
        var t = ActivityTimeline().observe("a", mapOf(ActivitySource.Requests to emptyList()), "1")
        t = t.observe("a", mapOf(ActivitySource.Requests to listOf(request)), "2")
        assertEquals("Pending request observed", t.events.single().after)
        t = t.observe("a", mapOf(ActivitySource.Requests to emptyList()), "3")
        assertEquals("No longer reported pending; outcome unknown", t.events.first().after)
        t = t.observe("a", sample(), "4")
        repeat(100) { i -> t = t.observe("a", sample(a.copy(fields = mapOf("Status" to i.toString()))), i.toString()) }
        assertEquals(80, t.events.size)
        assertEquals("99", t.events.first().after)
    }
    @Test fun sourcesAndPrivacy() {
        val request = Approval("opaque", "Codex", "Private name", "/private/path", "private session", "private command")
        val data = Snapshot(false, "time", listOf("Atlas"), "Cached", "Unavailable", "Current", null, null,
            listOf(Issue("ENG-1","private issue title","Atlas","Queue","Queue",1,null)),
            listOf(Agent("t1","QA","Codex","blocked","ENG-1",false,"Needs you",false,"unavailable")), emptyList(),
            true, listOf(request), activityScope="a".repeat(64))
        val samples = activitySamples(data)
        assertEquals(setOf(ActivitySource.Core, ActivitySource.Requests), samples.keys)
        assertFalse(samples.toString().contains("private"))
        assertEquals(mapOf("Status" to "blocked"), samples.getValue(ActivitySource.Core).single().fields)
        assertNull(samples.getValue(ActivitySource.Core).single().project)
    }
    @Test fun streamDedupAndCurrentContext() {
        val data = Snapshot(false, "time", listOf("Atlas"), "Current", "Current", "Current", null, null,
            listOf(Issue("ENG-1","Feature title","Atlas","In Progress","working",1,null)),
            listOf(Agent("t1","QA","Codex","done","ENG-1",false,null,false)),
            listOf(Pull(8,"PR title","Atlas","ENG-1","OPEN",false,"SUCCESS","APPROVED","MERGEABLE",null)),
            activityScope="a".repeat(64))
        val event = ActivityEvent(ActivitySource.Core, activityAgentKey("t1","Codex","QA"),"QA","Atlas","ENG-1",
            "Status","working","done","2026-12-19T17:12:00Z",1)
        val live = data.copy(coreActivity=CoreActivityFeed("Current",listOf(event)))
        assertEquals(listOf(event),displayedActivity(ActivityTimeline(events=listOf(event.copy(streamSerial=null))),live))
        assertFalse(activitySamples(live).getValue(ActivitySource.Core).single().fields.containsKey("Status"))
        assertEquals("Feature title",activityContext(event,live,true).issue?.title)
        assertEquals(8,activityContext(event,live,true).pulls.single().number)
        assertNull(activityContext(event,live.copy(linear="Cached"),true).issue)
        assertTrue(activityContext(event,live.copy(github="Cached"),true).pulls.isEmpty())
        assertNull(activityContext(event,live,false).issue)
        assertEquals("QA finished working",activityHeadline(event))
    }
    @Test fun compactCardsKeepObservedAndCurrentStatusDistinct() {
        val event = ActivityEvent(ActivitySource.Linear, "ENG-1", "ENG-1", "Atlas", "ENG-1",
            "Status", "In Review", "Done", "2026-12-19T17:12:00Z")
        val issue = Issue("ENG-1","Fictional feature","Atlas","Done","done",1,null)
        assertEquals("ENG-1",activityCardHeadline(event))
        assertEquals("In Review → Done",activityTransition(event))
        assertNull(activityCurrentIssueStatus(event,issue))
        assertEquals("Linear now: In Progress",activityCurrentIssueStatus(event,issue.copy(status="In Progress")))
        assertEquals("Linear now: Done",activityCurrentIssueStatus(event.copy(source=ActivitySource.Core),issue))
        val request = event.copy(source=ActivitySource.Requests, before=null, after="Pending request observed")
        assertNull(activityTransition(request))
        assertEquals("Pending request observed",activityCardHeadline(request))
    }
    @Test fun compactCoreStatusAndTime() {
        val event = ActivityEvent(ActivitySource.Core, "a", "QA agent", "Atlas", "ENG-1",
            "Status", "idle", "working", "2026-12-19T17:12:00Z", 1)
        assertEquals("QA agent", activityCardHeadline(event))
        assertEquals("Idle → Working", activityTransition(event))
        val zone = java.time.ZoneId.of("UTC")
        val now = java.time.Instant.parse("2026-12-19T17:30:00Z")
        assertFalse(activityTime(event.observedAt, now, zone).contains("2026"))
        assertTrue(activityTime("2026-12-18T17:12:00Z", now, zone).contains("2026"))
        val json = org.json.JSONObject("""{"status":"Unavailable","events":[],"reason":"Sequence gap"}""")
        assertEquals("Sequence gap", parseCoreActivity(json, emptyList())?.reason)
        json.put("reason","private diagnostic text")
        assertNull(parseCoreActivity(json, emptyList())?.reason)
    }
}
