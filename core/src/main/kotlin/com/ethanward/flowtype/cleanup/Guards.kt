package com.ethanward.flowtype.cleanup

import com.ethanward.flowtype.dictionary.SnippetTokens

/**
 * Checks on the cleanup model's answer (PLAN §4.5): the fix for "it answered
 * my question instead of typing it". Any failure means the local text is typed
 * instead. Nothing is inserted until the whole answer has passed.
 */
object Guards {
    enum class Verdict { OK, TOO_LONG, TOO_SHORT, REORDERED, ASSISTANT, EMPTY, SNIPPETS }

    private val FILLERS = setOf("um", "umm", "uh", "uhh", "uhm", "er", "erm", "ah", "hmm", "mm", "mhm")

    /** Cues that the speaker restarted or self-corrected, so the cleaned output may legitimately shrink further. */
    private val RESTART_CUES = setOf("actually", "sorry", "wait", "scratch", "nevermind", "no")

    /** Openings of a reply rather than a cleaned-up dictation. */
    private val ASSISTANT_OPENINGS = listOf(
        "sure", "certainly", "of course", "absolutely", "here's", "here is", "here are",
        "i can't", "i cannot", "i can not", "i'm sorry", "i am sorry", "sorry, i", "as an ai",
        "i'd be happy", "i would be happy", "happy to help", "great question", "i'm unable", "i am unable",
    )

    fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}'$%@.:-]+"))
            .map { it.trim('.', '-', '\'', ':') }
            .filter { it.isNotEmpty() }

    /** Words that carry meaning: fillers ("um", "uh") and "you know" dropped. */
    fun contentWords(text: String): List<String> {
        val w = words(text).filterNot { it in FILLERS }
        val out = ArrayList<String>(w.size)
        var i = 0
        while (i < w.size) {
            if (w[i] == "you" && w.getOrNull(i + 1) == "know") {
                i += 2
                continue
            }
            out += w[i]
            i++
        }
        return out
    }

    /**
     * Length: over 1.6× the input's content words (with 3 words of slack for
     * short inputs) is too long; under 0.5× is too short (0.3× when the speaker
     * used a restart/self-correction cue), only for inputs of 8+ words, since
     * short ones, self-corrections and numbers shrink a lot legitimately.
     */
    fun length(input: String, output: String): Verdict {
        val inWords = contentWords(input)
        val inW = inWords.size
        val outW = words(output).size
        if (outW == 0) return if (inW == 0) Verdict.OK else Verdict.EMPTY
        if (outW > maxOf(inW * 1.6, inW + 3.0)) return Verdict.TOO_LONG
        val hasRestart = inWords.any { it in RESTART_CUES } || input.contains("never mind", ignoreCase = true)
        val minRatio = if (hasRestart) 0.20 else 0.50
        if (inW >= 8 && outW < inW * minRatio) return Verdict.TOO_SHORT
        return Verdict.OK
    }

    /**
     * Catches answers that invert a sentence or reorder clauses while keeping
     * the same words ("There is no fee if you cancel" → "If you cancel, there
     * is no fee"). Legitimate cleanups — dropping fillers, resolving restarts,
     * fixing punctuation or formatting numbers — keep the surviving words in
     * their spoken order, so their longest common subsequence matches the
     * multiset overlap.
     */
    fun isReordered(input: String, output: String): Boolean {
        val a = words(input)
        val b = words(output)
        if (a.size < 6 || b.size < 6 || a.size > 400 || b.size > 400) return false
        val counts = HashMap<String, Int>(a.size * 2)
        for (w in a) counts[w] = (counts[w] ?: 0) + 1
        var shared = 0
        for (w in b) {
            val n = counts[w] ?: 0
            if (n > 0) {
                shared++
                counts[w] = n - 1
            }
        }
        if (shared < 6) return false
        val lcs = lcsLength(a, b)
        val moved = shared - lcs
        return moved >= 3 && lcs < shared * 0.78
    }

    private fun lcsLength(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1)
        var cur = IntArray(b.size + 1)
        for (x in a) {
            cur[0] = 0
            for (j in 1..b.size) {
                cur[j] = if (x == b[j - 1]) prev[j - 1] + 1 else maxOf(prev[j], cur[j - 1])
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.size]
    }

    /**
     * Whether [outputStart] opens like an assistant's reply when the input
     * didn't. Runs on the first streamed words, so the request can be
     * cancelled early.
     */
    fun soundsLikeAssistant(input: String, outputStart: String): Boolean {
        val out = normalizeStart(outputStart)
        val inp = normalizeStart(input)
        return ASSISTANT_OPENINGS.any { opening ->
            out.startsWith(opening) && isWordEnd(out, opening.length) && !inp.startsWith(opening)
        }
    }

    /** Enough of the answer to judge its opening: three words, or the whole answer. */
    fun canJudgeStart(outputStart: String, finished: Boolean): Boolean =
        finished || words(outputStart).size >= 3

    fun check(input: String, output: String): Verdict = when {
        soundsLikeAssistant(input, output) -> Verdict.ASSISTANT
        // A snippet token dropped or repeated would lose or double the snippet.
        !SnippetTokens.same(input, output) -> Verdict.SNIPPETS
        else -> {
            val len = length(input, output)
            if (len != Verdict.OK) len
            else if (isReordered(input, output)) Verdict.REORDERED
            else Verdict.OK
        }
    }

    private fun normalizeStart(s: String) =
        s.trimStart().trimStart('"', '“', '\'', '*').lowercase().replace('’', '\'')

    private fun isWordEnd(s: String, at: Int) = at >= s.length || !s[at].isLetterOrDigit()
}
