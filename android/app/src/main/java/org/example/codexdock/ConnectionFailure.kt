package org.example.codexdock

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

internal class PairingKeyUpgradeRequired : Exception()

// Do not display arbitrary exception messages: they can contain request data.
internal fun connectionFailure(error: Throwable, httpCode: Int? = null): String {
 if (httpCode == 403) return "Broker lehnt das Gerätezertifikat ab (HTTP 403). Gerätekopplung am Broker prüfen."
 if (httpCode == 429) return "Broker-Verbindungslimit erreicht (HTTP 429). Andere App-Verbindungen schließen und erneut verbinden."
 if (httpCode != null) return "WebSocket-Verbindungsaufbau abgelehnt (HTTP $httpCode)."
 val causes = generateSequence(error) { it.cause }.take(8).toList()
 val detail = causes.map { it.javaClass.simpleName }.distinct().joinToString(" / ")
 val explanation = when {
  causes.any { it is PairingKeyUpgradeRequired } -> "Diese Kopplung verwendet einen alten, für TLS ungeeigneten Geräteschlüssel. Kopplung löschen und den Broker erneut koppeln."
  causes.any { it is SSLPeerUnverifiedException } -> "Broker-Zertifikat konnte nicht bestätigt werden."
  causes.any { it is SSLException } -> "TLS-Verbindungsaufbau fehlgeschlagen. Broker- und Gerätezertifikat prüfen."
  causes.any { it is SocketTimeoutException } -> "Zeitüberschreitung beim Verbinden oder Warten auf den Broker."
  causes.any { it is ConnectException } -> "Broker nicht erreichbar. Adresse, laufenden Broker und Firewall prüfen."
  causes.any { it is UnknownHostException } -> "Broker-Adresse konnte nicht aufgelöst werden."
  else -> "Verbindung abgebrochen oder lokal nicht möglich."
 }
 return "$explanation ($detail)"
}
