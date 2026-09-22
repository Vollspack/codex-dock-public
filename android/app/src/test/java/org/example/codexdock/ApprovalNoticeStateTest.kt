package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test

class ApprovalNoticeStateTest {
 @Test fun notifiesInBackgroundOnly(){val s=ApprovalNoticeState();assertTrue(s.update("a",setOf("r"),true).add.isEmpty());assertEquals(setOf("approval:a:r"),s.update("a",setOf("r"),false).add)}
 @Test fun refreshDoesNotRepeatAlert(){val s=ApprovalNoticeState();s.update("a",setOf("r"),false);assertTrue(s.update("a",setOf("r"),false).add.isEmpty())}
 @Test fun resolvedRequestWithdrawsNotice(){val s=ApprovalNoticeState();s.update("a",setOf("r"),false);assertEquals(setOf("approval:a:r"),s.update("a",emptySet(),false).remove)}
 @Test fun switchingSessionsRemovesOldNotice(){val s=ApprovalNoticeState();s.update("a",setOf("r"),false);val c=s.update("b",setOf("r"),false);assertEquals(setOf("approval:a:r"),c.remove);assertEquals(setOf("approval:b:r"),c.add)}
 @Test fun foregroundClearsAndBackgroundRemindsPending(){val s=ApprovalNoticeState();s.update("a",setOf("r"),false);assertEquals(setOf("approval:a:r"),s.update("a",setOf("r"),true).remove);assertEquals(setOf("approval:a:r"),s.update("a",setOf("r"),false).add)}
 @Test fun independentRequestsDoNotReplaceEachOther(){val s=ApprovalNoticeState();assertEquals(2,s.update("a",setOf("r","s"),false).add.size);assertEquals(setOf("approval:a:r"),s.update("a",setOf("s"),false).remove)}
 @Test fun shutdownWithdrawsAll(){val s=ApprovalNoticeState();s.update("a",setOf("r"),false);assertEquals(setOf("approval:a:r"),s.clear());assertTrue(s.clear().isEmpty())}
}
