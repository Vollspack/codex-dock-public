package org.example.codexdock
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class UsageWarningsTest {
 private fun sample(used:Double)=JSONObject("""{"limits":[{"name":"Codex","primary":{"usedPercent":$used,"windowDurationMins":300}}]}""")
 @Test fun thresholdsAndRecovery(){
  assertTrue(usageWarnings(sample(89.9)).isEmpty())
  assertTrue(usageWarnings(sample(90.0)).single().contains("≤ 10 %"))
  assertTrue(usageWarnings(sample(95.0)).single().contains("≤ 5 %"))
  assertTrue(usageWarnings(sample(100.0)).single().contains("ausgeschöpft"))
  assertTrue(usageWarnings(sample(0.0)).isEmpty())
 }
 @Test fun resetCountIsNotListLength(){
  assertTrue(usageWarnings(JSONObject("""{"availableResets":3}""")).single().startsWith("3 Limit-Resets"))
  assertTrue(usageWarnings(JSONObject("""{"availableResets":0}""")).isEmpty())
  assertTrue(usageWarnings(JSONObject()).isEmpty())
 }
 @Test fun unknownDataDoesNotInventWarning(){
  assertTrue(usageWarnings(sample(-1.0)).isEmpty());assertTrue(usageWarnings(sample(101.0)).isEmpty())
  assertTrue(usageWarnings(JSONObject("""{"limits":[{"primary":{"usedPercent":null}}]}""")).isEmpty())
 }
 @Test fun mostSevereFirstAndRepeatDoesNotAccumulate(){
  val data=JSONObject("""{"limits":[{"name":"Codex","primary":{"usedPercent":90,"windowDurationMins":300},"secondary":{"usedPercent":97,"windowDurationMins":10080}}]}""")
  val notes=usageWarnings(data);assertEquals(2,notes.size);assertTrue(notes.first().contains("Wochen"));assertEquals(notes,usageWarnings(data))
 }
}
