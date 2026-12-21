package com.solveitag.herdropsmobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

data class TerminalScreen(val text: String, val complete: Boolean, val truncated: Boolean)
fun validTerminalRef(ref: String): Boolean = Regex("[0-9a-f]{64}").matches(ref)

fun parseTerminalScreen(raw: String, expectedRef: String): TerminalScreen {
    require(validTerminalRef(expectedRef))
    val j = JSONObject(raw)
    require(j.getInt("version") == 1 && j.getString("ref") == expectedRef)
    val value = j.get("text")
    require(value is String && value.codePointCount(0, value.length) <= 16000 &&
        !value.any { it.isISOControl() && it != '\n' && it != '\t' || Character.getType(it) == Character.FORMAT.toInt() })
    val complete = j.get("complete")
    val truncated = j.get("truncated")
    require(complete is Boolean && truncated is Boolean && !(complete && truncated))
    return TerminalScreen(value, complete, truncated)
}

fun canPreviewTerminal(data: Snapshot, agent: Agent): Boolean =
    data.demo || (data.core == "Current" && data.terminalViewEnabled && agent.terminalRef?.let(::validTerminalRef) == true)

// Render inside the primary Activity window, governed by the shared screenshot policy.
@Composable
fun TerminalViewer(agent: Agent, demo: Boolean, port: Int, key: String?,
    captureAllowed: Boolean, close: () -> Unit, openHerdr: () -> Unit) {
    BackHandler(onBack = close)
    val ref = agent.terminalRef
    var screen by remember(ref, key, agent.id) { mutableStateOf<TerminalScreen?>(null) }
    var status by remember(ref, key, agent.id) { mutableStateOf("Connecting…") }
    LaunchedEffect(ref, port, key, demo, agent.id) {
        if (demo) {
            screen = TerminalScreen("Example agent (fictional)\n\n> Checking project changes\n  Reading example files\n  Running fictional tests\n\n  3 tests passed\n  Preparing summary", true, false)
            status = "Demo screen"
            return@LaunchedEffect
        }
        if (ref == null || key == null) return@LaunchedEffect
        while (true) {
            try {
                if (screen != null) status = "Refreshing last screen…"
                screen = fetchTerminal(port, key, ref)
                status = "Current screen"
            } catch (e: CancellationException) {
                throw e
            } catch (_: PairingException) {
                screen = null
                status = "Pairing expired"
                return@LaunchedEffect
            } catch (_: Exception) {
                screen = null
                status = "Screen unavailable. Waiting for the current agent."
            }
            delay(3000)
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(agentDisplayName(agent.name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(agent.app + " · " + humanState(agent.state), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = close) { Text("Close") }
            }
            Text("Read-only terminal preview", style = MaterialTheme.typography.labelLarge)
            Text(if (captureAllowed) "Screenshots enabled in app" else "Screenshots blocked",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (agent.ticket != null) Text("Ticket: " + agent.ticket, style = MaterialTheme.typography.bodySmall)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(Modifier.weight(1f).fillMaxWidth(), color = Color(0xFF101820), contentColor = Color(0xFFDCE8EF)) {
                val current = screen
                if (current == null) Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text("No current screen")
                } else Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(current.text.ifEmpty { "(Empty screen)" }, fontFamily = FontFamily.Monospace, softWrap = false,
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFFDCE8EF))
                }
            }
            if (screen?.complete == false) Text("Partial screen. Some output may be missing.", style = MaterialTheme.typography.bodySmall)
            Text("Current screen only. No keyboard or command input.", style = MaterialTheme.typography.bodySmall)
            if (!demo) OutlinedButton(onClick = { close(); openHerdr() }, modifier = Modifier.fillMaxWidth()) { Text("Open Herdr to interact") }
        }
    }
}
