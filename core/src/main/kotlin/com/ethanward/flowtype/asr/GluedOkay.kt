package com.ethanward.flowtype.asr

/**
 * Drops a stray "okay" or "yeah" run onto the end of the last sentence with no
 * comma: "On my way okay.", "Here okay.", "Text me when you leave yeah."
 * Parakeet hears handling noise as "okay" or "yeah" too, and when it is close
 * enough to the last word it lands in the same piece, where [dropTrailingFiller]
 * can't see it.
 *
 * Kept when the sentence needs it: after a word it naturally follows ("That's
 * okay.", "Everything okay.", "Oh yeah.", "Hell yeah!"), after a comma, as a
 * question ("Is the dog okay?"), or when it is the whole message.
 */
fun dropGluedOkay(text: String): String {
    val m = GLUED_FILLER.find(text) ?: return text
    val before = m.groupValues[1]
    val filler = m.groupValues[2].lowercase()
    val prev = before.lowercase().replace('’', '\'')
    val follows = if (filler == "yeah") YEAH_FOLLOWS else OKAY_FOLLOWS
    if (prev in follows) return text
    if (filler != "yeah" && (prev.endsWith("'s") || prev.endsWith("'re") || prev.endsWith("'m"))) return text
    val head = text.substring(0, m.range.first + before.length)
    return head + m.groupValues[3]
}

/** "<word> okay." or "<word> yeah." at the very end, separated by spaces only. */
private val GLUED_FILLER = Regex("""([\p{L}'’]+)\s+(?i:(okay|ok|yeah))([.!]?)\s*$""")

/** Words "okay" follows in a real sentence. */
private val OKAY_FOLLOWS = setOf(
    "is", "isn't", "are", "aren't", "am", "was", "wasn't", "were", "weren't", "be", "been", "being",
    "seem", "seems", "seemed", "seeming", "look", "looks", "looked", "looking",
    "feel", "feels", "felt", "feeling", "sound", "sounds", "sounded", "sounding",
    "do", "does", "did", "doing", "stay", "stays", "stayed", "staying", "get", "gets", "got", "getting",
    "go", "goes", "went", "going", "turn", "turns", "turned", "came", "arrived", "landed", "slept",
    "all", "not", "totally", "perfectly", "pretty", "really", "so", "very", "just", "quite", "mostly",
    "kinda", "still", "barely", "already", "almost", "always", "never", "actually", "basically",
    "you", "u", "we", "they", "he", "she", "it", "that", "this", "everyone", "everybody", "everything",
    "say", "said", "says", "saying", "an", "the", "okay", "ok", "it's", "that's", "fine",
)

/** Words "yeah" naturally follows with no comma. */
private val YEAH_FOLLOWS = setOf(
    "oh", "hell", "heck", "fuck", "aw", "aww", "um", "uh", "so", "like", "well", "but", "and", "or",
    "say", "said", "says", "saying", "mean", "means", "wait", "no", "yes", "yeah", "actually",
    "basically", "literally", "totally",
)
