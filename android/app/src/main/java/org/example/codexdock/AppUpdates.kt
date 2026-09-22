package org.example.codexdock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class AppUpdates(private val context:Context){
 private val prefs=context.getSharedPreferences("updates",Context.MODE_PRIVATE)
 private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).connectTimeout(10,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(3,TimeUnit.MINUTES).build()
 private val userAgent="Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36 CodexDock/${BuildConfig.VERSION_NAME}"
 private fun get(url:String):Response{UpdateManifest.validateUrl(url);val response=http.newCall(Request.Builder().url(url).header("User-Agent",userAgent).build()).execute();if(!response.isSuccessful||response.protocol!=Protocol.HTTP_2){response.close();error("Update-Server nicht über HTTP/2 erreichbar")};return response}
 fun check():UpdateManifest?{
  check(BuildConfig.IN_APP_UPDATES){"In-App-Updates sind in dieser Ausgabe deaktiviert"}
  val envelope=get("https://${UpdateManifest.HOST}${UpdateManifest.PREFIX}latest.json").use{r->val source=r.body!!.source();require(!source.request(32769)){"Metadaten zu groß"};source.readByteArray()}
  val key=context.assets.open("update-key.der").use{it.readBytes()}
  val m=UpdateManifest.verify(envelope,key,System.currentTimeMillis()/1000,BuildConfig.VERSION_CODE.toLong(),prefs.getLong("highest",0))
  check(prefs.edit().putLong("highest",m.versionCode).commit())
  return m.takeIf{it.versionCode>BuildConfig.VERSION_CODE}
 }
 fun download(m:UpdateManifest):File{
  check(BuildConfig.IN_APP_UPDATES){"In-App-Updates sind in dieser Ausgabe deaktiviert"}
  require(m.expiresAt>System.currentTimeMillis()/1000){"Update-Freigabe abgelaufen; erneut prüfen"}
  val dir=File(context.cacheDir,"updates").apply{mkdirs()};val target=File(dir,"codex-dock.apk");val temp=File(dir,"download.part");temp.delete();target.delete()
  try{
   val digest=MessageDigest.getInstance("SHA-256");var size=0L
   get(m.apkUrl).use{r->require(r.body!!.contentLength()==-1L||r.body!!.contentLength()==m.size);r.body!!.byteStream().use{input->temp.outputStream().use{output->val buf=ByteArray(32768);while(true){val n=input.read(buf);if(n<0)break;size+=n;require(size<=m.size&&size<=UpdateManifest.MAX_APK){"APK zu groß"};digest.update(buf,0,n);output.write(buf,0,n)}}}}
   require(size==m.size&&digest.digest().joinToString(""){"%02x".format(it)}==m.sha256){"APK-Prüfsumme stimmt nicht"}
   verifyDownloaded(temp,m)
   require(temp.renameTo(target));return target
  }finally{temp.delete()}
 }
 fun verifyDownloaded(file:File,m:UpdateManifest){
  require(m.expiresAt>System.currentTimeMillis()/1000 && m.versionCode>=prefs.getLong("highest",0)){"Update erneut prüfen"}
  require(file.length()==m.size)
  val digest=MessageDigest.getInstance("SHA-256")
  file.inputStream().use{input->val buf=ByteArray(32768);while(true){val n=input.read(buf);if(n<0)break;digest.update(buf,0,n)}}
  require(digest.digest().joinToString(""){"%02x".format(it)}==m.sha256){"APK-Prüfsumme stimmt nicht"}
   @Suppress("DEPRECATION") val archive=context.packageManager.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)?:error("Ungültige APK")
   @Suppress("DEPRECATION") val current=context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
   require(archive.packageName==context.packageName&&archive.longVersionCode==m.versionCode&&archive.longVersionCode>current.longVersionCode){"APK-Paket oder Version stimmt nicht"}
   val expected=current.signingInfo?.apkContentsSigners?.map{UpdateManifest.sha256(it.toByteArray())}?.toSet()?:error("App-Signatur fehlt")
   val actual=archive.signingInfo?.apkContentsSigners?.map{UpdateManifest.sha256(it.toByteArray())}?.toSet()?:error("APK-Signatur fehlt")
   require(actual.isNotEmpty()&&actual==expected){"APK stammt nicht vom bisherigen Herausgeber"}
 }
 fun install(file:File){
  if(!context.packageManager.canRequestPackageInstalls()){context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));return}
  val uri=FileProvider.getUriForFile(context,"${context.packageName}.files",file)
  context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
 }
}
