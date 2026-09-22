package org.example.codexdock
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.util.Locale
class UsageLabelsTest {
 @Test fun fontUsesWholeStepsIncludingEightAndTen(){
  assertEquals(8f,normalizeFontSize(8f));assertEquals(10f,normalizeFontSize(10f));assertEquals(10f,normalizeFontSize(9.7f));assertEquals(8f,normalizeFontSize(2f));assertEquals(22f,normalizeFontSize(25f))
 }
 @Test fun humanReadableWindowsWithoutRoundingAwayHalfHours(){
  assertEquals("5-Stunden-Limit",limitLabel(300));assertEquals("Wochenlimit",limitLabel(10080));assertEquals("5 Std. 30 Min. Limit",limitLabel(330));assertEquals("Zeitraum nicht verfügbar",limitLabel(null))
 }
 @Test fun remainingMatchesCli(){assertEquals(0,remainingPercent(100.0));assertEquals(30,remainingPercent(70.0));assertEquals(100,remainingPercent(0.0))}
 @Test fun creditBalancePreservesDecimalsAndDistinguishesUnavailable(){
  assertEquals("Credits: 1.626,5 verbleibend",creditsLabel(JSONObject("""{"hasCredits":true,"balance":"1626.5","unlimited":false}"""),Locale.GERMANY))
  assertEquals("Credits: unbegrenzt",creditsLabel(JSONObject("""{"unlimited":true}""")))
  assertEquals("Credits: nicht verfügbar",creditsLabel(null))
  assertEquals("Credits: Guthaben nicht verfügbar",creditsLabel(JSONObject("""{"hasCredits":true,"balance":null}""")))
 }
}
