package org.example.codexdock

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MarkdownMessage(source: String) {
    val prefs=LocalDockPreferences.current
    val linkColor = MaterialTheme.colorScheme.primary
    var blocks by remember { mutableStateOf(listOf(MarkdownBlock(AnnotatedString(source)))) }
    // Parsing is off the UI thread; a newer streaming fragment cancels stale results.
    LaunchedEffect(source, linkColor) {
        blocks = withContext(Dispatchers.Default) { markdownBlocks(source, linkColor) }
    }
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = if(prefs.compact)4.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(if(prefs.compact)6.dp else 12.dp)) {
            blocks.forEach { block ->
                when {
                    block.rule -> HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                    block.code -> CodeBlock(block)
                    else -> {
                        val size=prefs.fontSize + when(block.heading){1->3;2->2;in 3..6->1;else->0}
                        val style = MaterialTheme.typography.bodyMedium.copy(fontFamily=FontFamily.Monospace,fontSize=size.sp,lineHeight=(size*1.45f).sp)

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if(prefs.compact)6.dp else 12.dp)) {
                            if (block.quote) Text("▎", color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                            Text(block.text, style = style, modifier = Modifier.weight(1f), color = if (block.quote) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(block: MarkdownBlock) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1400); copied = false } }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f), RoundedCornerShape(10.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(block.language.ifBlank { "Code" }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
            TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Code", block.text.text))); copied = true } }) { Text(if (copied) "Kopiert" else "Kopieren") }
        }
        Text(block.text, fontFamily = FontFamily.Monospace, fontSize=LocalDockPreferences.current.fontSize.sp, lineHeight=(LocalDockPreferences.current.fontSize*1.45f).sp, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp))
    }
}
