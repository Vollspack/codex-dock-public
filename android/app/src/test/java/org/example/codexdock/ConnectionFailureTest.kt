package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException

class ConnectionFailureTest {
 @Test fun requestsRepairForOldPairingKey() {
  val message = connectionFailure(PairingKeyUpgradeRequired())
  assertTrue(message.contains("Kopplung löschen"))
  assertTrue(message.contains("erneut koppeln"))
 }
 @Test fun identifiesHttpRejectionBeforeTransportFailure() {
  assertTrue(connectionFailure(IOException(), 403).contains("HTTP 403"))
  assertTrue(connectionFailure(IOException(), 429).contains("Verbindungslimit"))
 }
 @Test fun identifiesNestedTlsFailureWithoutExposingExceptionMessages() {
  val message = connectionFailure(IOException("private request", SSLHandshakeException("private certificate data")))
  assertTrue(message.contains("TLS-Verbindungsaufbau"))
  assertTrue(message.contains("SSLHandshakeException"))
  assertFalse(message.contains("private"))
 }
 @Test fun distinguishesUnreachableBroker() {
  assertTrue(connectionFailure(ConnectException()).contains("Broker nicht erreichbar"))
 }
}
