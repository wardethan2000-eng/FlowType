package com.ethanward.flowtype.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyProblemAlertTest {
    private val dayMs = KeyProblemAlert.COOLDOWN_MS

    @Test
    fun shouldNotifyRules() {
        val t0 = 1_700_000_000_000L
        // First occurrence
        assertTrue(KeyProblemAlert.shouldNotify(null, "KEY_REJECTED", 0L, t0))
        // Same problem within 24 hours
        assertFalse(KeyProblemAlert.shouldNotify("KEY_REJECTED", "KEY_REJECTED", t0, t0 + dayMs - 1))
        // Same problem at or after 24 hours
        assertTrue(KeyProblemAlert.shouldNotify("KEY_REJECTED", "KEY_REJECTED", t0, t0 + dayMs))
        assertTrue(KeyProblemAlert.shouldNotify("KEY_REJECTED", "KEY_REJECTED", t0, t0 + dayMs + 60_000L))
        // Different problem notifies right away even within 24 hours
        assertTrue(KeyProblemAlert.shouldNotify("KEY_REJECTED", "NO_CREDIT", t0, t0 + 1_000L))
        // Never notified before (lastNotifiedAtMs <= 0)
        assertTrue(KeyProblemAlert.shouldNotify("KEY_REJECTED", "KEY_REJECTED", 0L, t0))
    }

    @Test
    fun messagesExplainProblemPlainly() {
        assertEquals(
            "Anthropic (Claude) didn't accept your key, so this was typed without AI cleanup",
            KeyProblemAlert.message(Cleaner.Reason.KEY_REJECTED, "Anthropic (Claude)"),
        )
        assertEquals(
            "Your OpenAI account is out of credit, so this was typed without AI cleanup",
            KeyProblemAlert.message(Cleaner.Reason.NO_CREDIT, "OpenAI"),
        )
        assertEquals(
            "Your key can't use the cleanup model, so this was typed without AI cleanup",
            KeyProblemAlert.message(Cleaner.Reason.MODEL_UNAVAILABLE, "Anthropic (Claude)"),
        )
    }
}
