package org.example.codexdock
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
class UpdateManifestTest {
 private val key=KeyPairGenerator.getInstance("EC").apply{initialize(ECGenParameterSpec("secp256r1"))}.generateKeyPair()
 private val now=1_800_000_000L
 private fun payload()=JSONObject().put("schema",1).put("packageName",UpdateManifest.PACKAGE).put("versionCode",2).put("versionName","0.2.0").put("issuedAt",now-60).put("expiresAt",now+600).put("apkUrl","https://updates.example.invalid/codex-dock/app.apk").put("sha256","a".repeat(64)).put("size",1234)
 private fun sign(v:JSONObject):ByteArray{val b=v.toString().toByteArray();val sig=Signature.getInstance("SHA256withECDSA").apply{initSign(key.private);update(b)}.sign();return JSONObject().put("payload",Base64.getEncoder().encodeToString(b)).put("signature",Base64.getEncoder().encodeToString(sig)).toString().toByteArray()}
 private fun verify(b:ByteArray,highest:Long=1)=UpdateManifest.verify(b,key.public.encoded,now,1,highest)
 @Test fun valid(){assertEquals(2L,verify(sign(payload())).versionCode)}
 @Test fun tampering(){val e=JSONObject(sign(payload()).toString(Charsets.UTF_8));e.put("payload",Base64.getEncoder().encodeToString(payload().put("versionCode",3).toString().toByteArray()));assertThrows(Exception::class.java){verify(e.toString().toByteArray())}}
 @Test fun expired(){assertThrows(Exception::class.java){verify(sign(payload().put("expiresAt",now-1)))}}
 @Test fun rollback(){assertThrows(Exception::class.java){verify(sign(payload()),3)}}
 @Test fun wrongPackage(){assertThrows(Exception::class.java){verify(sign(payload().put("packageName","other")))}}
 @Test fun unexpectedUrl(){for(u in listOf("http://updates.example.invalid/codex-dock/a.apk","https://attacker.invalid/codex-dock/a.apk","https://updates.example.invalid/codex-dock/../other.apk","https://updates.example.invalid/codex-dock/%2e%2e/a.apk")){assertThrows(Exception::class.java){verify(sign(payload().put("apkUrl",u)))}}}
 @Test fun oversized(){assertThrows(Exception::class.java){verify(sign(payload().put("size",UpdateManifest.MAX_APK+1)))}}
}
