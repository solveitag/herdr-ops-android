package com.solveitag.herdropsmobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SavedHistoryTest {
    private fun fixture() = JSONObject("""
        {"version":1,"status":"Saved","days":7,"events":[
          {"source":"Linear","key":"DEV-1","label":"DEV-1","project":"Atlas","ticket":"DEV-1",
           "field":"Status","before":"Queue","after":"In Progress","observedAt":"2026-12-19T11:58:00.000Z"},
          {"source":"Core","key":null,"label":"Example QA","project":"Atlas","ticket":"DEV-1",
           "field":"Status","before":"working","after":"done","observedAt":"2026-12-19T11:59:00.000Z"}
        ]}
    """.trimIndent())

    @Test fun savedHistoryRemainsSeparateFromLiveEvents() {
        val history = parseSavedHistory(fixture(), listOf("Atlas"), null)!!
        assertEquals("Saved", history.status)
        assertEquals(7, history.days)
        assertEquals(ActivitySource.Core, history.events.first().source)
        assertNull(history.events.first().key)
        val current = ActivityEvent(ActivitySource.Linear, "DEV-1", "DEV-1", "Atlas", "DEV-1",
            "Status", "Queue", "In Progress", "2026-12-19T11:58:10Z")
        val core = ActivityEvent(ActivitySource.Core, "native-id", "Example QA", "Atlas", "DEV-1",
            "Status", "working", "done", "2026-12-19T11:59:00Z")
        assertEquals(listOf(history.events.first()), savedActivity(history, listOf(current, core)))
    }

    @Test fun invalidHistoryDoesNotBecomeUsableOrBreakOlderBridges() {
        assertNull(parseSavedHistory(null, listOf("Atlas"), null))
        assertEquals("Unavailable", parseSavedHistory(fixture(), listOf("Other"), null)!!.status)
        val modified = fixture()
        modified.getJSONArray("events").getJSONObject(1).put("key", "native-id")
        assertEquals("Unavailable", parseSavedHistory(modified, listOf("Atlas"), null)!!.status)
        val invalid = fixture()
        invalid.getJSONArray("events").getJSONObject(1).put("after", "other")
        assertTrue(parseSavedHistory(invalid, listOf("Atlas"), null)!!.events.isEmpty())
        val off = JSONObject("""{"version":1,"status":"Off","days":0,"events":[]}""")
        assertEquals("Off", parseSavedHistory(off, listOf("Atlas"), null)!!.status)
    }
}
