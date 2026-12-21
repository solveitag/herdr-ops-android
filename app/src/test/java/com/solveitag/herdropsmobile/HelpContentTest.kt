package com.solveitag.herdropsmobile

import org.junit.Assert.*
import org.junit.Test

class HelpContentTest {
    private val commands = helpSections.flatMap { section -> section.parts.mapNotNull { it.command } }
    @Test fun setupUsesTrustedSupervisorAndPortOnly() {
        val setup = helpSections.first()
        val start = commands.single { it.label == "WSL: start bridge" }.text
        assertEquals(18765, DEFAULT_BRIDGE_PORT)
        assertTrue(start.startsWith("bash bridge/run-supervised.sh "))
        assertTrue(start.contains("YOUR_WINDOWS_USER"))
        assertTrue(start.contains("--windows-core"))
        assertFalse(start.contains("server.py"))
        assertTrue(setup.parts.any { it.text.contains("Set Local port to $DEFAULT_BRIDGE_PORT") })
        assertTrue(setup.parts.any { it.text.contains("Remember this phone") })
        assertTrue(setup.parts.any { it.text.contains("10 minutes") })
    }

    @Test fun troubleshootingUsesFixedLocalExamples() {
        val urls = commands.filter { "http://" in it.text }
        assertEquals(2, urls.size)
        urls.forEach { assertTrue(it.text.contains("http://127.0.0.1:$DEFAULT_BRIDGE_PORT/v1/snapshot")) }
        assertTrue(commands.any { it.text == "python3 bridge/pairing.py status" })
        assertTrue(commands.any { it.text == "python3 bridge/pairing.py enroll" })
        assertTrue(commands.any { it.text == "python3 bridge/pairing.py revoke" })
    }

    @Test fun guidanceDoesNotConfuseNormalUpdateWithRevocation() {
        assertTrue(helpSections.map { it.heading }.distinct().size == helpSections.size)
        val update = helpSections.last().parts.joinToString(" ") { it.text }
        assertTrue(update.contains("Do not uninstall or clear app data for a normal update"))
        assertTrue(update.contains("does not revoke host trust"))
        val reconnect = helpSections[1].parts.joinToString(" ") { it.text }
        assertTrue(reconnect.contains("without another code"))
    }
}
