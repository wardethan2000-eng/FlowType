package com.ethanward.flowtype.cleanup

/**
 * Fits dictated text to what is already around the cursor (PLAN §4.6 smart
 * spacing and case):
 * - drops accidental 1–3 word repeats at the seam with [before] or [after];
 * - leading space when it would glue onto a previous word;
 * - trailing space when inserting right before an existing word;
 * - capital after a sentence end or newline;
 * - lowercase when continuing a sentence, preserving "I", acronyms, CamelCase
 *   and dictionary words (and any proper noun the AI kept when it already saw
 *   the cursor context);
 * - no stray final period when the text after the cursor continues the same
 *   sentence on the same line.
 *
 * Pure Kotlin, shared by Android and desktop.
 */
object ContextFit {
    private val WORD_SPAN = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*")
    /** Words that legitimately double in English ("she had had enough", "I know that that works"). */
    private val LEGIT_DOUBLES = setOf("had", "that")

    /** True when [before] ends mid-sentence (a word or mid-sentence punctuation). */
    fun endsMidSentence(before: CharSequence?): Boolean {
        if (before.isNullOrEmpty()) return false
        if (before.trimEnd(' ', '\t').endsWith('\n')) return false
        val last = before.lastOrNull { !it.isWhitespace() } ?: return false
        return last.isLetterOrDigit() || last in ",;:-–—"
    }

    /**
     * True when [after] continues the same sentence on the same line: a
     * lowercase word, a digit, or punctuation that belongs to the current
     * sentence (comma, semicolon, period, closing bracket, etc.). Text on a
     * following line after a newline starts something new, so it returns false.
     */
    fun continuesSentence(after: CharSequence?): Boolean {
        if (after.isNullOrEmpty()) return false
        val sameLine = after.toString().substringBefore('\n')
        val first = sameLine.firstOrNull { !it.isWhitespace() } ?: return false
        return first.isLowerCase() || first.isDigit() || first in ",;:.!?)]}–—-"
    }

    /**
     * A leading space when we'd otherwise glue onto the previous word. Nothing
     * at the start of a field, after whitespace or an opening bracket/quote,
     * or when [text] starts with whitespace or closing punctuation.
     */
    fun withLeadingSpace(text: String, charBefore: Char?): String {
        if (text.isEmpty() || charBefore == null) return text
        if (charBefore.isWhitespace() || charBefore in "([{\"'“‘") return text
        if (text.first().isWhitespace() || text.first() in ".,!?;:)]}") return text
        return " $text"
    }

    /**
     * A trailing space when we'd otherwise glue onto the word right after the
     * cursor. Nothing at the end of a field, before whitespace or closing
     * punctuation, or when [text] ends with whitespace or an opening bracket.
     */
    fun withTrailingSpace(text: String, charAfter: Char?): String {
        if (text.isEmpty() || charAfter == null) return text
        if (charAfter.isWhitespace() || charAfter in ".,!?;:)]}\"'”’") return text
        if (text.last().isWhitespace() || text.last() in "([{\"'“‘") return text
        return "$text "
    }

    /**
     * Drops an accidental 1–3 word overlap where [text] repeats the very end
     * of [before] (e.g. `"I need to "` + `"To send the letter"` → `"send the letter"`).
     * Never removes the entire dictation and leaves legitimate double words alone.
     */
    fun dedupBeforeSeam(text: String, before: CharSequence?): String {
        if (text.isBlank() || before.isNullOrBlank()) return text
        val bTrim = before.toString().trimEnd()
        if (bTrim.isEmpty() || !bTrim.last().isLetterOrDigit()) return text
        // Only look within the current clause (after any punctuation or newline).
        val clause = bTrim.takeLastWhile { it.isLetterOrDigit() || it == '\'' || it == '’' || it == ' ' || it == '\t' }
        val beforeWords = WORD_SPAN.findAll(clause).map { normalizeWord(it.value) }.toList()
        if (beforeWords.isEmpty()) return text
        val textMatches = WORD_SPAN.findAll(text).toList()
        // Need at least one word remaining after dropping the overlap, and text must start with its first word.
        if (textMatches.size < 2 || textMatches[0].range.first > 0) return text

        val maxK = minOf(3, beforeWords.size, textMatches.size - 1)
        for (k in maxK downTo 1) {
            val bSlice = beforeWords.subList(beforeWords.size - k, beforeWords.size)
            val tSlice = (0 until k).map { normalizeWord(textMatches[it].value) }
            if (bSlice == tSlice) {
                if (k == 1 && bSlice[0] in LEGIT_DOUBLES) continue
                // Require only plain whitespace between the overlapping words (don't swallow punctuation).
                val between = text.substring(textMatches[0].range.first, textMatches[k].range.first)
                val endOfLastOverlap = textMatches[k - 1].range.last + 1
                val gapAfter = text.substring(endOfLastOverlap, textMatches[k].range.first)
                if (gapAfter.any { !it.isWhitespace() }) continue
                if (k > 1 && between.any { it in ".,!?;:\n" }) continue
                return text.substring(textMatches[k].range.first)
            }
        }
        return text
    }

    /**
     * Drops an accidental 1-word overlap where the end of [text] repeats the
     * first word right after the cursor (e.g. `"Sarah on Tuesday about"` before
     * `"about the hearing."` → `"Sarah on Tuesday"`).
     */
    fun dedupAfterSeam(text: String, after: CharSequence?): String {
        if (text.isBlank() || after.isNullOrBlank()) return text
        val sameLine = after.toString().substringBefore('\n').trimStart()
        val firstAfter = WORD_SPAN.find(sameLine) ?: return text
        if (firstAfter.range.first != 0) return text
        val afterWord = normalizeWord(firstAfter.value)
        if (afterWord in LEGIT_DOUBLES) return text

        val textMatches = WORD_SPAN.findAll(text).toList()
        if (textMatches.size < 2) return text
        val lastMatch = textMatches.last()
        // Must actually be at the end of text (only optional whitespace after it).
        if (text.substring(lastMatch.range.last + 1).isNotBlank()) return text
        if (normalizeWord(lastMatch.value) != afterWord) return text
        return text.substring(0, lastMatch.range.first).trimEnd()
    }

    private fun normalizeWord(w: String): String = w.lowercase().replace('’', '\'')

    /**
     * Fits [text] between [before] and [after]. When [preserveProperCase] is
     * true (AI cleanup already saw the cursor context), only everyday sentence
     * openers are lowercased mid-sentence so proper nouns the AI kept stay
     * capitalized. With both null, [text] is returned unchanged.
     */
    fun fit(
        text: String,
        before: CharSequence?,
        after: CharSequence? = null,
        keepCase: Set<String> = emptySet(),
        preserveProperCase: Boolean = false,
    ): String {
        if (text.isEmpty() || (before == null && after == null)) return text
        var fitted = text
        if (before != null) {
            if (endsMidSentence(before)) {
                fitted = dedupBeforeSeam(fitted, before)
            }
            val last = before.lastOrNull { !it.isWhitespace() }
            val newLine = before.trimEnd(' ', '\t').endsWith('\n')
            fitted = when {
                last == null -> fitted
                newLine || last in ".!?" -> fitted.replaceFirstChar { it.uppercaseChar() }
                last.isLetterOrDigit() || last in ",;:-–—" ->
                    if (preserveProperCase) TextingStyle.lowerStart(fitted) else lowercaseFirstWord(fitted, keepCase)
                else -> fitted
            }
        }
        if (continuesSentence(after)) {
            fitted = TextingStyle.dropPeriod(fitted)
            fitted = dedupAfterSeam(fitted, after)
        }
        fitted = withLeadingSpace(fitted, before?.lastOrNull())
        return withTrailingSpace(fitted, after?.firstOrNull())
    }

    /** Lowercases the first word unless it must keep its capital. */
    fun lowercaseFirstWord(text: String, keepCase: Set<String>): String {
        val word = text.substringBefore(' ').trimEnd { !it.isLetterOrDigit() }
        val keep = word.isEmpty() || word == "I" || word.startsWith("I'") || word.startsWith("I’") ||
            (word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() }) ||
            word.drop(1).any { it.isUpperCase() } || word in keepCase
        return if (keep) text else text.replaceFirstChar { it.lowercaseChar() }
    }
}
