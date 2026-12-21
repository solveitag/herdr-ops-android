package com.solveitag.herdropsmobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TerminalScreenTest {
    private val ref = "a".repeat(64)
    private fun json(text: String = "Fictional screen", id: String = ref) =
        JSONObject().put("version", 1).put("ref", id).put("text", text)
            .put("complete", true).put("truncated", false).toString()

    @Test fun validatesResponseIdentityAndPlainText() {
        assertEquals("Fictional screen", parseTerminalScreen(json(), ref).text)
        for (invalid in listOf(json(id = "b".repeat(64)), json(text = "\u001b[31m"),
            json(text = "\u202Efake"), json(text = "a".repeat(16001)))) {
            try {
                parseTerminalScreen(invalid, ref)
                fail("Invalid response accepted")
            } catch (_: IllegalArgumentException) {}
        }
        assertFalse(validTerminalRef("../t7"))
        assertFalse(validTerminalRef(ref.uppercase()))
    }

    @Test fun terminalUsesActivityScreenshotPolicy() {
        // Terminal content now lives in the same Activity as the dashboard.
        assertTrue(shouldSecureWindow(live = true, settings = false, foreground = true, allowScreenshots = false))
        assertFalse(shouldSecureWindow(live = true, settings = false, foreground = true, allowScreenshots = true))
        assertTrue(shouldSecureWindow(live = true, settings = true, foreground = true, allowScreenshots = true))
        assertTrue(shouldSecureWindow(live = true, settings = false, foreground = false, allowScreenshots = true))
        assertFalse(shouldSecureWindow(live = false, settings = false, foreground = true, allowScreenshots = false))
    }

    @Test fun cachedSnapshotsCannotPreview() {
        val agent = Agent("t1", "Example", "Codex", "working", null, false, null, false, terminalRef = ref)
        val live = Snapshot(false, "", emptyList(), "Current", "Current", "Current", null, null,
            emptyList(), listOf(agent), emptyList(), terminalViewEnabled = true)
        assertTrue(canPreviewTerminal(live, agent))
        assertFalse(canPreviewTerminal(live.copy(terminalViewEnabled = false), agent))
        val cached = dashboardSnapshot(live, false)!!
        assertFalse(canPreviewTerminal(cached, cached.agents.first()))
        assertNull(cached.agents.first().terminalRef)
    }
}
