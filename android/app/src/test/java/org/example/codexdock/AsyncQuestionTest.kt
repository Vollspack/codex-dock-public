package org.example.codexdock
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class AsyncQuestionTest {
 private fun fixture()=JSONObject("""{"type":"agentMessage","id":"call-q","delivery":"async","questions":[{"title":"Style?","options":["Short","Long"]}]}""")
 @Test fun parsesStructuredAsyncWithoutGuessingText(){
  val q=QuestionRequest.fromAsync(fixture(),"turn-q")!!
  assertEquals("turn-q",q.asyncTurn);assertFalse(q.blocking);assertEquals("Short",q.fields[0].options[0].label)
  assertTrue(q.validAnswers(mapOf("0" to "My answer")));assertFalse(q.validAnswers(mapOf("0" to " ")))
  assertNull(QuestionRequest.fromAsync(JSONObject("""{"type":"agentMessage","id":"x","text":"Question? - yes - no"}"""),"turn-q"))
 }
 @Test fun restoresQuestionButDoesNotResurrectAnswered(){
  val state=AutoState();state.select("thread");state.add(fixture(),"turn-q")
  assertEquals(1,state.questions.size)
  state.updateAsyncStates(JSONObject("""{"asyncStates":{"turn-q\ncall-q":"answered"}}"""));assertTrue(state.questions.isEmpty())
  state.add(fixture(),"turn-q");assertTrue(state.questions.isEmpty())
 }
 @Test fun keepsUncertainDisabledAndSeparatesSessions(){
  val state=AutoState();state.select("a");state.add(fixture(),"turn-q")
  state.updateAsyncStates(JSONObject("""{"asyncStates":{"turn-q\ncall-q":"uncertain"}}"""));assertEquals("uncertain",state.questions["turn-q\ncall-q"]!!.answerState)
  state.select("b");assertTrue(state.questions.isEmpty());assertTrue(state.asyncStates.isEmpty())
 }
 @Test fun distinguishesReusedLegacyItemIdsAcrossTurns(){
  val state=AutoState();state.select("a");state.add(fixture(),"one");state.add(fixture(),"two")
  assertEquals(2,state.questions.size)
  state.updateAsyncStates(JSONObject().put("asyncStates",JSONObject().put("one\ncall-q","answered")))
  assertEquals(1,state.questions.size);assertTrue(state.questions.containsKey("two\ncall-q"))
 }
 @Test fun acceptsFreeTextAndRejectsMalformed(){
  val item=fixture();item.getJSONArray("questions").getJSONObject(0).remove("options")
  assertTrue(QuestionRequest.fromAsync(item,"turn-q")!!.fields[0].options.isEmpty())
  assertNull(QuestionRequest.fromAsync(item,""));item.getJSONArray("questions").getJSONObject(0).put("title","")
  assertNull(QuestionRequest.fromAsync(item,"turn-q"))
 }
}
