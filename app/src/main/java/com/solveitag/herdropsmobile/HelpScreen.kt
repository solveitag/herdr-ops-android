package com.solveitag.herdropsmobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class HelpOrigin { Settings, Health, Disconnected }

@Composable
internal fun HelpScreen(close: () -> Unit) {
    var expanded by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp).heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Help & setup", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = close) {
                            Icon(painterResource(R.drawable.ic_nav_close), contentDescription = "Close help")
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("Available offline. Commands are examples for your own Windows/WSL setup.",
                            Modifier.padding(4.dp), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(helpSections, key = { it.heading }) { section ->
                        val open = expanded == section.heading
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Row(Modifier.fillMaxWidth()
                                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                                .clickable(role = Role.Button) { expanded = if (open) null else section.heading }
                                .heightIn(min = 64.dp).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(section.heading, style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold)
                                    Text(section.summary, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(painterResource(R.drawable.ic_nav_chevron), contentDescription = null,
                                    modifier = Modifier.size(24.dp).rotate(if (open) 180f else 0f))
                            }
                            if (open) {
                                HorizontalDivider()
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    section.parts.forEach { part ->
                                        Text(part.text, style = MaterialTheme.typography.bodyMedium)
                                        part.command?.let { HelpCommandBlock(it) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpCommandBlock(command: HelpCommand) {
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(command.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            SelectionContainer {
                Text(command.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
            // Copy only built-in examples. Never copy the connected terminal,
            // pairing credentials, or other private data.
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(command.label, command.text))
                Toast.makeText(context, "Example copied", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.align(Alignment.End)) { Text("Copy") }
        }
    }
}
