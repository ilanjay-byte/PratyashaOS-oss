package com.agentos.app.proactive

import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.google.gson.Gson

/**
 * (De)serialization for [com.agentos.app.data.ScheduledIntentEntity.taskGraphJson]/[domain] —
 * kept out of the `core` module deliberately, not an oversight: `core` has zero Android/third-
 * party dependencies today (see agentos-android/core/build.gradle.kts). Gson is already a real
 * app dependency (declared for the Spotify SDK's own internal `GsonMapper` — see
 * app/build.gradle.kts's own comment on that), and a natural fit here too: [TaskGraph]/
 * [com.agentos.core.model.ToolCall] are both plain data classes over String/Map<String,String>/
 * List<String>/Boolean, nothing Gson's reflection needs help with.
 */
object ScheduledIntentJson {
    private val gson = Gson()

    fun encodeGraph(graph: TaskGraph): String = gson.toJson(graph)
    fun decodeGraph(json: String): TaskGraph = gson.fromJson(json, TaskGraph::class.java)

    fun encodeDomain(domain: Domain): String = domain.name
    fun decodeDomain(name: String): Domain = Domain.valueOf(name)
}
