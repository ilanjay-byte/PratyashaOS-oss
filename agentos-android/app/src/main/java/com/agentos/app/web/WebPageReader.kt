package com.agentos.app.web

import android.content.Context
import com.agentos.app.ai.SharedSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A2 — reads a page's text aloud, a few sentences at a time
 * through [SharedSpeech] (Piper synthesizes a whole utterance before playing, so short chunks
 * start sooner and stop promptly). Stops on "stop reading", a new page, a tab change or the
 * browser closing.
 */
object WebPageReader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    val isReading: Boolean get() = job?.isActive == true

    fun start(context: Context, text: String) {
        stop()
        val chunks = chunks(text)
        job = scope.launch {
            for (chunk in chunks) SharedSpeech.speak(context, chunk)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Drops what sounds wrong aloud: citation markers ("[12]", "[citation needed]") and
     *  pronunciation guides in slashes ("(/mɒnˈsuːn/)"), as seen on Wikipedia 2026-12-10. */
    internal fun speakable(text: String): String = text
        .replace(Regex("""\[(?:\d+|[a-z]|citation needed|note \d+|edit)\]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*\(\s*/[^/()]{1,60}/[^()]{0,80}\)"""), "")
        .replace(Regex("""[ \t]+([,.;:])"""), "$1")

    /** Sentences grouped up to ~220 characters; a sentence longer than that is its own chunk. */
    internal fun chunks(text: String, max: Int = 220): List<String> {
        val sentences = speakable(text).split(Regex("""(?<=[.!?])\s+|\n+""")).map { it.trim() }.filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (s in sentences) {
            if (current.isNotEmpty() && current.length + 1 + s.length > max) {
                out += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(s)
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
