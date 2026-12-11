package com.agentos.app.ai

import android.content.Context
import android.util.Log
import com.agentos.core.assistant.OpenAnswers

private const val TAG = "OpenAnswerer"

// Fixed instructions, cached on the ANSWER sequence (only the question is decoded each time).
// Kept short: every token here is decoded once per model load.
private const val ANSWER_SYSTEM = """You are AgentOS, a helpful assistant running entirely on the user's phone, with no internet access.
Answer the user's question or give the advice they ask for in plain, friendly English.
Rules:
- At most 3 short sentences, about 60 words. No lists, no headings, no markdown.
- If you are not sure, say so briefly instead of guessing.
- You cannot look anything up: never state news, prices, scores, weather or anything recent as fact.
- For health questions give general information only and never give a medicine dose or amount.
- Do not claim to have done anything on the phone."""

// Phase A3: summarizing the open web page. Same ANSWER sequence (only one of the two runs at a
// time, and the page text is never cached for long anyway).
private const val SUMMARY_SYSTEM = """You are AgentOS, summarizing a web page for the user on their phone.
Summarize the page below in at most 3 short sentences, about 60 words, in plain English.
Rules:
- State the page's main points directly, as facts from the page. Never start with "This page" or "The article".
- Use only what the page says; do not add facts of your own.
- No lists, no headings, no markdown.
- If the text is not an article (a menu, a login page, a list of links), say briefly what the page is instead."""

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — answers a question with Qwen2-VL-2B on the phone.
 * Live-information questions never reach the model ([OpenAnswers.liveTopic]); the model's text
 * always passes [OpenAnswers.guard]. Fails closed to an honest "I couldn't answer that".
 */
class OpenAnswerer(private val appContext: Context) {
    data class Answer(val text: String, val fromModel: Boolean)

    /** [onPreview] gets the finished, guarded sentences so far while the model writes (Part B2). */
    suspend fun answer(question: String, onPreview: (String) -> Unit = {}): Answer {
        OpenAnswers.liveTopic(question)?.let { return Answer(OpenAnswers.liveReply(it), fromModel = false) }
        val raw = try {
            Qwen2VlEngine.generate(
                appContext, Qwen2VlEngine.Task.ANSWER, Qwen2VlEngine.chatPrompt(ANSWER_SYSTEM, question.trim()),
                grammar = "", maxTokens = MAX_TOKENS, repeatPenaltyLastN = 64, repeatPenalty = 1.1f,
                onText = { partial -> onPreview(OpenAnswers.preview(partial, question)) },
            )
        } catch (e: Exception) {
            Log.w(TAG, "answer failed", e)
            null
        }
        Log.i(TAG, "raw answer: $raw")
        val text = raw?.let { OpenAnswers.guard(it, question) }
            ?: return Answer("I couldn't come up with an answer to that. Tap “Search the web” to look it up.", fromModel = false)
        return Answer(text, fromModel = true)
    }

    data class Summary(val text: String, val raw: String, val partOfPage: Boolean)

    /**
     * Phase A3: the page's main text (its first [PAGE_CHARS], cut at a sentence) summarized; null
     * when the model gave nothing usable. [onPreview] streams like [answer].
     */
    suspend fun summarize(title: String, pageText: String, onPreview: (String) -> Unit = {}): Summary? {
        val clean = pageText.replace(Regex("""\s+"""), " ").trim()
        val cut = if (clean.length <= PAGE_CHARS) clean else clean.take(PAGE_CHARS).let { head ->
            val end = head.lastIndexOf(". ")
            if (end > PAGE_CHARS / 2) head.take(end + 1) else head
        }
        val user = "Title: ${title.ifBlank { "(none)" }}\n\nPage text:\n$cut"
        val raw = try {
            Qwen2VlEngine.generate(
                appContext, Qwen2VlEngine.Task.ANSWER, Qwen2VlEngine.chatPrompt(SUMMARY_SYSTEM, user),
                grammar = "", maxTokens = MAX_TOKENS, repeatPenaltyLastN = 64, repeatPenalty = 1.1f,
                onText = { partial -> onPreview(OpenAnswers.preview(OpenAnswers.tidySummary(partial), title)) },
            )
        } catch (e: Exception) {
            Log.w(TAG, "summarize failed", e)
            null
        }
        Log.i(TAG, "raw summary (${cut.length} of ${clean.length} chars): $raw")
        val tidy = raw?.let { OpenAnswers.tidySummary(it).ifBlank { it } }
        val text = tidy?.let { OpenAnswers.guard(it, title) } ?: return null
        return Summary(text, tidy, partOfPage = cut.length < clean.length)
    }

    companion object {
        /** About 750 tokens of page: with the other tasks' cached prompts it fits the 6144 context. */
        const val PAGE_CHARS = 3000
        // ~60 words plus slack; generation runs at roughly 4 tokens/s on the F34 (measured per call).
        const val MAX_TOKENS = 110
    }
}
