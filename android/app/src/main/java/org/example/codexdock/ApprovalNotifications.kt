package org.example.codexdock

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** No command text is copied to the notification or persisted. */
internal object ApprovalNotifications {
 const val OPEN="org.example.codexdock.OPEN_APPROVAL"
 private const val CHANNEL="approval_requests"
 private const val CONNECTION="approval_connection"
 private const val STATUS_ID=910
 var foreground=false
 private val notices=ApprovalNoticeState()
 fun permitted(c:Context)= (Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(c,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
 fun channels(c:Context){val m=c.getSystemService(NotificationManager::class.java);m.createNotificationChannel(NotificationChannel(CHANNEL,"Freigaben erforderlich",NotificationManager.IMPORTANCE_HIGH));m.createNotificationChannel(NotificationChannel(CONNECTION,"Freigaben · Hintergrundverbindung",NotificationManager.IMPORTANCE_LOW))}
 fun open(c:Context,thread:String):PendingIntent {
  val i=Intent(c,MainActivity::class.java).setAction(OPEN).setData(Uri.Builder().scheme("codexdock").authority("approval").appendPath(thread).build()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("thread",thread).putExtra("instance",PhoneRuntime.notificationToken)
  return PendingIntent.getActivity(c,0,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
 }
 fun clear(c:Context){
  val m=c.getSystemService(NotificationManager::class.java)
  notices.clear().forEach{m.cancel(it,911)}
  // Also retire notifications left by an earlier process; no persisted request can be approved.
  m.activeNotifications.filter{it.tag?.startsWith("approval:")==true}.forEach{m.cancel(it.tag,it.id)}
 }
 fun update(c:Context,runtime:SessionRuntime){
  val m=c.getSystemService(NotificationManager::class.java)
  if(foreground||!permitted(c)){clear(c);return}
  val change=notices.update(runtime.state.thread,runtime.state.approvals.keys+runtime.state.questions.keys,false)
  change.remove.forEach{m.cancel(it,911)}
  if(change.add.isEmpty())return
  channels(c)
  change.add.forEach{tag->
   val n=NotificationCompat.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle("Codex benötigt deine Antwort").setContentText(runtime.title()).setStyle(NotificationCompat.BigTextStyle().bigText("${runtime.title()}\nTippen, um die Anfrage in der Session zu prüfen.")).setContentIntent(open(c,runtime.state.thread)).setAutoCancel(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_REMINDER).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPriority(NotificationCompat.PRIORITY_HIGH).build()
   m.notify(tag,911,n)
  }
 }
 fun connection(c:Context):Notification {
  channels(c)
  val stop=PendingIntent.getService(c,0,Intent(c,ApprovalConnectionService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
  return NotificationCompat.Builder(c,CONNECTION).setSmallIcon(R.drawable.ic_notification).setContentTitle("Codex Dock · Freigabehinweise aktiv").setContentText("Hintergrundverbindung für die zuletzt gewählte Session").setContentIntent(open(c,PhoneRuntime.state.thread)).setOngoing(true).setSilent(true).addAction(0,"Beenden",stop).build()
 }
 fun start(c:Context,thread:String){ContextCompat.startForegroundService(c,Intent(c,ApprovalConnectionService::class.java).putExtra("thread",thread))}
 fun stop(c:Context){c.getSharedPreferences("notifications",Context.MODE_PRIVATE).edit().putBoolean("approvals",false).apply();c.stopService(Intent(c,ApprovalConnectionService::class.java));PhoneRuntime.stop();clear(c)}
 fun foregroundId()=STATUS_ID
}

/** Started while the phone UI is visible, independently of Android Auto. */
class ApprovalConnectionService:Service(){
 private var acquired=false
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  if(intent?.action=="stop"){
   getSharedPreferences("notifications",MODE_PRIVATE).edit().putBoolean("approvals",false).apply()
   stopSelf();return START_NOT_STICKY
  }
  startForeground(ApprovalNotifications.foregroundId(),ApprovalNotifications.connection(this))
  if(!ApprovalNotifications.permitted(this)||!getSharedPreferences("notifications",MODE_PRIVATE).getBoolean("approvals",false)){stopSelf();return START_NOT_STICKY}
  if(!acquired){acquired=true;PhoneRuntime.acquire(this)}
  intent?.getStringExtra("thread")?.takeIf{it.isNotBlank()}?.let{PhoneRuntime.select(it)}
  getSystemService(NotificationManager::class.java).notify(ApprovalNotifications.foregroundId(),ApprovalNotifications.connection(this))
  return START_NOT_STICKY
 }
 override fun onDestroy(){if(acquired)PhoneRuntime.release();ApprovalNotifications.clear(this);super.onDestroy()}
}
