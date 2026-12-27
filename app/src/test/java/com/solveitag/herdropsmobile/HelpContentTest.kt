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
        val reconnect = helpSections.single { it.heading == "Reconnect and restart" }.parts.joinToString(" ") { it.text }
        assertTrue(reconnect.contains("without another code"))
    }

    @Test fun combinedConsoleIsAnAlternativeAndStopUsesOnlyAppHome() {
        val setup = helpSections.first().parts.joinToString(" ") { it.text }
        val reconnect = helpSections.single { it.heading == "Reconnect and restart" }.parts.joinToString(" ") { it.text }
        val combined = commands.single { it.label == "WSL: combined desktop services and bridge" }.text
        val stop = commands.single { it.label == "WSL: stop combined services" }.text
        assertTrue(setup.contains("Do not run both startup methods"))
        assertTrue(setup.contains("never on the phone"))
        assertTrue(combined.startsWith("python3 scripts/services.py "))
        assertTrue(combined.contains("--bridge-repo /path/to/mobile-checkout"))
        assertEquals("python3 scripts/services.py --home /mnt/c/Users/YOUR_WINDOWS_USER/.config/herdr-app stop", stop)
        assertTrue(reconnect.contains("Normal shutdown does not revoke device trust"))
        assertTrue(reconnect.contains("do not force-close it"))
    }
    @Test fun independentBridgeAndConnectionEvidenceAreExplained() {
        val reconnect = helpSections.single { it.heading == "Reconnect and restart" }.parts.joinToString(" ") { it.text }
        val troubleshoot = helpSections.single { it.heading == "Troubleshoot connection" }.parts.joinToString(" ") { it.text }
        assertTrue(reconnect.contains("Independent / sign-in bridge"))
        assertTrue(reconnect.contains("never starts or stops"))
        assertTrue(troubleshoot.contains("cannot prove which component failed"))
        assertTrue(troubleshoot.contains("HTTP 503"))
        assertTrue(troubleshoot.contains("last failed step"))
    }
}
