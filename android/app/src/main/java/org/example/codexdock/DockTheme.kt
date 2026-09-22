package org.example.codexdock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val DockColors = darkColorScheme(
    primary = Color(0xFF8CD5FF), onPrimary = Color(0xFF171717),
    primaryContainer = Color(0xFF18394D), onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFFBAA5FF), onSecondary = Color(0xFF202020),
    secondaryContainer = Color(0xFF302641), onSecondaryContainer = Color(0xFFEAEAEA),
    tertiary = Color(0xFF8ED7B3), onTertiary = Color(0xFF202020),
    background = Color(0xFF080C14), onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF111824), onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF1A2433), onSurfaceVariant = Color(0xFFCCCCCC),
    outline = Color(0xFF526176), outlineVariant = Color(0xFF283447),
    surfaceContainer = Color(0xFF121B28), surfaceContainerLow = Color(0xFF101722),
    surfaceContainerHigh = Color(0xFF1A2433), surfaceContainerHighest = Color(0xFF222D3D)
)

@Composable
internal fun DockTheme(sessionOpen: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DockColors) {
        Box(Modifier.fillMaxSize().clipToBounds().background(DockColors.background).drawBehind {
            drawRect(Brush.radialGradient(listOf(Color(0xFF6145A0).copy(alpha = .14f), Color.Transparent),
                center = Offset(size.width, 0f), radius = size.width * 1.25f))
            drawRect(Brush.radialGradient(listOf(Color(0xFF28648D).copy(alpha = .12f), Color.Transparent),
                center = Offset(0f, size.height), radius = size.width * 1.1f))
        }) {
            androidx.compose.foundation.Image(painter=androidx.compose.ui.res.painterResource(R.drawable.ic_watermark), contentDescription=null, alpha=LocalDockPreferences.current.logoAlpha, modifier=Modifier.align(Alignment { size, space, _ ->
                val center = space.height * if (sessionOpen) (1f / 6f) else (5f / 6f)
                IntOffset((space.width - size.width) / 2,
                    (center - size.height / 2f).roundToInt().coerceIn(0, (space.height - size.height).coerceAtLeast(0)))
            }).fillMaxWidth(.95f).aspectRatio(34f/28f))
            Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = DockColors.onSurface, content = content)
        }
    }
}

@Composable internal fun SettingsButton(onClick:()->Unit){
 IconButton(onClick=onClick){Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_settings),contentDescription="Einstellungen",tint=MaterialTheme.colorScheme.primary)}
}
internal fun consoleRows(entries:List<Entry>):List<List<Entry>>{
 val rows=mutableListOf<MutableList<Entry>>()
 for(entry in entries){
  val tool=entry.kind in listOf("commandExecution","fileChange")
  if(tool&&rows.lastOrNull()?.last()?.kind in listOf("commandExecution","fileChange"))rows.last().add(entry)
  else rows.add(mutableListOf(entry))
 }
 return rows
}
@Composable internal fun ToolGroup(texts:List<String>,onExpand:()->Unit){
 val prefs=LocalDockPreferences.current
 var expanded by rememberSaveable(prefs.expandTools){mutableStateOf(prefs.expandTools)}
 Column(Modifier.fillMaxWidth()){
  TextButton(onClick={expanded=!expanded;if(expanded)onExpand()},contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp),modifier=Modifier.fillMaxWidth().heightIn(min=40.dp)){
   Text(if(expanded)"⌄ " else "› ",color=MaterialTheme.colorScheme.onSurfaceVariant)
   Text(if(texts.size>1)"${texts.size} Werkzeugschritte" else texts.first().lineSequence().first().removePrefix("Befehl: "),modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontFamily=FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,fontSize=prefs.fontSize.sp)
  }
  if(expanded)texts.forEach{SelectionContainer{Text(it,modifier=Modifier.padding(start=12.dp,bottom=8.dp),fontFamily=FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,fontSize=prefs.fontSize.sp)}}
 }
}
