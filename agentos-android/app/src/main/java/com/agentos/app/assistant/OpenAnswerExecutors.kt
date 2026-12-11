package com.agentos.app.assistant

import android.content.Context
import com.agentos.app.ai.OpenAnswerer
import com.agentos.app.data.FeatureRequestLog
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.assistant.FollowUps
import com.agentos.core.assistant.OpenAnswers
import com.agentos.core.classify.IntentRecovery
import com.agentos.core.classify.IntentRecovery.toSuggestion
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/* AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — open answers. Replies go in "summary"; tappable
 * follow-ups in FollowUps.KEY. */

private fun Map<String, ParamValue>.text(key: String): String? =
    (this[key] as? ParamValue.StringValue)?.value?.trim()?.takeIf { it.isNotEmpty() }

/** A question or advice: answered by the on-device model, with a "Search the web" chip. */
class AnswerQuestionExecutor(private val appContext: Context) : ToolExecutor {
    private val answerer by lazy { OpenAnswerer(appContext) }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.ANSWER_QUESTION, appContext) {
            val question = parameters.text("question") ?: throw IllegalArgumentException("What would you like to know?")
            // Part B2: show each finished sentence as it is written, and speak it (unless the phone
            // is in a pocket, the same rule AgentOSScreen applies to replies).
            val answer = com.agentos.app.ai.LiveAnswer.stream(appContext, speak = !context.deviceInPocket, tag = "AnswerQuestion") { onPreview ->
                answerer.answer(question, onPreview)
            }
            mapOf(
                "summary" to answer.text.asParam(),
                "subtitle" to (if (answer.fromModel) "Answered on your phone by the AI model — it can be wrong" else "").asParam(),
                FollowUps.KEY to FollowUps.encode(listOf(OpenAnswers.searchFollowUp(question))).asParam(),
            )
        }
}

/** Something AgentOS can't do yet: says so, logs it, and offers the closest things it can do. */
class UnsupportedRequestExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.UNSUPPORTED_REQUEST, appContext) {
            val request = parameters.text("request") ?: ""
            val what = parameters.text("what")
            FeatureRequestLog.record(appContext, request, what)
            val nearby = IntentRecovery.closest(request, null, null, limit = 4)
                .filter { it.domain != Domain.ASSISTANT }
                .map { it.toSuggestion() }.filter { it.runnable }.take(2)
            val chips = nearby + OpenAnswers.searchFollowUp(request)
            mapOf(
                "summary" to OpenAnswers.unsupportedReply(what).asParam(),
                "subtitle" to "".asParam(),
                FollowUps.KEY to FollowUps.encode(chips).asParam(),
            )
        }
}

/** "what have I asked for that you can't do yet". */
class ListFeatureRequestsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LIST_FEATURE_REQUESTS, appContext) {
            val all = FeatureRequestLog.all(appContext)
            val summary = if (all.isEmpty()) {
                "You haven't asked for anything I can't do yet"
            } else {
                val top = all.take(5).joinToString("; ") { if (it.count > 1) "${it.what} (${it.count} times)" else it.what }
                val more = if (all.size > 5) " and ${all.size - 5} more" else ""
                "You've asked for ${all.size} thing${if (all.size == 1) "" else "s"} I can't do yet: $top$more"
            }
            mapOf("summary" to summary.asParam(), "subtitle" to "".asParam())
        }
}
