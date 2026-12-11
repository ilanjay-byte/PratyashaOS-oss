package com.agentos.app.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B2 — an answer while it is being written: the finished,
 * guarded sentences so far ([text], shown in the "Working on it" card) and what has already been
 * spoken ([spoken]), so the final result card only reads out the rest.
 */
object LiveAnswer {
    private val _text = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = _text

    @Volatile
    var spoken: String = ""
        private set

    fun show(preview: String) { if (preview.isNotBlank()) _text.value = preview }
    fun markSpoken(prefix: String) { spoken = prefix }
    fun end() { _text.value = null }

    /**
     * Runs [generate], showing each new finished sentence it previews and queuing it for speech
     * when [speak] (Part B2). Logs per-sentence timing under [tag]: tokens so far vs time.
     */
    suspend fun <T> stream(
        appContext: android.content.Context,
        speak: Boolean,
        tag: String,
        generate: suspend (onPreview: (String) -> Unit) -> T,
    ): T {
        var shown = ""
        var pieces = 0
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            return generate { preview ->
                pieces++
                if (preview.length > shown.length && preview.startsWith(shown)) {
                    val added = preview.removePrefix(shown).trim()
                    shown = preview
                    android.util.Log.i(tag, "sentence at ${android.os.SystemClock.elapsedRealtime() - started} ms after $pieces tokens, speak=$speak")
                    show(preview)
                    if (speak) {
                        SharedSpeech.enqueue(appContext, added)
                        markSpoken(preview)
                    }
                }
            }
        } finally {
            end()
        }
    }

    /** True when part of the last result was already spoken while it was written. */
    val streamedSpeech: Boolean get() = spoken.isNotEmpty()

    /** What is left to say of [answer] after the streamed part; resets [spoken]. */
    fun remainder(answer: String): String {
        val said = spoken
        spoken = ""
        return if (said.isNotEmpty() && answer.startsWith(said)) answer.removePrefix(said).trim() else answer
    }
}
