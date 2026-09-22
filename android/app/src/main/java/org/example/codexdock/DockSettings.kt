package org.example.codexdock

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

internal data class DockPreferences(
 val fontSize:Float=11f, val compact:Boolean=true, val logoAlpha:Float=.10f,
 val expandTools:Boolean=false, val autoFollow:Boolean=true, val enterSends:Boolean=false,
 val reconnect:Boolean=true, val speechLanguage:String=""
){
 fun save(p:SharedPreferences){p.edit().putInt("appearanceVersion",2).putFloat("font",fontSize).putBoolean("compact",compact).putFloat("logo",logoAlpha).putBoolean("tools",expandTools).putBoolean("follow",autoFollow).putBoolean("enter",enterSends).putBoolean("reconnect",reconnect).putString("language",speechLanguage).apply()}
 companion object {
  fun load(p:SharedPreferences):DockPreferences {
   val version=p.getInt("appearanceVersion",0)
   val font=p.getFloat("font",11f)
   val logo=p.getFloat("logo",.10f)
   val migratedFont=if(version<2&&(font==10f||(version==0&&font==14f)))11f else font
   val migratedLogo=if(version<2&&(logo==.06f||(version==0&&logo==.04f))).10f else logo
   return DockPreferences(normalizeFontSize(migratedFont),p.getBoolean("compact",true),migratedLogo.coerceIn(0f,.3f),p.getBoolean("tools",false),p.getBoolean("follow",true),p.getBoolean("enter",false),p.getBoolean("reconnect",true),p.getString("language","").orEmpty()).also{it.save(p)}
  }
 }

}
internal val LocalDockPreferences=compositionLocalOf{DockPreferences()}
internal fun JSONObject.clean(key:String)=optString(key).takeUnless{it=="null"}.orEmpty()

@Composable internal fun SettingsPanel(
 prefs:DockPreferences,onPrefs:(DockPreferences)->Unit,onClose:()->Unit,
 sessionName:String?,model:String,effort:String,data:JSONObject?,usage:JSONObject?,
 supported:Boolean,connected:Boolean,busy:Boolean,message:String,
 brokerVersion:String,onRefresh:()->Unit,onCommand:(String)->Unit,
 updateStatus:String,updateBusy:Boolean,updateAvailable:Boolean,onCheck:()->Unit,onInstall:()->Unit,onAuto:()->Unit,onStopAuto:()->Unit,approvalAlerts:Boolean,onApprovalAlerts:(Boolean)->Unit
){
 Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
  Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onSurface){
   Column(Modifier.safeDrawingPadding()){
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){Text("Einstellungen",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f));TextButton(onClick=onClose){Text("Fertig")}}
    LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
     item{
      Text("Benachrichtigungen",style=MaterialTheme.typography.titleMedium)
      Toggle("Freigaben und Rückfragen im Hintergrund melden",approvalAlerts,onApprovalAlerts)
      Text("Für die zuletzt gewählte Session. Eine stille Statusmeldung hält die Verbindung aktiv. Antippen einer Freigabe öffnet die Session zur Prüfung; ohne erreichbaren Broker können keine neuen Hinweise eintreffen.")
     }
     item{
      Text("Android Auto · privater Test",style=MaterialTheme.typography.titleMedium)
      Text("Aktuelle Session im Auto vorlesen lassen und per Sprache antworten. Der Broker muss über WLAN oder VPN erreichbar sein. Die Vorlagenansicht im Fahrzeug benötigt eine vertrauenswürdige Installation, z. B. einen privaten Play-Testkanal.")
      TextButton(onClick=onAuto){Text("Aktuelle Session für Auto aktivieren")}
      TextButton(onClick=onStopAuto){Text("Auto-Hintergrundverbindung beenden")}
     }
     item{Text("Darstellung",style=MaterialTheme.typography.titleMedium)
      Text("Konsolenschrift · ${prefs.fontSize.toInt()} sp")
      Slider(value=prefs.fontSize,onValueChange={onPrefs(prefs.copy(fontSize=normalizeFontSize(it)))},valueRange=8f..22f,steps=13)
      Toggle("Kompakte Ausgabe",prefs.compact){onPrefs(prefs.copy(compact=it))}
      Text("Hintergrundlogo · ${(prefs.logoAlpha*100).roundToInt()} %")
      Slider(value=prefs.logoAlpha,onValueChange={onPrefs(prefs.copy(logoAlpha=(it*100).roundToInt()/100f))},valueRange=0f..0.3f,steps=29)
      TextButton(onClick={onPrefs(prefs.copy(fontSize=11f,logoAlpha=.10f))}){Text("Schrift und Logo auf Standard zurücksetzen")}
      Toggle("Werkzeugdetails aufklappen",prefs.expandTools){onPrefs(prefs.copy(expandTools=it))}
      Toggle("Neuen Ausgaben folgen",prefs.autoFollow){onPrefs(prefs.copy(autoFollow=it))}
      Text("Manuelles Hochscrollen pausiert das Folgen.",style=MaterialTheme.typography.bodySmall)
     }
     item{HorizontalDivider();Text("Eingabe & Verbindung",style=MaterialTheme.typography.titleMedium)
      Toggle("Enter sendet · Shift+Enter für Zeilenumbruch",prefs.enterSends){onPrefs(prefs.copy(enterSends=it))}
      Choice("Spracheingabe",listOf("" to "Systemsprache","de-DE" to "Deutsch","en-US" to "English"),prefs.speechLanguage,true){onPrefs(prefs.copy(speechLanguage=it))}
      Toggle("Bei Rückkehr automatisch verbinden",prefs.reconnect){onPrefs(prefs.copy(reconnect=it))}
     }
     item{HorizontalDivider();Text("Aktuelle Session",style=MaterialTheme.typography.titleMedium)
      if(sessionName==null)Text("Eine Session öffnen, um Modell und Reasoning zu ändern.")
      else {
       Text(sessionName)
       Text("Modell: ${model.ifBlank{"nicht verfügbar"}}\nReasoning: ${effort.ifBlank{"nicht verfügbar"}}",style=MaterialTheme.typography.bodySmall)
       if(!supported)Text("Benötigt Broker 0.1.8.")
       val models=data?.optJSONArray("models")
       val choices=(0 until (models?.length()?:0)).map{models!!.getJSONObject(it)}
       Choice("Modell",choices.map{it.clean("model") to it.clean("displayName").ifBlank{it.clean("model")}},model,supported&&connected&&!busy){onCommand("/model $it")}
       val levels=choices.firstOrNull{it.clean("model")==model}?.optJSONArray("supportedReasoningEfforts")
       Choice("Reasoning",(0 until (levels?.length()?:0)).map{val o=levels!!.getJSONObject(it);o.clean("reasoningEffort") to o.clean("reasoningEffort")},effort,supported&&connected&&!busy){onCommand("/reasoning $it")}
       Text("Gilt für diese Session. Änderungen erst nach Abschluss laufender Arbeit.",style=MaterialTheme.typography.bodySmall)
      }
     }
     item{HorizontalDivider();Text("Nutzung",style=MaterialTheme.typography.titleMedium)
      if(data?.has("availableResets")==true)Text("Verfügbare Limit-Resets: ${data.optLong("availableResets")}")
      val limits=data?.optJSONArray("limits")
      if(limits==null||limits.length()==0)Text("Kontingente: nicht verfügbar")
      else for(i in 0 until limits.length()){
       val bucket=limits.getJSONObject(i);Text(bucket.clean("name"))
       Text(creditsLabel(bucket.optJSONObject("credits")),style=MaterialTheme.typography.bodyMedium)
       for(key in listOf("primary","secondary"))bucket.optJSONObject(key)?.let{w->
        val duration=limitLabel(if(w.isNull("windowDurationMins"))null else w.optInt("windowDurationMins"))
        Text("$duration · ${remainingPercent(w.optDouble("usedPercent"))} % verbleibend",style=MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress={ remainingPercent(w.optDouble("usedPercent"))/100f},modifier=Modifier.fillMaxWidth())
        val reset=w.optLong("resetsAt");if(reset>0)Text("Zurücksetzung: "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(reset*1000)),style=MaterialTheme.typography.bodySmall)
       }
      }
      val total=usage?.optJSONObject("total")
      Text(if(total==null)"Session-Tokens: noch nicht verfügbar" else "Session-Tokens: ${total.optLong("totalTokens")} · Eingabe ${total.optLong("inputTokens")} · Ausgabe ${total.optLong("outputTokens")}",style=MaterialTheme.typography.bodySmall)
      val last=usage?.optJSONObject("last");val window=usage?.optLong("modelContextWindow")?:0
      Text(if(last!=null&&window>0)"Letzter gemeldeter Kontext: ${last.optLong("totalTokens")} / $window Tokens" else "Kontextbelegung: noch nicht verfügbar",style=MaterialTheme.typography.bodySmall)
      Text("Tokens werden aus Codex-Live-Meldungen seit der Verbindung angezeigt.",style=MaterialTheme.typography.bodySmall)
      TextButton(enabled=connected&&!busy,onClick=onRefresh){Text("Aktualisieren")}
      if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
      if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
     }
     item{HorizontalDivider();Text("Info & Updates",style=MaterialTheme.typography.titleMedium)
      Text("App ${BuildConfig.VERSION_NAME} · Broker ${brokerVersion.ifBlank{"unbekannt"}}\n"+if(connected)"Verbunden" else "Nicht verbunden")
      Text(updateStatus,style=MaterialTheme.typography.bodySmall)
      TextButton(enabled=BuildConfig.IN_APP_UPDATES && !updateBusy,onClick=onCheck){Text("Update prüfen")}
      if(updateAvailable)TextButton(enabled=!updateBusy,onClick=onInstall){Text("Update installieren")}
     }
    }
   }
  }
 }
}
@Composable private fun Toggle(label:String,value:Boolean,onChange:(Boolean)->Unit){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(label,modifier=Modifier.weight(1f));Switch(checked=value,onCheckedChange=onChange)}}
@Composable private fun Choice(label:String,options:List<Pair<String,String>>,value:String,enabled:Boolean,onChoose:(String)->Unit){
 var open by remember{mutableStateOf(false)}
 Box{OutlinedButton(enabled=enabled&&options.isNotEmpty(),onClick={open=true}){Text("$label: "+(options.firstOrNull{it.first==value}?.second?:value.ifBlank{"Auswählen"}))}
  DropdownMenu(expanded=open,onDismissRequest={open=false}){options.forEach{o->DropdownMenuItem(text={Text(o.second)},onClick={open=false;onChoose(o.first)})}}
 }
}
