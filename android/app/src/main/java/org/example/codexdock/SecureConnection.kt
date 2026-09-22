package org.example.codexdock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Socket
import java.net.URI
import java.security.*
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

internal fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
internal fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)
internal fun pin(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
internal fun cert(b: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(b.inputStream()) as X509Certificate

class SecureConnection(context: Context) {
 private val prefs = context.getSharedPreferences("broker", Context.MODE_PRIVATE)
 private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
 private var pendingAlias: String? = null
 private var invite: JSONObject? = null
 private var pairingBody: String? = null
 var client: OkHttpClient? = null; private set
 var endpoint: String = prefs.getString("url", "")!!; private set
 val paired get() = endpoint.isNotEmpty() && prefs.contains("certificate")

 private fun http(url: String, expectedPin: String, alias: String? = null, chain: Array<X509Certificate>? = null): OkHttpClient {
  val trust = object : X509TrustManager {
   override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
   override fun checkClientTrusted(c: Array<X509Certificate>, a: String) { throw java.security.cert.CertificateException("Not a server") }
   override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {
    if (c.isEmpty() || pin(c[0].publicKey.encoded) != expectedPin) throw java.security.cert.CertificateException("Broker identity mismatch")
    c[0].checkValidity(); c[0].verify(c[0].publicKey)
   }
  }
  val keys = if (alias == null || chain == null) null else arrayOf<KeyManager>(object : X509ExtendedKeyManager() {
   override fun getClientAliases(k: String?, i: Array<Principal>?) = arrayOf(alias)
   override fun chooseClientAlias(k: Array<String>?, i: Array<Principal>?, s: Socket?) = alias
   override fun chooseEngineClientAlias(k: Array<String>?, i: Array<Principal>?, e: SSLEngine?) = alias
   override fun getServerAliases(k: String?, i: Array<Principal>?) = null
   override fun chooseServerAlias(k: String?, i: Array<Principal>?, s: Socket?) = null
   override fun getCertificateChain(a: String?) = if (a == alias) chain else null
   override fun getPrivateKey(a: String?) = if (a == alias) store.getKey(alias, null) as PrivateKey else null
  })
  val ssl = SSLContext.getInstance("TLSv1.3").apply { init(keys, arrayOf<TrustManager>(trust), SecureRandom()) }
  return OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust)
   .hostnameVerifier { host, _ -> host == URI(url).host }
   .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_3).build()))
   .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
   .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.SECONDS)
   .pingInterval(25, TimeUnit.SECONDS).build()
 }
 fun begin(qr: String): String {
  require(qr.length <= 4096) { "QR-Code zu groß" }
  val v = JSONObject(qr); require(v.getInt("v") == 1) { "Unbekanntes QR-Format" }
  val url = v.getString("url"); val uri = URI(url)
  require(uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && (uri.path.isNullOrEmpty() || uri.path == "")) { "Ungültige Broker-Adresse" }
  val brokerPin = v.getString("pin"); require(brokerPin.matches(Regex("[0-9a-f]{64}")))
  val secret = v.getString("secret"); val id = v.getString("id")
  require(secret.matches(Regex("[A-Za-z0-9_-]{43}")) && id.matches(Regex("[A-Za-z0-9_-]{22}")))
  val remaining = v.getLong("expires") - System.currentTimeMillis()/1000
  require(remaining in 1..180) { "QR-Code ist abgelaufen" }
  cancelPairing()
  val alias = "codex-dock-" + UUID.randomUUID(); pendingAlias = alias
  val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
  gen.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build())
  // Conscrypt signs an already hashed TLS transcript with NONEwithECDSA.
  val pair = gen.generateKeyPair()
  val info = KeyFactory.getInstance(pair.private.algorithm, "AndroidKeyStore").getKeySpec(pair.private, KeyInfo::class.java)
  @Suppress("DEPRECATION")
  require(info.isInsideSecureHardware) { "Dieses Gerät bietet keinen erforderlichen Hardware-Schlüsselschutz" }
  // Exercise the hardware operation needed by mTLS before requesting approval.
  val probe = ByteArray(32).also { SecureRandom().nextBytes(it) }
  val tlsProof = Signature.getInstance("NONEwithECDSA").apply { initSign(pair.private); update(MessageDigest.getInstance("SHA-256").digest(probe)) }.sign()
  check(Signature.getInstance("SHA256withECDSA").run { initVerify(pair.public); update(probe); verify(tlsProof) })
  val pub = b64(pair.public.encoded); val name = android.os.Build.MODEL.take(60).replace('\n',' ').replace('\r',' ')
  val transcript = listOf("codex-dock-pair-v1",brokerPin,id,secret,pub,name).joinToString("\n")
  val signature = Signature.getInstance("SHA256withECDSA").apply { initSign(pair.private); update(transcript.toByteArray(Charsets.UTF_8)) }.sign()
  val body = JSONObject().put("id",id).put("secret",secret).put("publicKey",pub).put("name",name).put("signature",b64(signature)).toString()
  invite = v; pairingBody = body; client = http(url,brokerPin)
  return poll()
 }
 fun poll(): String {
  val v = invite ?: error("Keine Kopplung")
  require(System.currentTimeMillis()/1000 < v.getLong("expires")) { "Kopplung abgelaufen" }
  val req = Request.Builder().url(v.getString("url")+"/pair").post(pairingBody!!.toRequestBody("application/json".toMediaType())).build()
  client!!.newCall(req).execute().use { response ->
   require(response.isSuccessful) { "Kopplung abgewiesen oder geschlossen" }
   val source=response.body!!.source();require(!source.request(16385)) { "Antwort zu groß" }
   val result=JSONObject(source.readUtf8())
   if(result.getString("state")=="pending")return result.getString("code")
   require(result.getString("state")=="approved")
   val leaf=cert(unb64(result.getString("certificate")));val root=cert(unb64(result.getString("ca")))
   require(pin(root.publicKey.encoded)==v.getString("pin"));root.checkValidity();leaf.checkValidity();leaf.verify(root.publicKey)
   val alias=pendingAlias!!;require(leaf.publicKey.encoded.contentEquals(store.getCertificate(alias).publicKey.encoded))
   val old=prefs.getString("alias",null)
   check(prefs.edit().putString("url",v.getString("url")).putString("pin",v.getString("pin")).putString("alias",alias).putString("certificate",result.getString("certificate")).putString("ca",result.getString("ca")).commit())
   if(old!=null && old!=alias)store.deleteEntry(old)
   endpoint=v.getString("url");pendingAlias=null;invite=null;pairingBody=null;loadClient();return "approved"
  }
 }
 fun loadClient() { check(paired);val alias=prefs.getString("alias",null)!!;check(store.containsAlias(alias));val key=store.getKey(alias,null) as PrivateKey;val info=KeyFactory.getInstance(key.algorithm,"AndroidKeyStore").getKeySpec(key,KeyInfo::class.java);if(KeyProperties.DIGEST_NONE !in info.digests)throw PairingKeyUpgradeRequired();client=http(endpoint,prefs.getString("pin",null)!!,alias,arrayOf(cert(unb64(prefs.getString("certificate",null)!!)),cert(unb64(prefs.getString("ca",null)!!)))) }
 fun cancelPairing(){pendingAlias?.let { store.deleteEntry(it) };pendingAlias=null;invite=null;pairingBody=null}
 fun forget(){cancelPairing();prefs.getString("alias",null)?.let { store.deleteEntry(it) };prefs.edit().clear().commit();endpoint="";client?.connectionPool?.evictAll();client=null}
}
