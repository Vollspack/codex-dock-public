package org.example.codexdock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import android.content.Intent
import android.speech.RecognizerIntent
import android.content.ActivityNotFoundException
import java.util.Locale
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

private data class Session(val id:String,val name:String,val cwd:String,val state:String,val model:String="",val source:String="",val kind:String="",val updatedAt:Long=0,val ephemeral:Boolean=false,val effort:String="")
internal data class Entry(val id:String,val text:String,val assistant:Boolean=false,val kind:String="")
private data class Approval(val id:String,val text:String,val phoneEpoch:Int?=null)
private data class Pending(val action:String,val thread:String?,val text:String?=null,val workRevision:Long=0,val attachmentIds:List<String> = emptyList(),val cursor:String="",val settings:Boolean=false)
class MainActivity:ComponentActivity(){
 private var usageNotices by mutableStateOf<List<String>>(emptyList())
 private val codexNotices=mutableStateListOf<Pair<String,String>>()
 private var noticesOpen by mutableStateOf(false)
 private var noticeDismissalRevision by mutableIntStateOf(0)
 private fun noticeKey(scope:String,text:String):String {
  val stable=if(scope=="usage")text.replace(Regex("Nur noch \\d+ % verfügbar"),"Restkontingent")else text
  return android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest((scope+"\n"+stable).toByteArray(Charsets.UTF_8)),android.util.Base64.NO_WRAP)
 }
 private fun requestUsage(){if(connected&&settingsSupported&&requests.values.none{it.action=="usage"})send("usage")}
 private fun applyUsage(r:JSONObject){usageNotices=usageWarnings(r);val merged=settingsData?.let{JSONObject(it.toString())}?:JSONObject();merged.put("limits",r.optJSONArray("limits"));if(r.has("availableResets"))merged.put("availableResets",r.get("availableResets"))else merged.remove("availableResets");settingsData=merged}
 @Composable private fun Notices(){
  val hidden=remember(noticeDismissalRevision){getSharedPreferences("notifications",MODE_PRIVATE).getStringSet("hiddenSessionNotices",emptySet()).orEmpty().toSet()}
  val all=usageNotices.map{noticeKey("usage",it) to it}+codexNotices.filter{selected==null||it.first.isBlank()||it.first==selected?.id}.map{noticeKey(it.first,it.second) to it.second}
  val visible=all.filter{selected==null||it.first !in hidden}
  val notes=visible.map{it.second}
  val close:()->Unit={
   if(selected!=null){getSharedPreferences("notifications",MODE_PRIVATE).edit().putStringSet("hiddenSessionNotices",(hidden+visible.map{it.first}).toList().takeLast(256).toSet()).apply();noticeDismissalRevision++}
   noticesOpen=false
  }
  if(notes.isNotEmpty()){
   Surface(color=MaterialTheme.colorScheme.secondaryContainer,contentColor=MaterialTheme.colorScheme.onSecondaryContainer,modifier=Modifier.fillMaxWidth()){
    TextButton(onClick={noticesOpen=true}){Text("⚠ "+notes.first()+if(notes.size>1)" · Weitere Hinweise (${notes.size})" else "",color=MaterialTheme.colorScheme.onSecondaryContainer,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}
   }
   if(noticesOpen)AlertDialog(onDismissRequest=close,title={Text("Codex-Hinweise")},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){notes.forEach{SelectionContainer{Text(it)}}}},confirmButton={TextButton(onClick=close){Text("Schließen")}})
  }
 }
 private var approvalAlerts by mutableStateOf(false)
 private val phoneChanged:()->Unit={
  approvalAlerts=getSharedPreferences("notifications",MODE_PRIVATE).getBoolean("approvals",false)
  approvals.removeAll{it.phoneEpoch!=null}
  questions.removeAll{it.phoneEpoch!=null}
  if(selected?.id==PhoneRuntime.state.thread){PhoneRuntime.state.questions.values.forEach{q->if((q.asyncTurn==null||asyncSupported)&&asyncStates[q.id] !in listOf("answered","dismissed")&&questions.none{it.id==q.id})questions.add(q.copy(answerState=asyncStates[q.id]?:q.answerState))}}
  if(selected?.id==PhoneRuntime.state.thread){PhoneRuntime.state.approvals.values.forEach{a->if(approvals.none{it.id==a.id})approvals.add(Approval(a.id,a.text,PhoneRuntime.state.epoch))}}
 }
 private val approvalPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){granted->
  if(granted)enableApprovalAlerts(true) else {approvalAlerts=false;settingsMessage="Benachrichtigungen wurden nicht erlaubt"}
 }
 private fun enableApprovalAlerts(enabled:Boolean){
  if(enabled&&android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){approvalPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);return}
  if(enabled&&!ApprovalNotifications.permitted(this)){settingsMessage="Benachrichtigungen bitte in den Android-App-Einstellungen erlauben";return}
  approvalAlerts=enabled
  getSharedPreferences("notifications",MODE_PRIVATE).edit().putBoolean("approvals",enabled).apply()
  if(enabled){ensureApprovalConnection();settingsMessage=if(selected==null)"Freigabehinweise aktiviert – jetzt eine Session auswählen" else "Freigabehinweise für diese Session aktiviert"}
  else{ApprovalNotifications.stop(this);settingsMessage="Freigabehinweise deaktiviert"}
 }
 private fun ensureApprovalConnection(){
  if(approvalAlerts&&paired&&!manuallyDisconnected&&ApprovalNotifications.permitted(this))selected?.let{
   try{ApprovalNotifications.start(this,it.id)}catch(_:Exception){settingsMessage="Hintergrundverbindung konnte nicht gestartet werden"}
  }
 }
 private fun openApprovalIntent(value:Intent?){
  if(value?.action!=ApprovalNotifications.OPEN||value.getStringExtra("instance")!=PhoneRuntime.notificationToken)return
  val id=value.getStringExtra("thread")?:return
  if(id.isBlank()||id!=PhoneRuntime.state.thread)return
  settingsOpen=false
  if(selected?.id!=id)choose(Session(id,PhoneRuntime.title(),"",""))
  phoneChanged()
 }
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);openApprovalIntent(intent)}
 private fun decideApproval(a:Approval,allow:Boolean){
  val sent=if(a.phoneEpoch!=null)PhoneRuntime.decide(selected?.id.orEmpty(),a.phoneEpoch,a.id,allow)
  else send("decision",JSONObject().put("request",a.id).put("decision",if(allow)"accept" else "decline"))
  if(sent)approvals.remove(a)
 }
 private var autoThread:String?=null
 private val autoPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)startAutoConnection() else status="Für Android-Auto-Nachrichten bitte Benachrichtigungen erlauben"}
 private fun startAutoConnection(){
  val thread=autoThread?:selected?.id?:return
  androidx.core.content.ContextCompat.startForegroundService(this,Intent(this@MainActivity,AutoConnectionService::class.java).putExtra("thread",thread))
  settingsMessage="Android Auto für diese Session aktiviert"
 }
 private fun enableAuto(){
  autoThread=selected?.id
  if(autoThread==null){settingsMessage="Zuerst die gewünschte Session öffnen";return}
  if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)autoPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) else startAutoConnection()
 }
 private lateinit var secure:SecureConnection
 private lateinit var updates:AppUpdates
 private var updateStatus by mutableStateOf("")
 private var updateBusy by mutableStateOf(false)
 private var availableUpdate by mutableStateOf<UpdateManifest?>(null)
 private var updateFile:java.io.File?=null
 private val worker=Executors.newSingleThreadExecutor()
 private val main=Handler(Looper.getMainLooper())
 private var socket:WebSocket?=null
 private var connected by mutableStateOf(false)
 private var sessionReady by mutableStateOf(false)
 private var brokerCommands by mutableStateOf(false)
 private var createSupported by mutableStateOf(false)
 private var newSessionOpen by mutableStateOf(false)
 private var workspaceSupported by mutableStateOf(false)
 private var archiveSupported by mutableStateOf(false)
 private var workspaceData by mutableStateOf<JSONObject?>(null)
 private var branchData by mutableStateOf<JSONObject?>(null)
 private var archiveTarget by mutableStateOf<Session?>(null)
 private var archiveBusy by mutableStateOf(false)
 private var errorDetails by mutableStateOf<String?>(null)
  private var creatingSession by mutableStateOf(false)
 private var asyncSupported by mutableStateOf(false)
 private val asyncStates=mutableStateMapOf<String,String>()
 private fun updateAsyncStates(r:JSONObject?) {
  val values=r?.optJSONObject("asyncStates")?:return
  values.keys().forEach{k->asyncStates[k]=values.getString(k)}
  questions.toList().filter{it.asyncTurn!=null}.forEach{q->val state=asyncStates[q.id]?:q.answerState;val n=questions.indexOfFirst{it.id==q.id};if(state in listOf("answered","dismissed")){questions.removeAll{it.id==q.id};questionSending.remove(q.id)}else if(n>=0)questions[n]=q.copy(answerState=state)}
 }
 private fun rememberAsync(item:JSONObject,turn:String) {
  if(!asyncSupported)return
  val parsed=QuestionRequest.fromAsync(item,turn)?:return
  val q=parsed.copy(answerState=asyncStates[parsed.id]?:parsed.answerState)
  if(q.answerState in listOf("answered","dismissed")){questions.removeAll{it.id==q.id};return}
  val n=questions.indexOfFirst{it.id==q.id};if(n<0)questions.add(q)else questions[n]=q
 }
 private fun dismissQuestion(q:QuestionRequest){if(connected&&q.asyncTurn!=null&&questionSending[q.id]!=true&&send("dismiss_async",JSONObject().put("request",q.sourceId).put("turn",q.asyncTurn)))questionSending[q.id]=true}
 private val questionSending=mutableStateMapOf<String,Boolean>()
 private fun submitQuestion(q:QuestionRequest){
  val values=q.fields.associate{it.id to (answers[q.id+":"+it.id]?:"")}
  if(!q.validAnswers(values)||questionSending[q.id]==true)return
  val sent=if(q.asyncTurn!=null)send("async_answer",JSONObject().put("request",q.sourceId).put("turn",q.asyncTurn).put("answers",JSONObject(values))) else if(q.phoneEpoch!=null)PhoneRuntime.answer(selected?.id.orEmpty(),q.phoneEpoch,q.id,values)
   else send("answer",JSONObject().put("request",q.id).put("answers",JSONObject(values)))
  if(sent){questionSending[q.id]=true;if(q.asyncTurn!=null)return;questions.removeAll{it.id==q.id};answers.keys.filter{it.startsWith(q.id+":")}.forEach{answers.remove(it)}}
 }
 private var savedSessionsSupported by mutableStateOf(false)
 private var savedSessionsView by mutableStateOf(false)
 private var listCursor by mutableStateOf("")
 private var commandText by mutableStateOf<String?>(null)
 private var commandModels by mutableStateOf<List<Pair<String,String>>>(emptyList())
 private var preferences by mutableStateOf(DockPreferences())
 private var settingsOpen by mutableStateOf(false)
 private var settingsSupported by mutableStateOf(false)
 private var brokerVersion by mutableStateOf("")
 private var settingsData by mutableStateOf<JSONObject?>(null)
 private var settingsMessage by mutableStateOf("")
 private var tokenUsage by mutableStateOf<JSONObject?>(null)
 private var workStarted by mutableLongStateOf(0L)
 private var historyDirty=false
 private var historyRevision=0L
 private val changedEntries=mutableMapOf<String,Long>()
 private fun refreshSettings(){
  if(!connected||requests.values.any{it.action=="usage"})return
  if(selected!=null){if(settingsSupported&&sessionReady)runSlash("/settings")}
  else if(settingsSupported)send("usage")
 }
 private fun openSettings(){settingsOpen=true;settingsMessage="";}
 private fun refreshLatest(){
  if(!connected||selected==null||!sessionReady&&!refreshingHistory)return
  if(loading){historyDirty=true;return}
  refreshingHistory=true;refreshPage="";refreshedEntries.clear();refreshKnown=entries.map{it.id}.toSet()
  historyRevision=workRevision
  history()
 }
 private var commandBusy by mutableStateOf(false)
 private var speechThread:String?=null
 private val speech=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
  val thread=speechThread;speechThread=null
  if(thread!=null && result.resultCode==RESULT_OK){
   val spoken=result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
   val updated=appendDictation(drafts[thread].orEmpty(),spoken)
   if(updated==null)status="Spracheingabe zu lang — vorhandener Text bleibt erhalten"
   else{drafts[thread]=updated;status=if(spoken.isBlank())"Keine Sprache erkannt" else "Spracheingabe übernommen — vor dem Senden prüfen"}
  }
 }
 private fun startSpeech(){
  val thread=selected?.id?:return
  speechThread=thread
  try{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,preferences.speechLanguage.ifBlank{Locale.getDefault().toLanguageTag()}).putExtra(RecognizerIntent.EXTRA_PROMPT,"Nachricht diktieren").putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1))}
  catch(_:ActivityNotFoundException){speechThread=null;status="Keine Android-Spracherkennung installiert"}
  catch(_:SecurityException){speechThread=null;status="Spracherkennung wurde von Android nicht erlaubt"}
 }
 private fun refreshSessions(more:Boolean=false){
  if(requests.values.any{it.action=="list"||it.action=="recent"})return
  send(if(savedSessionsView&&savedSessionsSupported)"recent" else "list",JSONObject().put("cursor",if(more)listCursor else ""))
 }
 private fun sessionFrom(s:JSONObject)=Session(s.getString("id"),s.optString("name").takeUnless{it.isBlank()||it=="null"}?:"Codex-Session · ${s.getString("id").takeLast(8)}",s.optString("cwd"),s.optJSONObject("status")?.optString("type").orEmpty(),s.optString("model").takeUnless{it=="null"}.orEmpty(),s.optString("source").takeUnless{it=="null"}.orEmpty(),s.optString("threadSource").takeUnless{it=="null"}.orEmpty(),s.optLong("updatedAt"),s.optBoolean("ephemeral"),s.clean("reasoningEffort"))
 private fun updateSessionMetadata(result:JSONObject?){
  val t=result?.optJSONObject("thread")
  if(t!=null && t.optString("id")==selected?.id){selected=sessionFrom(t)}
  val model=result?.optString("model").orEmpty()
  if(model.isNotBlank()&&model!="null")selected=selected?.copy(model=model)
  result?.clean("reasoningEffort")?.takeIf{it.isNotBlank()}?.let{selected=selected?.copy(effort=it)}
 }
 private fun runSlash(text:String){
  if(!brokerCommands){status="Für CLI-Kommandos bitte Broker 0.1.7 aktualisieren";return}
  if(!connected||!sessionReady||commandBusy)return
  commandBusy=send("command",JSONObject().put("text",text))
 }

 private var manuallyDisconnected=false
 private var refreshingHistory=false
 private var refreshPage=""
 private val refreshedEntries=mutableListOf<Entry>()
 private var refreshKnown=setOf<String>()
 private var status by mutableStateOf("Bereit")
 private var paired by mutableStateOf(false)
 private var code by mutableStateOf("")
 private var selected by mutableStateOf<Session?>(null)
 private val sessions=mutableStateListOf<Session>()
 private val entries=mutableStateListOf<Entry>()
 private val approvals=mutableStateListOf<Approval>()
 private val questions=mutableStateListOf<QuestionRequest>()
 private val answers=mutableStateMapOf<String,String>()
 private val drafts=mutableStateMapOf<String,String>()
 private val attached=mutableStateMapOf<String,List<Attachment>>()
 private var readingFiles by mutableStateOf(false)
 private var preparingMessage by mutableStateOf(false)
 private var sendingMessage by mutableStateOf(false)
 private var attachmentsSupported by mutableStateOf(false)
 private var pickerThread:String?=null
 private val pickFiles=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
  val thread=pickerThread;pickerThread=null
  if(thread!=null && uris.isNotEmpty()){
   if(uris.size>MAX_ATTACHMENTS){status="Höchstens drei Anhänge pro Nachricht"}else{
    readingFiles=true
    worker.execute{
     try{
      val files=uris.map{uri->
       require(uri.scheme=="content"){"Ungültige Dateiauswahl"}
       val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->if(c.moveToFirst())c.getString(0) else null}?:"Anhang"
       val mime=contentResolver.getType(uri)?:"application/octet-stream"
       contentResolver.openInputStream(uri)?.use{readAttachment(it,name,mime)}?:error("Datei nicht lesbar")
      }
      main.post{
       val combined=(attached[thread]?:emptyList())+files
       if(combined.size>MAX_ATTACHMENTS || combined.sumOf{it.bytes.size}>MAX_ATTACHMENT_BYTES)status="Höchstens drei Anhänge mit zusammen 6 MiB"
       else if(attached.filterKeys{it!=thread}.values.flatten().sumOf{it.bytes.size}+combined.sumOf{it.bytes.size}>2*MAX_ATTACHMENT_BYTES)status="Andere Datei-Entwürfe zuerst senden oder entfernen"
       else{attached[thread]=combined;status="Anhänge bereit — mit Senden übertragen"}
       readingFiles=false
      }
     }catch(_:Exception){main.post{readingFiles=false;status="Datei nicht lesbar, leer oder größer als 6 MiB"}}
    }
   }
  }
 }
 private fun sendDraft(){
  val thread=selected?.id?:return
  if(preparingMessage || sendingMessage || readingFiles || !connected || !sessionReady)return
  val files=attached[thread]?:emptyList()
  if(files.isNotEmpty() && !attachmentsSupported){status="Für Anhänge bitte Windows-Broker 0.1.6 starten";return}
  val message=drafts[thread]?:""
  if(message.isBlank()&&files.isEmpty())return
  if(isSlashCommand(message)){
   if(files.isNotEmpty()){status="Anhänge vor einem CLI-Kommando entfernen";return}
   runSlash(message);return
  }
  val attempt=connectionAttempt
  preparingMessage=true
  worker.execute{
   try{
    val extra=JSONObject().put("text",message)
    if(files.isNotEmpty())extra.put("attachments",JSONArray().apply{files.forEach{put(JSONObject().put("name",it.name).put("mime",it.mime).put("data",b64(it.bytes)))}})
    main.post{
     preparingMessage=false
     if(attempt==connectionAttempt && connected && selected?.id==thread){
      extra.put("turn",activeTurn)
      sendingMessage=send(if(activeTurn.isBlank())"send" else "steer",extra,files.map{it.id})
      if(sendingMessage)status=if(files.isEmpty())"Gesendet — Bestätigung ausstehend" else "Anhänge werden übertragen — Bestätigung ausstehend"
     }
    }
   }catch(_:Exception){main.post{preparingMessage=false;status="Nachricht konnte nicht vorbereitet werden"}}
  }
 }
 private fun acknowledgeAttachments(pending:Pending){
  pending.thread?.let{thread->attached[thread]=(attached[thread]?:emptyList()).filterNot{it.id in pending.attachmentIds}}
 }
 private var cursor by mutableStateOf("")
 private var loading by mutableStateOf(false)
 private var activeTurn by mutableStateOf("")
 private var workRevision=0L
 private var workActive by mutableStateOf(false)
 private var workPhase by mutableStateOf("Codex arbeitet")
 private var runtimeWaiting by mutableStateOf(false)
 private val replies=mutableMapOf<String,ReplyReveal>()
 private val completedReplies=mutableSetOf<String>()
 private var revealScheduled=false
 private val revealTick=object:Runnable{
  override fun run(){
   revealScheduled=false
   replies.forEach{(id,reply)->if(reply.pending){
    val text=reply.advance();val index=entries.indexOfFirst{it.id==id}
    if(index>=0)entries[index]=Entry(id,text,true)
   }}
   replies.entries.removeAll{(id,reply)->id in completedReplies && !reply.pending}
   if(replies.values.any{it.pending})scheduleReveal()
  }
 }
 private fun scheduleReveal(){if(!revealScheduled){revealScheduled=true;main.postDelayed(revealTick,16)}}
 private fun clearReplies(){main.removeCallbacks(revealTick);revealScheduled=false;replies.clear();completedReplies.clear()}
 private fun reply(id:String, text:String, complete:Boolean){
  changedEntries[id]=workRevision
  if(!complete && id in completedReplies)return
  val index=entries.indexOfFirst{it.id==id}
  val reveal=replies.getOrPut(id){ReplyReveal(if(index>=0)entries[index].text else "")}
  if(index<0)entries.add(Entry(id,"",true))
  if(complete){reveal.complete(text);completedReplies.add(id)}else reveal.append(text)
  scheduleReveal()
 }
 private fun applyWorkStatus(value:JSONObject?){
  if(value==null)return
  val wasActive=workActive
  workActive=value.optString("type")=="active"
  if(workActive&&!wasActive)workStarted=SystemClock.elapsedRealtime()
  if(wasActive&&!workActive)main.post{refreshLatest()}
  val flags=value.optJSONArray("activeFlags")?:JSONArray()
  runtimeWaiting=(0 until flags.length()).any{flags.optString(it) in listOf("waitingOnApproval","waitingOnUserInput")}
  if(!workActive){activeTurn="";runtimeWaiting=false}
 }
 private var confirmForget by mutableStateOf(false)
 private val requests=mutableMapOf<String,Pending>()
 private val scan=registerForActivityResult(ScanContract()){result->if(result.contents!=null){status="Broker-Identität prüfen …";worker.execute{try{val c=secure.begin(result.contents);main.post{code=if(c=="approved")"" else c;status="Code am Windows-Broker vergleichen und bestätigen"};if(c=="approved")main.post{paired=true;connect()}else pollPair()}catch(_:Exception){secure.cancelPairing();main.post{status="Kopplung fehlgeschlagen. QR-Code, Uhrzeit und Hardware-Schlüsselschutz prüfen."}}}}}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);enableEdgeToEdge();if(BuildConfig.SCREENSHOT_PROTECTION)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);preferences=DockPreferences.load(getSharedPreferences("display",MODE_PRIVATE));secure=SecureConnection(this);updates=AppUpdates(this);paired=secure.paired;speechThread=savedInstanceState?.getString("speechThread");manuallyDisconnected=savedInstanceState?.getBoolean("manualDisconnect")?:false;savedInstanceState?.getString("sessionId")?.let{id->selected=Session(id,savedInstanceState.getString("sessionName")?:"Codex-Session",savedInstanceState.getString("sessionCwd")?:"","");drafts[id]=savedInstanceState.getString("draft")?:""};approvalAlerts=getSharedPreferences("notifications",MODE_PRIVATE).getBoolean("approvals",false);PhoneRuntime.listeners.add(phoneChanged);openApprovalIntent(intent);checkUpdate();setContent{CompositionLocalProvider(LocalDockPreferences provides preferences){DockTheme(sessionOpen=selected!=null){Screen()}}}}
 private fun pollPair(){worker.execute{try{while(!isFinishing){Thread.sleep(2000);val c=secure.poll();if(c=="approved"){main.post{code="";paired=true;connect()};return@execute}}}catch(_:Exception){secure.cancelPairing();main.post{code="";status="Kopplung abgebrochen oder abgelaufen"}}}}
 private var connectionAttempt=0
 private var channelError:String?=null
 private fun connect(){manuallyDisconnected=false;disconnect();val attempt=connectionAttempt;channelError=null;status="Verbinden …";worker.execute{try{secure.loadClient();val request=Request.Builder().url(secure.endpoint+"/v1/channel").build();val ws=secure.client!!.newWebSocket(request,object:WebSocketListener(){
 override fun onOpen(webSocket:WebSocket,response:Response){main.post{if(attempt!=connectionAttempt){webSocket.cancel();return@post};socket=webSocket;connected=true;status="Verbunden";if(selected!=null){refreshingHistory=true;refreshPage="";refreshedEntries.clear();refreshKnown=entries.map{it.id}.toSet();historyRevision=workRevision;loading=true;send("subscribe")}else refreshSessions()}}
 override fun onMessage(webSocket:WebSocket,text:String){if(text.length>1048576){webSocket.cancel();return};main.post{if(attempt==connectionAttempt&&socket===webSocket)receive(text)}}
 override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){main.post{if(attempt==connectionAttempt){connected=false;sessionReady=false;commandBusy=false;sendingMessage=false;loading=false;status=channelError?:connectionFailure(t,response?.code)}}}
 override fun onClosing(webSocket:WebSocket,code:Int,reason:String){webSocket.close(code,null)}
 override fun onClosed(webSocket:WebSocket,code:Int,reason:String){main.post{if(attempt==connectionAttempt){connected=false;sessionReady=false;commandBusy=false;sendingMessage=false;loading=false;status=channelError?:"Verbindung vom Broker beendet (Code $code). Codex läuft weiter."}}}
 });main.post{if(attempt!=connectionAttempt)ws.cancel() else if(!connected)socket=ws}}catch(e:Exception){main.post{if(attempt==connectionAttempt)status=connectionFailure(e)}}}}
 private fun disconnect(){usageNotices=emptyList();codexNotices.clear();archiveBusy=false;workspaceSupported=false;archiveSupported=false;creatingSession=false;createSupported=false;tokenUsage=null;connectionAttempt++;sessionReady=false;commandBusy=false;preparingMessage=false;sendingMessage=false;attachmentsSupported=false;socket?.close(1000,"disconnect");socket=null;connected=false;loading=false;requests.clear();approvals.clear();questions.clear();answers.clear();questionSending.clear();activeTurn="";workActive=false;runtimeWaiting=false;clearReplies()}
 private fun send(action:String,extra:JSONObject=JSONObject(),attachmentIds:List<String> = emptyList()):Boolean{val id=UUID.randomUUID().toString();extra.put("id",id).put("action",action);selected?.let{if(action!="list")extra.put("thread",it.id)};requests[id]=Pending(action,selected?.id,extra.optString("text").takeIf{extra.has("text")},workRevision,attachmentIds,extra.optString("cursor"),settingsOpen);val ok=socket?.send(extra.toString())==true;if(!ok){requests.remove(id);status="Nicht gesendet. Verbindung prüfen."};if(ok&&action=="create")main.postDelayed({if(requests.remove(id)!=null){creatingSession=false;newSessionOpen=false;status="Bestätigung fehlt. Bitte Sessionübersicht prüfen, bevor du erneut erstellst.";if(connected)refreshSessions()}},30000);return ok}
 private fun choose(s:Session){asyncStates.clear();asyncSupported=false;tokenUsage=null;settingsData=null;changedEntries.clear();historyDirty=false;commandBusy=false;sessionReady=false;refreshingHistory=false;attachmentsSupported=false;selected=s;commandText=null;commandModels=emptyList();entries.clear();approvals.clear();questions.clear();answers.clear();questionSending.clear();cursor="";clearReplies();activeTurn="";workActive=s.state=="active";workStarted=if(workActive)SystemClock.elapsedRealtime() else 0L;runtimeWaiting=false;workPhase="Codex arbeitet";loading=true;send("subscribe",JSONObject().put("thread",s.id));ensureApprovalConnection();phoneChanged()}
 private fun history(){if(loading)return;loading=true;send("history",JSONObject().put("cursor",if(refreshingHistory)refreshPage else cursor))}
 private fun receive(text:String){try{val v=JSONObject(text);if(v.has("error")){loading=false;status=v.optString("error");errorDetails=status;if(!v.has("id"))channelError=status;val failed=requests.remove(v.optString("id"));if(failed?.action=="create")creatingSession=false;if(failed?.action=="archive")archiveBusy=false;if(failed?.action in listOf("async_answer","dismiss_async")){questionSending.clear();if(connected)send("question_states")};if(failed?.action in listOf("send","steer"))sendingMessage=false;if(failed?.action=="command"){commandBusy=false;if(failed.thread==selected?.id){if(failed.settings)settingsMessage=status else{commandText=status;commandModels=emptyList()}}};return}
 if(v.has("id")){val pending=requests.remove(v.getString("id"))?:return;if(pending.action in listOf("send","steer")){sendingMessage=false;acknowledgeAttachments(pending)};if(pending.action=="command")commandBusy=false;if(pending.action !in listOf("list","recent","usage")&&pending.thread!=selected?.id)return;when(pending.action){
 "workspaces"->{workspaceData=v.getJSONObject("result");status="Arbeitsordner geladen"}
 "branches"->{branchData=v.getJSONObject("result")}
 "archive"->{archiveBusy=false;val id=v.getJSONObject("result").optString("threadId");if(PhoneRuntime.state.thread==id)PhoneRuntime.select("");if(AutoRuntime.state.thread==id)AutoRuntime.select("");status="Session archiviert";refreshSessions()}
 "async_answer","dismiss_async"->{val r=v.getJSONObject("result");val id=r.getString("questionId");updateAsyncStates(JSONObject().put("asyncStates",JSONObject().put(id,r.getString("state"))));status=if(pending.action=="async_answer")"Antwort übermittelt" else "Frage ausgeblendet"}
 "question_states"->{updateAsyncStates(v.optJSONObject("result"))}
 "answer"->{status="Antwort übermittelt"}
 "create"->{creatingSession=false;val t=v.getJSONObject("result").getJSONObject("thread");newSessionOpen=false;choose(sessionFrom(t))}
 "list","recent"->{
  val r=v.getJSONObject("result");createSupported=r.optBoolean("createSessions");workspaceSupported=r.optBoolean("workspaces");archiveSupported=r.optBoolean("archiveSessions");settingsSupported=r.optBoolean("settings");brokerVersion=r.clean("brokerVersion");brokerCommands=r.optBoolean("commands");savedSessionsSupported=r.optBoolean("savedSessions")
  if(!savedSessionsSupported)savedSessionsView=false
  if((pending.action=="recent")!=savedSessionsView)return
  val rows=r.getJSONArray("data");val page=(0 until rows.length()).map{sessionFrom(rows.getJSONObject(it))}
  if(pending.cursor.isBlank())sessions.clear()
  page.forEach{s->val idx=sessions.indexOfFirst{it.id==s.id};if(idx>=0)sessions[idx]=s else sessions.add(s)}
  listCursor=r.optString("nextCursor").takeUnless{it=="null"}.orEmpty();loading=false
 }
 "usage"->{applyUsage(v.getJSONObject("result"));settingsMessage="Kontingente aktualisiert"}
 "metadata"->{updateAsyncStates(v.optJSONObject("result"));if(pending.workRevision==workRevision){updateSessionMetadata(v.optJSONObject("result"));applyWorkStatus(v.optJSONObject("result")?.optJSONObject("thread")?.optJSONObject("status"))}}
 "command"->{commandBusy=false;val result=v.optJSONObject("result")?:JSONObject();updateSessionMetadata(result)
  if(pending.settings){
   if(pending.text=="/settings"){settingsData=result;settingsMessage="Aktualisiert: "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())}
   else{settingsMessage=result.clean("text");if(settingsOpen)refreshSettings()}
  }else{
   commandText=result.optString("text");val list=result.optJSONArray("models")?:JSONArray();commandModels=(0 until list.length()).map{val m=list.getJSONObject(it);("/model "+m.getString("model")) to m.optString("displayName",m.getString("model"))}
   val levels=result.optJSONArray("reasoning")?:JSONArray();commandModels=commandModels+(0 until levels.length()).map{val level=levels.getJSONObject(it).getString("reasoningEffort");("/reasoning "+level) to level}
   if(drafts[pending.thread]==pending.text)drafts[pending.thread!!]=""
  }
 }


 "subscribe"->{asyncSupported=v.optJSONObject("result")?.optBoolean("asyncQuestions")==true;settingsSupported=v.optJSONObject("result")?.optBoolean("settings")==true;brokerVersion=v.optJSONObject("result")?.clean("brokerVersion").orEmpty();brokerCommands=v.optJSONObject("result")?.optBoolean("commands")==true;savedSessionsSupported=v.optJSONObject("result")?.optBoolean("savedSessions")==true;updateSessionMetadata(v.optJSONObject("result"));attachmentsSupported=v.optJSONObject("result")?.optBoolean("attachments")==true;if(pending.workRevision==workRevision)applyWorkStatus(v.optJSONObject("result")?.optJSONObject("thread")?.optJSONObject("status"));loading=false;history()}
 "history"->{val r=v.getJSONObject("result");updateAsyncStates(r);val nextPage=r.optString("nextCursor").takeUnless{it=="null"}?:"";if(!refreshingHistory || refreshKnown.isEmpty())cursor=nextPage;val data=r.optJSONArray("data")?:JSONArray();val older=mutableListOf<Entry>();for(i in data.length()-1 downTo 0){val t=data.getJSONObject(i);if(pending.workRevision==workRevision && t.optString("status")=="inProgress"){activeTurn=t.optString("id");workActive=true};val its=t.optJSONArray("items")?:JSONArray();for(j in 0 until its.length()){val item=its.getJSONObject(j);rememberAsync(item,t.optString("id"));val rendered=render(item);if(rendered.isNotBlank())older.add(Entry(item.optString("id",UUID.randomUUID().toString()),rendered,item.optString("type")=="agentMessage",item.optString("type")))}};if(refreshingHistory){refreshedEntries.addAll(0,older);if(refreshKnown.isNotEmpty() && older.none{it.id in refreshKnown} && nextPage.isNotBlank()){refreshPage=nextPage;loading=false;history();return};val merged=mergeRefreshedHistory(entries.toList(),refreshedEntries,changedEntries.filterValues{it>historyRevision}.keys){it.id};refreshedEntries.filter{(changedEntries[it.id]?:0L)<=historyRevision}.forEach{replies.remove(it.id);completedReplies.remove(it.id)};entries.clear();entries.addAll(merged);refreshedEntries.clear();refreshingHistory=false}else entries.addAll(0,older.filter{old->entries.none{it.id==old.id}});sessionReady=true;loading=false;if(historyDirty){historyDirty=false;main.post{refreshLatest()}}}
 "steer"->{if(drafts[pending.thread]==pending.text)drafts[pending.thread!!]="";status="Ergänzung angenommen"}
 "send"->{if(drafts[pending.thread]==pending.text)drafts[pending.thread!!]="";if(pending.workRevision==workRevision){activeTurn=v.optJSONObject("result")?.optJSONObject("turn")?.optString("id")?:"";workActive=activeTurn.isNotBlank();workPhase="Codex arbeitet";status="Nachricht angenommen"}}
 };return}
 val method=v.optString("event");if(method=="refresh"&&v.optString("thread")==selected?.id){refreshLatest();return};val p=v.optJSONObject("params")?:JSONObject()
 if(method=="account/rateLimits/updated"){requestUsage();return}
 if(method=="warning"){
  val target=p.optString("threadId").takeUnless{it=="null"}.orEmpty()
  if(target.isBlank()||target==selected?.id){val message=p.optString("message");if(message.isNotBlank()){val notice=target to bounded(message,16000);if(notice !in codexNotices)codexNotices.add(notice);while(codexNotices.size>20)codexNotices.removeAt(0)}};return
 }
 if(p.optString("threadId")!=selected?.id)return
 if(method in listOf("thread/status/changed","thread/settings/updated","thread/name/updated") || method.startsWith("turn/") || method.startsWith("item/"))workRevision++
 if(method.startsWith("item/") && p.optString("turnId").isNotBlank())activeTurn=p.getString("turnId")
 when(method){
 "thread/archived"->{selected=null;entries.clear();approvals.clear();questions.clear();clearReplies();sessionReady=false;workActive=false;activeTurn="";status="Session archiviert";refreshSessions()}
 "thread/status/changed"->{applyWorkStatus(p.optJSONObject("status"))}
 "thread/settings/updated"->{val settings=p.optJSONObject("threadSettings");val model=settings?.clean("model").orEmpty();val effort=settings?.clean("effort").orEmpty();if(model.isNotBlank())selected=selected?.copy(model=model);if(effort.isNotBlank())selected=selected?.copy(effort=effort)}
 "thread/tokenUsage/updated"->{tokenUsage=p.optJSONObject("tokenUsage")}
 "thread/name/updated"->{val name=p.optString("threadName").ifBlank{p.optString("name")};if(name.isNotBlank())selected=selected?.copy(name=name)}
 "turn/started"->{workStarted=SystemClock.elapsedRealtime();activeTurn=p.optJSONObject("turn")?.optString("id")?:"";workActive=true;runtimeWaiting=false;workPhase="Codex arbeitet";status="Codex arbeitet"}
 "item/started"->{workActive=true;workPhase=when(p.optJSONObject("item")?.optString("type")){"reasoning"->"Denkt nach";"agentMessage"->"Schreibt";"commandExecution"->"Führt Befehl aus";"fileChange"->"Bearbeitet Dateien";"webSearch"->"Sucht im Web";"mcpToolCall","dynamicToolCall"->"Verwendet Werkzeug";else->"Codex arbeitet"}}
 "item/agentMessage/delta"->{val id=p.optString("itemId");if(id.isNotBlank()){reply(id,p.optString("delta"),false);workActive=true;workPhase="Schreibt"}}
 "item/completed"->{val item=p.optJSONObject("item")?:return;if(asyncSupported&&item.optString("delivery")=="async")main.post{refreshLatest()};val rendered=render(item);val id=item.optString("id",UUID.randomUUID().toString());changedEntries[id]=workRevision;if(item.optString("type")=="agentMessage")reply(id,item.optString("text"),true)else if(rendered.isNotBlank()){val idx=entries.indexOfFirst{it.id==id};if(idx>=0)entries[idx]=Entry(id,rendered,kind=item.optString("type"))else entries.add(Entry(id,rendered,kind=item.optString("type")))};workPhase="Codex arbeitet"}
 "turn/completed"->{activeTurn="";workActive=false;runtimeWaiting=false;replies.keys.toList().forEach{completedReplies.add(it)};scheduleReveal();status=when(p.optJSONObject("turn")?.optString("status")){"failed"->"Codex-Lauf fehlgeschlagen";"interrupted"->"Unterbrochen";else->"Bereit"};main.postDelayed({if(connected)refreshLatest()},350)}

 "item/commandExecution/requestApproval","item/fileChange/requestApproval"->{val id=v.getString("request");if(approvals.none{it.id==id})approvals.add(Approval(id,(p.optString("command")+"\n"+p.optString("reason")).trim().ifBlank{"Dateiänderung freigeben?"}))}
 "item/tool/requestUserInput"->{val id=v.getString("request");if(questions.none{it.id==id})questions.add(QuestionRequest.parse(id,p))}
 "serverRequest/resolved"->{val id=v.optString("request");approvals.removeAll{it.id==id};questions.removeAll{it.id==id}}
 }
 }catch(_:Exception){status="Antwort konnte nicht verarbeitet werden";commandBusy=false;loading=false}}
 private fun bounded(text:String,limit:Int)=if(text.length<=limit)text else text.take(limit)+"\n[Anzeige gekürzt]"
 private fun render(item:JSONObject):String{val type=item.optString("type");return when(type){
 "agentMessage"->bounded(item.optString("text"),64000)
 "userMessage"->{val c=item.optJSONArray("content")?:JSONArray();(0 until c.length()).joinToString("\n"){c.optJSONObject(it)?.optString("text")?:""}}
 "commandExecution"->"Befehl: ${item.optString("command")}\n${bounded(item.optString("aggregatedOutput"),12000)}"
 "fileChange"->"Dateiänderung: ${item.optString("status")}"
 else->""
 }}
 private fun checkUpdate(){if(!BuildConfig.IN_APP_UPDATES){updateStatus="Updates manuell installieren; kein Updatekanal eingerichtet.";return};if(updateBusy)return;updateBusy=true;updateStatus="Update wird geprüft …";worker.execute{try{val found=updates.check();main.post{availableUpdate=found;updateFile=null;updateStatus=if(found==null)"App ist aktuell" else "Version ${found.versionName} verfügbar";updateBusy=false}}catch(_:Exception){main.post{updateStatus="Update-Prüfung nicht möglich. Keine unbestätigten Updates werden installiert.";updateBusy=false}}}}
 private fun installUpdate(){val m=availableUpdate?:return;if(updateBusy)return;updateBusy=true;updateStatus="APK laden und überprüfen …";worker.execute{try{val file=updateFile?:updates.download(m);updates.verifyDownloaded(file,m);main.post{updateFile=file;updateBusy=false;try{updates.install(file);updateStatus="APK geprüft. Installation in Android bestätigen; nach Quellenfreigabe erneut installieren."}catch(_:Exception){updateStatus="Android-Installation konnte nicht geöffnet werden"}}}catch(_:Exception){main.post{updateFile=null;updateBusy=false;updateStatus="Update abgewiesen oder Download fehlgeschlagen"}}}}
 @Composable private fun Screen(){
 LaunchedEffect(connected,settingsSupported){while(connected&&settingsSupported){requestUsage();delay(60000)}}
 LaunchedEffect(settingsOpen,sessionReady,connected,settingsSupported){if(settingsOpen)refreshSettings()}
 LaunchedEffect(connected,selected?.id){while(connected&&selected==null){delay(5000);if(!savedSessionsView&&listCursor.isBlank())refreshSessions()}}
 val focus = LocalFocusManager.current
 val keyboard = LocalSoftwareKeyboardController.current
 val backToSessions = {
  focus.clearFocus(); keyboard?.hide()
  selected=null;tokenUsage=null;settingsData=null;entries.clear();approvals.clear();questions.clear();answers.clear();questionSending.clear();clearReplies();workActive=false;runtimeWaiting=false;cursor="";activeTurn="";loading=false
  if(connected)refreshSessions()
 }
 BackHandler(enabled=selected!=null&&!settingsOpen){backToSessions()}
 LaunchedEffect(connected,selected?.id,sessionReady){while(connected&&selected!=null&&sessionReady){if(brokerCommands&&requests.values.none{it.action=="metadata"})send("metadata");delay(15000);if(!workActive)refreshLatest()}}
 if(errorDetails!=null)AlertDialog(onDismissRequest={errorDetails=null},title={Text("Status / Fehlermeldung")},text={SelectionContainer{Text(errorDetails.orEmpty(),modifier=Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()))}},confirmButton={TextButton(onClick={errorDetails=null}){Text("Schließen")}})
 if(newSessionOpen)NewSessionDialog(workspaceData,branchData,creatingSession,status,{repo->send("branches",JSONObject().put("repository",repo))},{request->creatingSession=send("create",request);if(creatingSession)status="Ordner wird geprüft und Session erstellt …"},{newSessionOpen=false})
 if(archiveTarget!=null)AlertDialog(onDismissRequest={archiveTarget=null},title={Text("Session archivieren?")},text={Text("„${archiveTarget?.name}“ wird aus der normalen Übersicht entfernt. Der Gesprächsverlauf bleibt im Codex-Archiv erhalten; Projektdateien und Worktree werden nicht gelöscht.")},confirmButton={TextButton(onClick={archiveTarget?.let{archiveBusy=send("archive",JSONObject().put("thread",it.id))};archiveTarget=null;if(archiveBusy){status="Session wird archiviert …";main.postDelayed({if(archiveBusy){archiveBusy=false;status="Archivierung nicht bestätigt. Übersicht prüfen, nicht automatisch wiederholen."}},30000)}}){Text("Archivieren")}},dismissButton={TextButton(onClick={archiveTarget=null}){Text("Abbrechen")}})
 if(settingsOpen)SettingsPanel(preferences,{preferences=it;it.save(getSharedPreferences("display",MODE_PRIVATE))},{settingsOpen=false},selected?.name,selected?.model.orEmpty(),selected?.effort.orEmpty(),settingsData,tokenUsage,settingsSupported,connected,commandBusy,settingsMessage,brokerVersion,{refreshSettings()},{runSlash(it)},updateStatus,updateBusy,availableUpdate!=null,{checkUpdate()},{installUpdate()},{enableAuto()},{stopService(Intent(this@MainActivity,AutoConnectionService::class.java));settingsMessage="Auto-Hintergrundverbindung beendet"},approvalAlerts,{enableApprovalAlerts(it)})
 if(selected!=null){
  key(selected!!.id){SessionScreen(selected!!,backToSessions)}
  return
 }
 Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)){
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Codex Dock",style=MaterialTheme.typography.headlineMedium,modifier=Modifier.weight(1f));SettingsButton{openSettings()}}
 Notices()
 Text(status,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
 Spacer(Modifier.height(8.dp))
 Row { TextButton(enabled=BuildConfig.IN_APP_UPDATES && !updateBusy && code.isBlank(),onClick={checkUpdate()}){Text("Update prüfen")};if(availableUpdate!=null)TextButton(enabled=!updateBusy,onClick={installUpdate()}){Text("Update installieren")} }
 if(updateStatus.isNotBlank())Text(updateStatus,style=MaterialTheme.typography.bodySmall)
 Spacer(Modifier.height(12.dp))
 if(!paired){Text("Deine laufenden Codex-Sessions, sicher verbunden.");Spacer(Modifier.height(16.dp));if(code.isBlank()){Button(onClick={scan.launch(ScanOptions().setCaptureActivity(SecureCaptureActivity::class.java).setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("QR-Code am Codex-Dock-Broker scannen").setBeepEnabled(false).setOrientationLocked(false))}){Text("Broker koppeln")}}else{Text(code,style=MaterialTheme.typography.headlineLarge);Text("Diesen Code mit dem Windows-Broker vergleichen. Der Broker zeigt ihn automatisch an. Dort nur den übereinstimmenden Code eingeben.")};return@Column}
 Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){if(!connected){Button(onClick={connect()}){Text("Verbinden")}}else{OutlinedButton(onClick={manuallyDisconnected=true;ApprovalNotifications.stop(this@MainActivity);approvalAlerts=false;disconnect();status="Getrennt — Codex läuft weiter"}){Text("Trennen")}};TextButton(onClick={confirmForget=true}){Text("Kopplung löschen")}}
 if(connected&&selected==null){
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
   FilterChip(selected=!savedSessionsView,onClick={if(requests.values.none{it.action in listOf("list","recent")}){savedSessionsView=false;sessions.clear();listCursor="";refreshSessions()}},label={Text("Geladen")})
   FilterChip(selected=savedSessionsView,enabled=savedSessionsSupported,onClick={if(requests.values.none{it.action in listOf("list","recent")}){savedSessionsView=true;sessions.clear();listCursor="";refreshSessions()}},label={Text("Gespeichert")})
  }
  Text(if(savedSessionsView)"Gespeicherte Gespräche — zum Fortsetzen auswählen" else "Im Daemon geladen; kann auch nach Schließen eines Terminals bestehen bleiben",style=MaterialTheme.typography.bodySmall)
  Button(enabled=createSupported&&workspaceSupported&&!creatingSession&&!archiveBusy,onClick={workspaceData=null;branchData=null;status="Arbeitsordner werden geladen …";newSessionOpen=true;send("workspaces")}){Text("Neue Session")}
  if(!workspaceSupported)Text("Ordnerauswahl und neue Sessions benötigen Broker 0.1.12 oder neuer.",style=MaterialTheme.typography.bodySmall)
  Row{Text("Sessions",style=MaterialTheme.typography.titleLarge);Spacer(Modifier.weight(1f));TextButton(onClick={refreshSessions()}){Text("Aktualisieren")}}
  LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
   items(sessions,key={it.id}){s->Card(onClick={if(!archiveBusy&&requests.values.none{it.action in listOf("list","recent")})choose(s)},modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(contentColor=MaterialTheme.colorScheme.onSurface,containerColor=MaterialTheme.colorScheme.surface.copy(alpha=0.65f)),border=BorderStroke(0.5.dp,MaterialTheme.colorScheme.outlineVariant)){
    Column(Modifier.padding(14.dp)){Text(s.name,style=MaterialTheme.typography.titleMedium);Text(s.cwd,style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(listOf(s.state,s.model,s.source,s.kind,if(s.ephemeral)"temporär" else "",s.id.takeLast(8)).filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.secondary)
     if(archiveSupported)TextButton(enabled=!archiveBusy&&s.state!="active",onClick={archiveTarget=s}){Text("Archivieren")}
    }
   }}
   if(listCursor.isNotBlank())item{TextButton(onClick={refreshSessions(true)}){Text("Weitere Sessions laden")}}
   if(sessions.isEmpty())item{Text("Keine Sessions in dieser Ansicht.",modifier=Modifier.padding(12.dp))}
  }
 }


 if(confirmForget)AlertDialog(onDismissRequest={confirmForget=false},title={Text("Kopplung löschen?")},text={Text("Der Geräteschlüssel wird entfernt. Sperre das Gerät zusätzlich am Broker, wenn es keinen Zugriff mehr haben soll.")},confirmButton={TextButton(onClick={manuallyDisconnected=true;disconnect();ApprovalNotifications.stop(this@MainActivity);approvalAlerts=false;stopService(Intent(this@MainActivity,AutoConnectionService::class.java));AutoRuntime.stop();secure.forget();paired=false;selected=null;confirmForget=false;status="Kopplung gelöscht"}){Text("Löschen")}},dismissButton={TextButton(onClick={confirmForget=false}){Text("Abbrechen")}})
 }}
 @Composable private fun SessionScreen(session:Session,onBack:()->Unit){
  val listState=rememberLazyListState()
  var composerHeight by remember { mutableIntStateOf(60) }
  val density=LocalDensity.current
  var followLatest by remember { mutableStateOf(preferences.autoFollow) }
  LaunchedEffect(preferences.autoFollow){followLatest=preferences.autoFollow}
  val scope=rememberCoroutineScope()
  // Only explicit user scrolling suspends following. Stable keys and forward
  // layout preserve the reading position even while the live entry grows.
  val manualScroll=remember(listState){object:NestedScrollConnection{
   override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset{
    if(source==NestedScrollSource.UserInput && available.y!=0f)followLatest=false
    return Offset.Zero
   }
   override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset{
    if(source==NestedScrollSource.UserInput && preferences.autoFollow && !listState.canScrollForward)followLatest=true
    return Offset.Zero
   }
  }}
  LaunchedEffect(listState){
   snapshotFlow { Triple(listState.isScrollInProgress,listState.canScrollForward,listState.canScrollBackward) }
    .distinctUntilChanged().collect{(scrolling,canGoNewer,canGoOlder)->
     if(preferences.autoFollow && !scrolling && !canGoNewer)followLatest=true
     if(scrolling && !canGoOlder && cursor.isNotEmpty() && !loading && connected)history()
    }
  }
  LaunchedEffect(listState){
   snapshotFlow { listOf(followLatest,preferences.autoFollow,entries.toList(),questions.toList(),approvals.toList(),listState.layoutInfo.viewportSize.height,listState.layoutInfo.totalItemsCount,listState.isScrollInProgress,listState.canScrollForward) }
    .collect{if(followLatest && !listState.isScrollInProgress && listState.canScrollForward)listState.scrollToItem((listState.layoutInfo.totalItemsCount-1).coerceAtLeast(0))}
  }
  Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()){
   if(questions.isNotEmpty())TextButton(onClick={followLatest=false;scope.launch{listState.scrollToItem((1+consoleRows(entries).size).coerceAtMost((listState.layoutInfo.totalItemsCount-1).coerceAtLeast(0)))}}){Text("${questions.size} Rückfrage(n) · Antworten anzeigen")}
   Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface.copy(alpha=0.65f)).padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
    TextButton(onClick=onBack){Text("‹")}
    Column(Modifier.weight(1f)){
     Text(session.name,style=MaterialTheme.typography.titleMedium,maxLines=1)
     Text(listOf(status,session.model).filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace,color=if(workActive)MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,modifier=Modifier.clickable{errorDetails=status},maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    SettingsButton{openSettings()}
    if(activeTurn.isNotBlank())TextButton(enabled=connected,onClick={send("interrupt",JSONObject().put("turn",activeTurn))}){Text("Stopp")}
   }
   Notices()
   if(!connected)TextButton(onClick={connect()}){Text("Neu verbinden")}
   if(commandBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
   if(commandText!=null)AlertDialog(onDismissRequest={commandText=null;commandModels=emptyList()},title={Text("Codex-Kommando")},text={
    LazyColumn(Modifier.heightIn(max=420.dp)){
     item{SelectionContainer{Text(commandText.orEmpty())}}
     items(commandModels,key={it.first}){model->TextButton(enabled=!commandBusy,onClick={runSlash(model.first)}){Text(model.second)}}
    }
   },confirmButton={TextButton(onClick={commandText=null;commandModels=emptyList()}){Text("Schließen")}})

   Box(Modifier.weight(1f).fillMaxWidth()){
    LazyColumn(Modifier.fillMaxSize().nestedScroll(manualScroll),state=listState,
     contentPadding=PaddingValues(start=12.dp,end=12.dp,top=8.dp,bottom=116.dp),
     verticalArrangement=Arrangement.spacedBy(if(preferences.compact)4.dp else 10.dp,Alignment.Bottom)){

     item(key="history"){
      if(cursor.isNotEmpty())TextButton(enabled=!loading&&connected,onClick={followLatest=false;history()}){Text(if(loading)"Lädt …" else "Ältere Beiträge laden")}
      else if(loading)Text("Verlauf wird geladen …",modifier=Modifier.padding(12.dp))
     }
     items(consoleRows(entries),key={"entry:"+it.first().id}){rows->
      val e=rows.first()
      if(e.assistant)MarkdownMessage(e.text)
      else if(e.kind in listOf("commandExecution","fileChange"))ToolGroup(rows.map{it.text}){followLatest=false}
      else Surface(Modifier.fillMaxWidth(),color=Color.White.copy(alpha=.025f),contentColor=Color(0xFFBBBBBB),shape=RoundedCornerShape(4.dp)){
       SelectionContainer{Text(e.text,modifier=Modifier.padding(horizontal=8.dp,vertical=8.dp),fontFamily=FontFamily.Monospace,fontSize=preferences.fontSize.sp,lineHeight=(preferences.fontSize*1.45f).sp)}
      }
     }

 items(questions,key={"question:"+it.id}){q->QuestionCard(q,answers,connected&&questionSending[q.id]!=true,{field,value->answers[q.id+":"+field]=value},{submitQuestion(q)},{dismissQuestion(q)})}

 items(approvals,key={"approval:"+it.id}){a->Card{Column(Modifier.padding(12.dp)){Text("Freigabe erforderlich",style=MaterialTheme.typography.titleMedium);Text(a.text.take(4000));Row{Button(onClick={decideApproval(a,true)}){Text("Erlauben")};TextButton(onClick={decideApproval(a,false)}){Text("Ablehnen")}}}}}
     item(key="latest"){Spacer(Modifier.height(1.dp))}

    }
    if(!followLatest)FilledTonalButton(onClick={followLatest=true;scope.launch{listState.scrollToItem((listState.layoutInfo.totalItemsCount-1).coerceAtLeast(0))}},modifier=Modifier.align(Alignment.BottomEnd).padding(end=12.dp,bottom=with(density){composerHeight.toDp()}+8.dp)){Text("Zum neuesten Beitrag ↓")}
    // Composer is a sibling overlay. Its growth never resizes the history viewport.
    Column(Modifier.align(Alignment.BottomCenter).zIndex(2f).fillMaxWidth().onSizeChanged{composerHeight=it.height}){
   if(connected && (workActive || approvals.isNotEmpty() || questions.isNotEmpty() || runtimeWaiting)){
    val waiting=runtimeWaiting || approvals.isNotEmpty() || questions.any{it.blocking}
    WorkIndicator(if(approvals.isNotEmpty())"Wartet auf Freigabe" else if(questions.any{it.blocking})"Wartet auf deine Antwort" else if(questions.isNotEmpty())"Rückfrage offen" else if(runtimeWaiting)"Wartet auf deine Eingabe" else workPhase,!waiting)
   }
   if(readingFiles)Text("Dateien werden eingelesen …",modifier=Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
   (attached[session.id]?:emptyList()).forEach{file->
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
     Text("${file.name} · ${(file.bytes.size+1023)/1024} KiB",modifier=Modifier.weight(1f),maxLines=1,style=MaterialTheme.typography.bodySmall)
     TextButton(enabled=!preparingMessage&&!sendingMessage,onClick={attached[session.id]=(attached[session.id]?:emptyList()).filterNot{it.id==file.id}}){Text("Entfernen")}
    }
   }

     var inputFocused by remember { mutableStateOf(false) }
     val inputBorder by animateColorAsState(if(inputFocused)MaterialTheme.colorScheme.primary.copy(alpha=.5f) else MaterialTheme.colorScheme.outline.copy(alpha=.3f),label="inputFocus")
     Surface(modifier=Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=4.dp),shape=RoundedCornerShape(16.dp),
      color=MaterialTheme.colorScheme.surface.copy(alpha=.88f),contentColor=MaterialTheme.colorScheme.onSurface,border=BorderStroke(.5.dp,inputBorder)){
      Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom){
       // Fixed touch target: open the picker directly, including while a reply is running.
       IconButton(enabled=!readingFiles&&!preparingMessage,onClick={pickerThread=session.id;pickFiles.launch(arrayOf("*/*"))},modifier=Modifier.requiredSize(48.dp)){
        Icon(painterResource(R.drawable.ic_add),contentDescription="Dateien anhängen",tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(24.dp))
       }
       BasicTextField(value=drafts[session.id]?:"",onValueChange={if(it.length<=16000)drafts[session.id]=it},maxLines=5,
        textStyle=MaterialTheme.typography.bodyMedium.copy(color=MaterialTheme.colorScheme.onSurface),
        keyboardOptions=KeyboardOptions(imeAction=if(preferences.enterSends)ImeAction.Send else ImeAction.Default),keyboardActions=KeyboardActions(onSend={sendDraft()}),
        cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
        modifier=Modifier.weight(1f).onPreviewKeyEvent{event->if(preferences.enterSends&&event.key==Key.Enter&&!event.isShiftPressed){if(event.type==KeyEventType.KeyDown)sendDraft();true}else false}.onFocusChanged{inputFocused=it.isFocused}.heightIn(min=48.dp).padding(vertical=14.dp,horizontal=2.dp),
        decorationBox={inner->Box{if((drafts[session.id]?:"").isEmpty())Text("Nachricht an Codex",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
       if((drafts[session.id]?:"").isBlank() && attached[session.id].isNullOrEmpty())IconButton(enabled=!preparingMessage&&!sendingMessage,onClick={startSpeech()},modifier=Modifier.size(48.dp)){Icon(painterResource(R.drawable.ic_mic),contentDescription="Nachricht diktieren",tint=MaterialTheme.colorScheme.primary)}
       else IconButton(modifier=Modifier.size(48.dp),enabled=connected&&sessionReady&&!commandBusy&&!readingFiles&&!preparingMessage&&!sendingMessage,onClick={sendDraft()}){
        if(preparingMessage||sendingMessage)CircularProgressIndicator(modifier=Modifier.size(22.dp),strokeWidth=2.dp)
        else Icon(painterResource(R.drawable.ic_send_up),contentDescription=if(activeTurn.isBlank())"Nachricht senden" else "Laufende Anfrage ergänzen",modifier=Modifier.size(24.dp))
       }
      }
     }
    }
   }
  }
 }
 @Composable private fun WorkIndicator(label:String,running:Boolean){
  var frame by remember { mutableIntStateOf(0) }
  var elapsed by remember { mutableLongStateOf(0L) }
  val frames=listOf("⠋","⠙","⠹","⠸","⠼","⠴","⠦","⠧","⠇","⠏")
  LaunchedEffect(running){while(running){delay(80);frame=(frame+1)%frames.size;elapsed=if(workStarted>0)(SystemClock.elapsedRealtime()-workStarted)/1000 else 0}}
  Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(start=16.dp,end=16.dp,top=16.dp,bottom=12.dp).clearAndSetSemantics{contentDescription=label},
   verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
   Text(if(running)frames[frame] else "◇",fontFamily=FontFamily.Monospace,color=if(running)MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
   Text(label+if(running&&elapsed>0)" · ${elapsed/60}m ${elapsed%60}s" else "",style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
 }
 override fun onStart(){super.onStart();ApprovalNotifications.foreground=true;approvalAlerts=getSharedPreferences("notifications",MODE_PRIVATE).getBoolean("approvals",false);ApprovalNotifications.update(this,PhoneRuntime);phoneChanged();if(paired&&!manuallyDisconnected&&preferences.reconnect&&!connected)connect();phoneChanged()}
 override fun onResume(){super.onResume();ensureApprovalConnection();phoneChanged()}
 override fun onStop(){ApprovalNotifications.foreground=false;ApprovalNotifications.update(this,PhoneRuntime);super.onStop()}
 override fun onSaveInstanceState(outState:Bundle){outState.putBoolean("manualDisconnect",manuallyDisconnected);outState.putString("speechThread",speechThread);selected?.let{outState.putString("sessionId",it.id);outState.putString("sessionName",it.name);outState.putString("sessionCwd",it.cwd);outState.putString("draft",drafts[it.id]?:"")};super.onSaveInstanceState(outState)}
 override fun onDestroy(){PhoneRuntime.listeners.remove(phoneChanged);disconnect();worker.shutdownNow();super.onDestroy()}
}
