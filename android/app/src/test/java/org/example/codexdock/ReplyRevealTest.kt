package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test

class ReplyRevealTest {
    @Test fun burstFlowsInSmallStepsAndFinishesExactly() {
        val reply = ReplyReveal()
        val text = "Eine Antwort wächst flüssig, ohne ihren Platz zu wechseln."
        reply.append(text)
        val first = reply.advance()
        assertTrue(first.isNotEmpty() && first.length < text.length)
        repeat(100) { reply.advance() }
        assertEquals(text, reply.shown)
        assertFalse(reply.pending)
    }
    @Test fun completionKeepsTheRevealedPrefixAndIncludesMissingTail() {
        val reply = ReplyReveal()
        reply.append("Hallo ")
        reply.advance()
        val prefix = reply.shown
        reply.complete("Hallo Welt!")
        assertEquals(prefix, reply.shown)
        repeat(100) { reply.advance() }
        assertEquals("Hallo Welt!", reply.shown)
    }
    @Test fun authoritativeCorrectionReplacesRatherThanDuplicates() {
        val reply = ReplyReveal("alter Text")
        reply.complete("korrigierter Text")
        assertEquals("korrigierter Text", reply.advance())
    }
    @Test fun interleavedMessagesDoNotMix() {
        val a = ReplyReveal(); val b = ReplyReveal()
        a.append("A"); b.append("B"); a.append("1"); b.complete("B2")
        repeat(10) { a.advance(); b.advance() }
        assertEquals("A1", a.shown); assertEquals("B2", b.shown)
    }
    @Test fun neverCutsASurrogatePairWhileRevealing() {
        val reply = ReplyReveal()
        reply.append("a😀b😀c😀d")
        while (reply.pending) {
            val text = reply.advance()
            assertFalse(text.last().isHighSurrogate())
        }
        assertEquals("a😀b😀c😀d", reply.shown)
    }
    @Test fun largeBurstIsBoundedAndCatchesUpQuickly() {
        val reply = ReplyReveal()
        reply.append("x".repeat(100000))
        var frames = 0
        while (reply.pending && frames < 100) { reply.advance(); frames++ }
        assertFalse(reply.pending)
        assertTrue(frames < 60)
        assertTrue(reply.shown.startsWith("x".repeat(64000)))
        assertTrue(reply.shown.endsWith("[Anzeige gekürzt]"))
    }
}
