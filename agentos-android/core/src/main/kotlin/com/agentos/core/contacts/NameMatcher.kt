package com.agentos.core.contacts

/**
 * Sound-alike contact names for speech-recognition mistakes: Whisper heard "Ilan Jayaraman" as
 * "Ellen J Raman" and "Ilan" as "Ellen" (2026-11-06), and the exact LIKE lookup found nobody.
 * Compares a consonant skeleton (letters only, doubles collapsed, vowels and y/h/w dropped) of
 * the request against each contact's full name and each of its words. Used only to *offer*
 * "Did you mean …?" choices, never to call or text on its own.
 */
object NameMatcher {
    const val MIN_SCORE = 0.66

    internal fun skeleton(s: String): String {
        val letters = s.lowercase().filter { it in 'a'..'z' }
        val collapsed = letters.filterIndexed { i, c -> i == 0 || c != letters[i - 1] }
        val first = collapsed.take(1)
        val rest = collapsed.drop(1).filter { it !in "aeiouyhw" }
        // Keep a leading vowel's place without its identity ("Ilan" vs "Ellen" both start with one).
        val head = if (first.isNotEmpty() && first[0] in "aeiouyhw") "" else first
        return (head + rest).let { k -> k.filterIndexed { i, c -> i == 0 || c != k[i - 1] } }
    }

    private fun levenshtein(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length)
    }

    /** Best score of [query] against [name] as a whole and against each of its words. */
    fun score(query: String, name: String): Double {
        val q = skeleton(query)
        if (q.length < 2) return 0.0
        val candidates = listOf(name) + name.split(Regex("""\s+""")).filter { it.isNotBlank() }
        return candidates.maxOf { similarity(q, skeleton(it)) }
    }

    /** Names that sound like [query], best first, at most [limit]. */
    fun closest(query: String, names: Collection<String>, limit: Int = 3): List<String> =
        names.distinct().map { it to score(query, it) }.filter { it.second >= MIN_SCORE }
            .sortedByDescending { it.second }.take(limit).map { it.first }
}
