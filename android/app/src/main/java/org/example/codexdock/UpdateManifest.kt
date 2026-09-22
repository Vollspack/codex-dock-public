package org.example.codexdock

import org.json.JSONObject
import java.net.URI
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class UpdateManifest(val versionCode:Long,val versionName:String,val apkUrl:String,val sha256:String,val size:Long,val expiresAt:Long){
 companion object {
  const val HOST="updates.example.invalid"
  const val PREFIX="/codex-dock/"
  const val PACKAGE="org.example.codexdock"
  const val MAX_APK=150L*1024*1024
  fun validateUrl(value:String){val u=URI(value);require(u.scheme=="https"&&u.host==HOST&&(u.port==-1||u.port==443)&&u.rawUserInfo==null&&u.rawQuery==null&&u.rawFragment==null&&u.rawPath.startsWith(PREFIX)&&u.normalize()==u&&!u.rawPath.contains('%')){"Ungültige Update-Adresse"}}
  fun verify(envelope:ByteArray,publicKey:ByteArray,now:Long,installed:Long,highest:Long):UpdateManifest{
   require(envelope.size<=32768){"Update-Metadaten zu groß"}
   val e=JSONObject(envelope.toString(Charsets.UTF_8));require(e.length()==2)
   val body=Base64.getDecoder().decode(e.getString("payload"));val signature=Base64.getDecoder().decode(e.getString("signature"));require(body.size<=16384&&signature.size<=80)
   val key=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKey))
   val verifier=Signature.getInstance("SHA256withECDSA");verifier.initVerify(key);verifier.update(body);require(verifier.verify(signature)){"Update-Signatur ungültig"}
   val v=JSONObject(body.toString(Charsets.UTF_8));require(v.getInt("schema")==1&&v.getString("packageName")==PACKAGE)
   val issued=v.getLong("issuedAt");val expires=v.getLong("expiresAt");require(issued<=now+300&&expires>now&&expires>issued&&expires-issued<=30L*24*3600){"Update-Metadaten abgelaufen oder ungültig"}
   val code=v.getLong("versionCode");require(code>0&&code>=installed&&code>=highest){"Ältere Update-Version abgewiesen"}
   val url=v.getString("apkUrl");validateUrl(url)
   val hash=v.getString("sha256");require(hash.matches(Regex("[0-9a-f]{64}")))
   val size=v.getLong("size");require(size in 1..MAX_APK)
   val name=v.getString("versionName");require(name.length in 1..64)
   return UpdateManifest(code,name,url,hash,size,expires)
  }
  fun sha256(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
 }
}
