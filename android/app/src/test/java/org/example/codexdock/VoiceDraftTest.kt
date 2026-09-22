package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test

class VoiceDraftTest {
 @Test fun dictationAppendsWithoutOverwritingEdits() { assertEquals("Vorhandener Text gesprochen", appendDictation("Vorhandener Text", " gesprochen ")) }
 @Test fun cancellationAndEmptyResultKeepDraft() { assertEquals("Entwurf", appendDictation("Entwurf", "  ")) }
 @Test fun tooLongResultDoesNotTruncateOrReplaceDraft() { assertNull(appendDictation("1234", "5678", 8)) }
 @Test fun existingWhitespaceIsPreserved() { assertEquals("Absatz\nneuer Text", appendDictation("Absatz\n", "neuer Text")) }
 @Test fun slashDetectionDoesNotDependOnCaseOrLeadingSpace() { assertTrue(isSlashCommand(" /Status"));assertTrue(isSlashCommand("/unknown"));assertFalse(isSlashCommand("Frage zu /status")) }
}
