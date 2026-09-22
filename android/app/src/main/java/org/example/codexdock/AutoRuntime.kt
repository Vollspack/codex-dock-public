package org.example.codexdock

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** Main-thread confined. The existing pinned TLS client and device identity are reused. */
internal object AutoRuntime : SessionRuntime(true)
internal object PhoneRuntime : SessionRuntime(false)

internal open class SessionRuntime(private val carMode:Boolean) {
 val notificationToken=UUID.randomUUID().toString()
 val state=AutoState()
 val threads=mutableListOf<AutoThread>()
 val listeners=linkedSetOf<()->Unit>()
 var status="Nicht verbunden";private set
 var deliveryNotice="";private set
 var connected=false;private set
 private var app:Context?=null
 private var socket:WebSocket?=null
 private val main=Handler(Looper.getMainLooper())
 private val worker=Executors.newSingleThreadExecutor()
 private var generation=0
 private var leases=0
 private var asyncSupported=false
 private var busy=false
 private data class Pending(val first:String,val second:String,val third:Int,val revision:Long)
 private var workRevision=0L
 private val pending=mutableMapOf<String,Pending>()
 private val reconnect=Runnable{if(leases>0)connect()}
 private val refresh=object:Runnable{override fun run(){if(leases>0){if(connected&&asyncSupported&&state.ready&&!pending.values.any{it.first=="question_states"})request("question_states");if(carMode&&connected&&!pending.values.any{it.first=="history"}){if(state.ready)request("history") else if(state.thread.isBlank())request("list")};main.postDelayed(this,15000)}}}
 fun acquire(context:Context){app=context.applicationContext;if(leases++==0){connect();main.postDelayed(refresh,15000)}}
 fun release(){leases=(leases-1).coerceAtLeast(0);if(leases==0)stop()}
 fun stop(){leases=0;generation++;main.removeCallbacks(reconnect);main.removeCallbacks(refresh);socket?.cancel();socket=null;connected=false;busy=false;pending.clear();state.disconnected();app?.let{if(carMode)AutoNotifications.clear(it) else ApprovalNotifications.clear(it)};status="Getrennt";changed()}
 fun changed(){if(!carMode)app?.let{ApprovalNotifications.update(it,this)};listeners.toList().forEach{it()}}
 fun connect(){
  val context=app?:return
  generation++;val attempt=generation;socket?.cancel();socket=null;connected=false;busy=false;pending.clear();state.disconnected();if(carMode)AutoNotifications.clear(context) else ApprovalNotifications.clear(context);status="Verbinden …";changed()
  worker.execute{try{
   val secure=SecureConnection(context);check(secure.paired);secure.loadClient()
   val ws=secure.client!!.newWebSocket(Request.Builder().url(secure.endpoint+"/v1/channel").build(),object:WebSocketListener(){
    override fun onOpen(webSocket:WebSocket,response:Response){main.post{if(attempt!=generation){webSocket.cancel();return@post};socket=webSocket;connected=true;status="Verbunden";request("list");if(state.thread.isNotBlank())request("subscribe");changed()}}
    override fun onMessage(webSocket:WebSocket,text:String){if(text.length>1048576){webSocket.cancel();return};main.post{if(attempt==generation&&socket===webSocket)receive(text)}}
    override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){main.post{if(attempt==generation)lost()}}
    override fun onClosing(webSocket:WebSocket,code:Int,reason:String){webSocket.close(code,null)}
    override fun onClosed(webSocket:WebSocket,code:Int,reason:String){main.post{if(attempt==generation)lost()}}
   });main.post{if(attempt!=generation)ws.cancel() else socket=ws}
  }catch(_:Exception){main.post{if(attempt==generation)lost()}}}
 }
 private fun lost(){if(pending.values.any{it.first in listOf("send","steer","decision","answer")})deliveryNotice="Bestätigung fehlt. Vor erneutem Senden Verlauf prüfen.";generation++;socket?.cancel();socket=null;connected=false;busy=false;pending.clear();state.disconnected();app?.let{if(carMode)AutoNotifications.clear(it) else ApprovalNotifications.clear(it)};status="Broker nicht erreichbar – neuer Versuch in 5 Sekunden";changed();main.removeCallbacks(reconnect);if(leases>0)main.postDelayed(reconnect,5000)}
 fun select(id:String){if(id==state.thread)return;state.select(id);app?.let{if(carMode)AutoNotifications.clear(it) else ApprovalNotifications.clear(it)};if(connected){if(id.isBlank())request("list") else request("subscribe")};changed()}
 fun title()=threads.firstOrNull{it.id==state.thread}?.title?:"Codex Dock"
 private fun request(action:String,extra:JSONObject=JSONObject()):Boolean {
  if(!connected)return false
  val id=UUID.randomUUID().toString();extra.put("id",id).put("action",action)
  if(action!="list")extra.put("thread",state.thread)
  pending[id]=Pending(action,state.thread,state.epoch,workRevision)
  if(socket?.send(extra.toString())!=true){pending.remove(id);return false}
  main.postDelayed({if(pending.remove(id)!=null){deliveryNotice="Bestätigung fehlt. Vor erneutem Senden Verlauf prüfen.";lost()}},30000)
  return true
 }
 fun reply(thread:String,epoch:Int,text:String):Boolean {
  if(!state.accepts(thread,epoch)||busy||text.isBlank()||text.length>16000)return false
  if(text.trimStart().startsWith("/")){status="CLI-Kommandos bitte am Handy ausführen";changed();return false}
  deliveryNotice=""
  busy=request(if(state.turn.isBlank())"send" else "steer",JSONObject().put("text",text).put("turn",state.turn))
  status=if(busy)"Nachricht gesendet – Bestätigung ausstehend" else "Nicht gesendet";changed();return busy
 }
 fun decide(thread:String,epoch:Int,id:String,allow:Boolean):Boolean {
  val approval=state.takeApproval(thread,epoch,id)?:return false
  if(carMode&&allow&&(!approval.canAllow||approval.text.length>1000)){status="Lange Freigabe bitte am Handy prüfen";state.approvals[id]=approval;changed();return false}
  val sent=request("decision",JSONObject().put("request",id).put("decision",if(allow)"accept" else "decline"))
  if(!sent){state.approvals[id]=approval;status="Entscheidung nicht gesendet"}
  changed();return sent
 }
 fun answer(thread:String,epoch:Int,id:String,values:Map<String,String>):Boolean {
  val q=state.takeQuestion(thread,epoch,id,values)?:return false
  val sent=request("answer",JSONObject().put("request",id).put("answers",JSONObject(values)))
  if(!sent){state.questions[id]=q;status="Antwort nicht gesendet"}
  changed();return sent
 }
 private fun receive(text:String){try{
  val v=JSONObject(text)
  if(v.has("id")){
   val p=pending.remove(v.optString("id"))?:return
   if(p.first!="list"&&(p.second!=state.thread||p.third!=state.epoch))return
   if(v.has("error")){busy=false;status=v.optString("error");changed();return}
   val r=v.optJSONObject("result")?:JSONObject()
   when(p.first){
    "list"->{threads.clear();val a=r.optJSONArray("data");for(i in 0 until (a?.length()?:0)){val t=a!!.getJSONObject(i);threads.add(AutoThread(t.optString("id"),t.optString("name").ifBlank{t.optString("preview").take(80).ifBlank{"Codex-Session"}}))}}
    "subscribe"->{asyncSupported=r.optBoolean("asyncQuestions");state.ready=false;request("history")}
    "question_states"->{state.updateAsyncStates(r)}
    "history"->{state.updateAsyncStates(r);val a=r.optJSONArray("data");if(p.revision==workRevision)state.turn="";for(i in (a?.length()?:0)-1 downTo 0){val t=a!!.getJSONObject(i);if(p.revision==workRevision&&t.optString("status")=="inProgress")state.turn=t.optString("id");val items=t.optJSONArray("items");for(j in 0 until (items?.length()?:0))state.add(items!!.getJSONObject(j),t.optString("id"),asyncSupported)};state.ready=true}
    "send"->{busy=false;if(p.revision==workRevision)state.turn=r.optJSONObject("turn")?.optString("id").orEmpty();status=if(state.turn.isBlank())"Bereit" else "Codex arbeitet"}
    "steer"->{busy=false;status="Ergänzung angenommen"}
    "decision"->status="Entscheidung übermittelt"
    "answer"->status="Antwort übermittelt"
   }
  }else{
   val p=v.optJSONObject("params")?:JSONObject();val event=v.optString("event")
   if(event=="refresh"&&v.optString("thread")==state.thread){if(state.ready&&!pending.values.any{it.first=="history"})request("history");return}
   if(p.optString("threadId")!=state.thread||state.thread.isBlank())return
   when(event){
    "thread/archived"->{select("");status="Session archiviert"}
    "turn/started"->{workRevision++;state.turn=p.optJSONObject("turn")?.optString("id").orEmpty();status="Codex arbeitet"}
    "turn/completed"->{workRevision++;state.turn="";status="Bereit";request("history")}
    "item/completed"->{val item=p.optJSONObject("item")?:JSONObject();val msg=state.add(item,p.optString("turnId"),false);if(asyncSupported&&item.optString("delivery")=="async"&&!pending.values.any{it.first=="history"})request("history");if(carMode&&msg?.assistant==true)app?.let{AutoNotifications.message(it,state.thread,state.epoch,title(),msg)}}
    "item/commandExecution/requestApproval","item/fileChange/requestApproval"->{val id=v.optString("request");val detail=(p.optString("command")+"\n"+p.optString("reason")).trim().ifBlank{"Dateiänderung: Details am Handy prüfen"};state.approvals[id]=AutoApproval(id,detail,event=="item/commandExecution/requestApproval"&&p.optString("command").isNotBlank());status="Freigabe erforderlich";if(carMode)app?.let{AutoNotifications.message(it,state.thread,state.epoch,title(),AutoMessage(id,"Freigabe erforderlich. Bitte in Codex Dock prüfen.",true))}}
    "serverRequest/resolved"->{state.approvals.remove(v.optString("request"));state.questions.remove(v.optString("request"))}
    "item/tool/requestUserInput"->{val id=v.optString("request");state.questions[id]=QuestionRequest.parse(id,p,state.epoch);status="Rückfrage – bitte am Handy beantworten"}
    else->return
   }
  };changed()
 }catch(_:Exception){status="Auto-Antwort konnte nicht verarbeitet werden";changed()}}
}
