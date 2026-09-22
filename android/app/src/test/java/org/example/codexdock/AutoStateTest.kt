package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class AutoStateTest {
 @Test fun staleVoiceReplyCannotReachAnotherSession(){val s=AutoState();s.select("a");s.ready=true;val token=s.epoch;assertTrue(s.accepts("a",token));s.select("b");s.ready=true;assertFalse(s.accepts("a",token));assertFalse(s.accepts("b",token))}
 @Test fun disconnectInvalidatesEvenSameThread(){val s=AutoState();s.select("a");s.ready=true;val token=s.epoch;s.disconnected();s.ready=true;assertFalse(s.accepts("a",token))}
 @Test fun approvalIsOneShot(){val s=AutoState();s.select("a");s.ready=true;s.approvals["r"]=AutoApproval("r","command");assertNotNull(s.takeApproval("a",s.epoch,"r"));assertNull(s.takeApproval("a",s.epoch,"r"))}
 @Test fun foreignSessionCannotConsumeApproval(){val s=AutoState();s.select("a");s.ready=true;s.approvals["r"]=AutoApproval("r","command");assertNull(s.takeApproval("b",s.epoch,"r"));assertTrue(s.approvals.containsKey("r"))}
 @Test fun disconnectClearsOldApproval(){val s=AutoState();s.select("a");s.ready=true;s.approvals["r"]=AutoApproval("r","command");s.disconnected();assertTrue(s.approvals.isEmpty());assertFalse(s.ready)}
 @Test fun completedMessagesReplaceRatherThanDuplicate(){val s=AutoState();s.add(JSONObject("""{"id":"1","type":"agentMessage","text":"one"}"""));s.add(JSONObject("""{"id":"1","type":"agentMessage","text":"two"}"""));assertEquals(1,s.messages.size);assertEquals("two",s.messages.single().text)}
 @Test fun toolOutputIsNotSpokenAsAssistantReply(){val s=AutoState();assertNull(s.add(JSONObject("""{"id":"1","type":"commandExecution","text":"output"}""")));assertTrue(s.messages.isEmpty())}
 @Test fun historyIsBoundedAndSwitchClearsContent(){val s=AutoState();repeat(30){s.add(JSONObject().put("id","$it").put("type","agentMessage").put("text","message $it"))};assertEquals(20,s.messages.size);assertEquals("29",s.messages.last().id);s.select("b");assertTrue(s.messages.isEmpty())}
}
