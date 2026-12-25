package com.ethanward.flowtype.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class JoinPiecesTest {
    private val sec = 16_000

    /** Pieces [gapsMs] apart, each 2 s long. */
    private fun pieces(vararg texts: String, gapMs: Int = 550): List<Piece> {
        var at = 0
        return texts.map { t ->
            val p = Piece(Span(at, at + 2 * sec), t)
            at += 2 * sec + gapMs * 16
            p
        }
    }

    @Test
    fun shortPauseMidSentenceLosesTheFullStop() {
        assertEquals(
            "So I was thinking we could meet on Tuesday at noon.",
            joinPieces(pieces("So I was thinking.", "We could meet on Tuesday at noon.")),
        )
    }

    @Test
    fun thinkingPauseMidSentenceLosesTheFullStop() {
        assertEquals(
            "So I was thinking we could meet on Tuesday at noon.",
            joinPieces(pieces("So I was thinking.", "We could meet on Tuesday at noon.", gapMs = 1200)),
        )
    }

    @Test
    fun longPauseKeepsTheSentences() {
        assertEquals(
            "That's done. Next, the invoice.",
            joinPieces(pieces("That's done.", "Next, the invoice.", gapMs = 2000)),
        )
    }

    @Test
    fun keepsTheCapitalOfIAcronymsAndDictionaryWords() {
        assertEquals("Then I left", joinPieces(pieces("Then.", "I left")))
        assertEquals("Print it in PETG", joinPieces(pieces("Print it in.", "PETG")))
        assertEquals("Open DecalForge now", joinPieces(pieces("Open.", "DecalForge now")))
        assertEquals("Ask Bambu support", joinPieces(pieces("Ask.", "Bambu support"), keepCase = setOf("Bambu")))
    }

    @Test
    fun questionsAndExclamationsStay() {
        assertEquals("Are you coming? We leave at six.", joinPieces(pieces("Are you coming?", "We leave at six.")))
    }

    @Test
    fun wordsHeardTwiceAtTheSeamAreDropped() {
        assertEquals("send it to the office today", joinPieces(pieces("send it to the", "the office today")))
        assertEquals("meet at the cafe", joinPieces(pieces("meet at the cafe", "the cafe")))
    }

    @Test
    fun emptyPiecesAreSkipped() {
        assertEquals("Hello there", joinPieces(pieces("Hello.", "there", "")))
        assertEquals("", joinPieces(emptyList()))
    }

    @Test
    fun shortPauseWithoutPeriodLowercasesNextPiece() {
        assertEquals(
            "We could use to brace the couch where it snapped",
            joinPieces(pieces("We could use to brace", "The couch where it snapped", gapMs = 550)),
        )
        assertEquals("We could use to brace I think", joinPieces(pieces("We could use to brace", "I think", gapMs = 550)))
        assertEquals("Print it in PETG", joinPieces(pieces("Print it in", "PETG", gapMs = 550)))
        assertEquals(
            "Ask Bambu support",
            joinPieces(pieces("Ask", "Bambu support", gapMs = 550), keepCase = setOf("Bambu")),
        )
    }

    @Test
    fun longPauseWithoutPeriodAddsFullStop() {
        assertEquals(
            "Where it snapped. Something snapped when I sat down.",
            joinPieces(pieces("Where it snapped", "Something snapped when I sat down.", gapMs = 2000)),
        )
        assertEquals(
            "Where it snapped and fell",
            joinPieces(pieces("Where it snapped", "and fell", gapMs = 2000)),
        )
    }

    @Test
    fun danglingEndAndContinuationStartMergeEvenAfterLongPause() {
        assertEquals(
            "I bought some of that paint for the porch.",
            joinPieces(pieces("I bought some of that.", "Paint for the porch.", gapMs = 2500)),
        )
        assertEquals(
            "Trying a new way of packing it.",
            joinPieces(pieces("Trying a new way.", "Of packing it.", gapMs = 2500)),
        )
        assertEquals(
            "Pull up to the side of the shop by the entrance.",
            joinPieces(pieces("Pull up to the side of the shop.", "By the entrance.", gapMs = 2500)),
        )
        assertEquals(
            "We are skipping dinner because everyone is sick.",
            joinPieces(pieces("We are skipping dinner.", "Because everyone is sick.", gapMs = 2500)),
        )
        assertEquals(
            "Check the puzzle a box",
            joinPieces(pieces("Check the puzzle.", "A box", gapMs = 2500)),
        )
    }

    @Test
    fun commaBeforePauseLowercasesNextPiece() {
        assertEquals(
            "Well, the couch broke.",
            joinPieces(pieces("Well,", "The couch broke.", gapMs = 550)),
        )
        assertEquals(
            "Well, the couch broke.",
            joinPieces(pieces("Well,", "The couch broke.", gapMs = 2000)),
        )
    }

    @Test
    fun cleanupJoinDropsPeriodsAcrossLongThinkingPauses() {
        assertEquals(
            "I was going to tell Sarah tomorrow morning about the paint.",
            joinPiecesForCleanup(pieces("I was going to tell Sarah.", "Tomorrow morning about the paint.", gapMs = 8000)),
        )
        assertEquals(
            "I want to make sure everything fits cleanly.",
            joinPiecesForCleanup(pieces("I want to make sure.", "Everything fits cleanly.", gapMs = 10_000)),
        )
        // Questions and exclamations still stay intact.
        assertEquals(
            "Are you coming? We leave at six.",
            joinPiecesForCleanup(pieces("Are you coming?", "We leave at six.", gapMs = 8000)),
        )
        // Dictionary words, "I", and acronyms keep their capitals.
        assertEquals(
            "Ask Bambu support about PETG when I call.",
            joinPiecesForCleanup(
                pieces("Ask.", "Bambu support about.", "PETG when.", "I call.", gapMs = 7000),
                keepCase = setOf("Bambu"),
            ),
        )
    }
}
