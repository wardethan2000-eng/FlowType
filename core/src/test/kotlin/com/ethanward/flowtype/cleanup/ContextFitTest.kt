package com.ethanward.flowtype.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextFitTest {
    @Test
    fun detectsMidSentenceBeforeCursor() {
        assertTrue(ContextFit.endsMidSentence("We ate dinner"))
        assertTrue(ContextFit.endsMidSentence("We ate dinner "))
        assertTrue(ContextFit.endsMidSentence("We ate dinner, "))
        assertFalse(ContextFit.endsMidSentence(""))
        assertFalse(ContextFit.endsMidSentence(null))
        assertFalse(ContextFit.endsMidSentence("We ate dinner."))
        assertFalse(ContextFit.endsMidSentence("We ate dinner! "))
        assertFalse(ContextFit.endsMidSentence("First line\n"))
        assertFalse(ContextFit.endsMidSentence("First line\n  "))
    }

    @Test
    fun detectsSentenceContinuationAfterCursor() {
        assertTrue(ContextFit.continuesSentence("store yesterday."))
        assertTrue(ContextFit.continuesSentence(" store yesterday."))
        assertTrue(ContextFit.continuesSentence(", and then we left."))
        assertTrue(ContextFit.continuesSentence("."))
        assertTrue(ContextFit.continuesSentence("30 minutes later"))
        assertFalse(ContextFit.continuesSentence(""))
        assertFalse(ContextFit.continuesSentence(null))
        assertFalse(ContextFit.continuesSentence("Next sentence."))
        assertFalse(ContextFit.continuesSentence(" Next sentence."))
        // Text on the following line starts something new, even if lowercase.
        assertFalse(ContextFit.continuesSentence("\nnext steps:"))
        assertFalse(ContextFit.continuesSentence("   \nnext steps:"))
    }

    @Test
    fun continuesSentenceWithSmartCaseAndSpacing() {
        assertEquals(" and then we left.", ContextFit.fit("And then we left.", "We ate dinner"))
        assertEquals("and then we left.", ContextFit.fit("And then we left.", "We ate dinner "))
        assertEquals(" and then", ContextFit.fit("And then", "We ate dinner,"))
        assertEquals(" I think so", ContextFit.fit("I think so", "Well"))
        assertEquals(" PETG works", ContextFit.fit("PETG works", "Maybe"))
        assertEquals(" Bambu is fine", ContextFit.fit("Bambu is fine", "Maybe", keepCase = setOf("Bambu")))
    }

    @Test
    fun preservesProperNounsWhenAiSawContext() {
        // AI kept "John" and "Clio" capitalized mid-sentence; don't clobber them.
        assertEquals(" John about Clio.", ContextFit.fit("John about Clio.", "I spoke with", preserveProperCase = true))
        // Everyday word still gets lowercased if AI forgot.
        assertEquals(" and then left.", ContextFit.fit("And then left.", "We ate dinner", preserveProperCase = true))
    }

    @Test
    fun insertsCleanlyIntoMiddleOfExistingSentence() {
        // Cursor right before next word, space already before cursor.
        assertEquals("grocery ", ContextFit.fit("Grocery.", "I went to the ", "store yesterday."))
        // Cursor glued to previous word, space already after cursor.
        assertEquals(" grocery", ContextFit.fit("Grocery.", "I went to the", " store yesterday."))
        // Cursor right before a comma: no trailing space, no stray period.
        assertEquals(" early", ContextFit.fit("Early.", "I went to the store", ", and then home."))
        // Cursor right before an existing period: avoid double period.
        assertEquals(" at noon", ContextFit.fit("At noon.", "See you tomorrow", "."))
        // Cursor before a brand-new capitalized sentence: keep our period and add trailing space.
        assertEquals("Middle sentence. ", ContextFit.fit("Middle sentence.", "First sentence. ", "Second sentence."))
        // Cursor before a newline: keep period, no trailing space.
        assertEquals(" today.", ContextFit.fit("Today.", "I met with the client", "\nnext steps:"))
    }

    @Test
    fun startsNewSentenceWithCapitalAndLeavesEmptyOrUnknownAlone() {
        assertEquals(" See you then.", ContextFit.fit("see you then.", "Sounds good."))
        assertEquals("Next line", ContextFit.fit("next line", "First line\n"))
        assertEquals("lol yeah", ContextFit.fit("lol yeah", ""))
        assertEquals("Hello", ContextFit.fit("Hello", null))
        assertEquals(", however", ContextFit.fit(", however", "I tried"))
    }

    @Test
    fun dropsAccidentalDoubledWordsAtTheSeam() {
        // Single-word and multi-word overlap with text before the cursor.
        assertEquals("send the letter.", ContextFit.fit("To send the letter.", "I need to "))
        assertEquals("office.", ContextFit.fit("Going to the office.", "We are going to the "))
        assertEquals(" send the letter.", ContextFit.fit("To send the letter.", "I need to"))
        // Dropping the repeated preposition still preserves a proper noun after it.
        assertEquals("John about Clio.", ContextFit.fit("With John about Clio.", "I spoke with ", preserveProperCase = true))
        // Non-overlapping proper noun is never dropped.
        assertEquals("John about Clio.", ContextFit.fit("John about Clio.", "I spoke with ", preserveProperCase = true))
        // Trailing word overlap with text after the cursor.
        assertEquals("Sarah on Tuesday ", ContextFit.fit("Sarah on Tuesday about.", "I called ", "about the hearing.", preserveProperCase = true))
        // Legitimate English double words and single-word dictations are kept.
        assertEquals("had enough.", ContextFit.fit("Had enough.", "She had "))
        assertEquals("to.", ContextFit.fit("To.", "I need to "))
    }
}
