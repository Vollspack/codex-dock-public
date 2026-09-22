package org.example.codexdock

import android.content.Intent
import androidx.car.app.*
import androidx.car.app.validation.HostValidator
import androidx.car.app.model.*
import androidx.car.app.messaging.model.*
import androidx.core.app.Person
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class DockCarAppService:CarAppService(){
 override fun createHostValidator():HostValidator=HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
 override fun onCreateSession():Session=object:Session(){
  override fun onCreateScreen(intent:Intent):Screen {
   AutoRuntime.acquire(carContext)
   lifecycle.addObserver(object:DefaultLifecycleObserver{override fun onDestroy(owner:LifecycleOwner){AutoRuntime.release()}})
   return DockAutoScreen(carContext)
  }
 }
}
private class DockAutoScreen(context:CarContext):Screen(context){
 private val update:()->Unit={invalidate()}
 init{AutoRuntime.listeners.add(update);lifecycle.addObserver(object:DefaultLifecycleObserver{override fun onDestroy(owner:LifecycleOwner){AutoRuntime.listeners.remove(update)}})}
 override fun onGetTemplate():Template {
  val state=AutoRuntime.state
  val list=ItemList.Builder()
  if(!AutoRuntime.connected)return MessageTemplate.Builder("${AutoRuntime.status}\nBroker muss über WLAN oder VPN erreichbar sein. Kopplung zuerst am Handy einrichten.").setTitle("Codex Dock · Auto-Test").setHeaderAction(Action.APP_ICON).addAction(Action.Builder().setTitle("Neu verbinden").setOnClickListener{AutoRuntime.connect()}.build()).build()
  if(state.thread.isBlank()){
   AutoRuntime.threads.take(10).forEach{t->list.addItem(Row.Builder().setTitle(t.title.take(80)).setOnClickListener{AutoRuntime.select(t.id)}.build())}
   list.setNoItemsMessage("Keine geladene Session. Codex am Computer starten.")
   return ListTemplate.Builder().setTitle("Codex Dock · Sessions").setHeaderAction(Action.APP_ICON).setSingleList(list.build()).build()
  }
  val thread=state.thread;val epoch=state.epoch
  list.addItem(Row.Builder().setTitle("Sessions wechseln").addText((AutoRuntime.deliveryNotice.ifBlank{AutoRuntime.status}).take(180)).setOnClickListener{AutoRuntime.select("")}.build())
  if(state.ready){
   val person=Person.Builder().setName("Codex").setKey("codex").build()
   val messages=state.messages.takeLast(5).map{m->CarMessage.Builder().setSender(if(m.assistant)person else Person.Builder().setName("Du").setKey("self").build()).setBody(CarText.create(if(m.text.length>2000)m.text.take(2000)+"\n[Fortsetzung am Handy]" else m.text)).setReceivedTimeEpochMillis(m.time).setRead(true).build()}.ifEmpty{listOf(CarMessage.Builder().setSender(person).setBody(CarText.create("Bereit für deine Nachricht")).setReceivedTimeEpochMillis(System.currentTimeMillis()).setRead(true).build())}
   list.addItem(ConversationItem.Builder().setId(thread).setTitle(CarText.create(AutoRuntime.title().take(80))).setSelf(Person.Builder().setName("Du").setKey("self").build()).setGroupConversation(false).setMessages(messages).setConversationCallback(object:ConversationCallback{
    override fun onMarkAsRead(){AutoNotifications.clear(carContext)}
    override fun onTextReply(replyText:String){if(state.accepts(thread,epoch))screenManager.push(AutoReplyScreen(carContext,thread,epoch,replyText))}
   }).build())
   state.approvals.values.take(3).forEach{a->list.addItem(Row.Builder().setTitle("Freigabe prüfen").addText(a.text.take(120)).setOnClickListener{screenManager.push(AutoApprovalScreen(carContext,thread,epoch,a))}.build())}
  }else list.addItem(Row.Builder().setTitle("Session wird geladen …").build())
  return ListTemplate.Builder().setTitle(AutoRuntime.title().take(80)).setHeaderAction(Action.APP_ICON).setSingleList(list.build()).build()
 }
}
private class AutoReplyScreen(context:CarContext,private val thread:String,private val epoch:Int,private val text:String):Screen(context){
 private var attempted=false
 override fun onGetTemplate():Template {
  val valid=AutoRuntime.state.accepts(thread,epoch)&&text.length<=16000&&!attempted
  val b=MessageTemplate.Builder(if(text.length>2000)"Diktat zu lang. Bitte am Handy eingeben." else text.ifBlank{"Kein Text erkannt"}).setTitle("Diktat prüfen").setHeaderAction(Action.BACK)
  if(valid&&text.isNotBlank()&&text.length<=2000)b.addAction(Action.Builder().setTitle("Senden").setOnClickListener{attempted=true;if(AutoRuntime.reply(thread,epoch,text))screenManager.pop() else invalidate()}.build())
  return b.build()
 }
}
private class AutoApprovalScreen(context:CarContext,private val thread:String,private val epoch:Int,private val approval:AutoApproval):Screen(context){
 override fun onGetTemplate():Template {
  val valid=AutoRuntime.state.accepts(thread,epoch)&&AutoRuntime.state.approvals.containsKey(approval.id)
  val detail=if(!valid)"Freigabe nicht mehr aktuell" else if(approval.text.length>1000||!approval.canAllow)"Für diese Freigabe sind weitere Details erforderlich. Im Stand am Handy prüfen." else approval.text
  val b=MessageTemplate.Builder(detail).setTitle("Freigabe bestätigen").setHeaderAction(Action.BACK)
  if(valid){
   if(approval.text.length<=1000&&approval.canAllow)b.addAction(Action.Builder().setTitle("Erlauben").setOnClickListener{AutoRuntime.decide(thread,epoch,approval.id,true);screenManager.pop()}.build())
   b.addAction(Action.Builder().setTitle("Ablehnen").setOnClickListener{AutoRuntime.decide(thread,epoch,approval.id,false);screenManager.pop()}.build())
  };return b.build()
 }
}
