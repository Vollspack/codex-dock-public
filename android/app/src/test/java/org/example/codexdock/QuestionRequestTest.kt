package org.example.codexdock
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class QuestionRequestTest {
 private fun question(blocking:Boolean=false)=QuestionRequest.parse("r",JSONObject("""{"isBlocking":$blocking,"questions":[{"id":"q","header":"Scope","question":"Which?","options":[{"label":"A","description":"first"},{"label":"B","description":"second"}]}]}"""))
 @Test fun parsesOptionsAndNonBlockingState(){val q=question();assertFalse(q.blocking);assertEquals("first",q.fields.single().options.first().description);assertFalse(q.validAnswers(emptyMap()));assertFalse(q.validAnswers(mapOf("q" to " ")));assertTrue(q.validAnswers(mapOf("q" to "B")));assertTrue(q.validAnswers(mapOf("q" to "My own answer")))}
 @Test fun requiresAllAnswersAndLimitsLength(){val q=question().copy(fields=question().fields+QuestionField("q2","","Second?",true,emptyList()));assertFalse(q.validAnswers(mapOf("q" to "A")));assertFalse(q.validAnswers(mapOf("q" to "A","q2" to "x".repeat(4001))));assertTrue(q.validAnswers(mapOf("q" to "A","q2" to "value")))}
 @Test fun questionIsBoundToThreadAndEpochAndConsumedOnce(){val s=AutoState();s.select("a");s.ready=true;s.questions["r"]=question();val epoch=s.epoch;assertNull(s.takeQuestion("b",epoch,"r",mapOf("q" to "A")));assertNull(s.takeQuestion("a",epoch+1,"r",mapOf("q" to "A")));assertNull(s.takeQuestion("a",epoch,"r",emptyMap()));assertNotNull(s.takeQuestion("a",epoch,"r",mapOf("q" to "A")));assertNull(s.takeQuestion("a",epoch,"r",mapOf("q" to "A")))}
 @Test fun disconnectAndSwitchInvalidateQuestions(){val s=AutoState();s.questions["r"]=question();s.disconnected();assertTrue(s.questions.isEmpty());s.questions["r"]=question();s.select("b");assertTrue(s.questions.isEmpty())}
 @Test fun secretAndFreeTextWithoutOptions(){val q=QuestionRequest.parse("r",JSONObject("""{"questions":[{"id":"q","question":"Value?","isSecret":true}]}"""));assertTrue(q.blocking);assertTrue(q.fields.single().secret);assertTrue(q.fields.single().options.isEmpty())}
 @Test fun duplicateFieldsRejected(){try{QuestionRequest.parse("r",JSONObject("""{"questions":[{"id":"q","question":"1"},{"id":"q","question":"2"}]}"""));fail()}catch(_:IllegalArgumentException){}}
}
