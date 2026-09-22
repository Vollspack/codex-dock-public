package org.example.codexdock

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

internal object AutoNotifications {
 private const val CHANNEL="auto_messages"
 private const val ID=902
 fun channels(c:Context){val m=c.getSystemService(NotificationManager::class.java);m.createNotificationChannel(NotificationChannel(CHANNEL,"Android Auto · Antworten",NotificationManager.IMPORTANCE_DEFAULT));m.createNotificationChannel(NotificationChannel("auto_connection","Android Auto · Verbindung",NotificationManager.IMPORTANCE_LOW))}
 fun open(c:Context)=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
 fun clear(c:Context){c.getSystemService(NotificationManager::class.java).cancel(ID)}
 fun message(c:Context,thread:String,epoch:Int,title:String,msg:AutoMessage){
  if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(c,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
  channels(c)
  fun action(kind:String,mutable:Boolean):PendingIntent {
   val i=Intent(c,AutoReplyReceiver::class.java).setAction(kind).setData(android.net.Uri.parse("codexdock://auto/$epoch/$kind")).putExtra("thread",thread).putExtra("epoch",epoch).putExtra("instance",AutoRuntime.notificationToken)
   return PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_UPDATE_CURRENT or if(mutable)PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
  }
  val reply=NotificationCompat.Action.Builder(R.drawable.ic_mic,"Antworten",action("reply",true)).addRemoteInput(RemoteInput.Builder("reply").setLabel("Nachricht an Codex").build()).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).build()
  val read=NotificationCompat.Action.Builder(R.drawable.ic_add,"Gelesen",action("read",false)).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build()
  val body=if(msg.text.length>3500)msg.text.take(3500)+"\n[Fortsetzung am Handy]" else msg.text
  val style=NotificationCompat.MessagingStyle(Person.Builder().setName("Du").setKey("self").build()).setConversationTitle(title).addMessage(body,msg.time,Person.Builder().setName("Codex").setKey("codex").build())
  val n=NotificationCompat.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_auto).setContentTitle(title).setContentText(body).setStyle(style).setContentIntent(open(c)).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_MESSAGE).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).addAction(reply).addAction(read).extend(NotificationCompat.CarExtender()).build()
  c.getSystemService(NotificationManager::class.java).notify(ID,n)
 }
}
class AutoReplyReceiver:BroadcastReceiver(){
 override fun onReceive(context:Context,intent:Intent){
  if(intent.getStringExtra("instance")!=AutoRuntime.notificationToken)return
  val thread=intent.getStringExtra("thread")?:return;val epoch=intent.getIntExtra("epoch",-1)
  if(!AutoRuntime.state.accepts(thread,epoch))return
  if(intent.action=="read")AutoNotifications.clear(context)
  else if(intent.action=="reply"){
   val text=RemoteInput.getResultsFromIntent(intent)?.getCharSequence("reply")?.toString()?:return
   if(AutoRuntime.reply(thread,epoch,text))AutoNotifications.clear(context)
  }
 }
}
/** Explicitly enabled from the phone; never automatically started at boot. */
class AutoConnectionService:Service(){
 private var acquired=false
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  if(intent?.action=="stop"){stopSelf();return START_NOT_STICKY}
  AutoNotifications.channels(this)
  val stop=PendingIntent.getService(this,0,Intent(this,AutoConnectionService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
  val notification=NotificationCompat.Builder(this,"auto_connection").setSmallIcon(R.drawable.ic_auto).setContentTitle("Codex Dock · Android Auto").setContentText("Session-Verbindung aktiv").setContentIntent(AutoNotifications.open(this)).setOngoing(true).addAction(0,"Beenden",stop).build()
  startForeground(901,notification)
  if(!acquired){acquired=true;AutoRuntime.acquire(this)}
  intent?.getStringExtra("thread")?.takeIf{it.isNotBlank()}?.let{AutoRuntime.select(it)}
  return START_NOT_STICKY
 }
 override fun onDestroy(){if(acquired)AutoRuntime.release();super.onDestroy()}
}
