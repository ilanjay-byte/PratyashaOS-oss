package com.agentos.core.classify

import com.agentos.core.health.WorkoutType

/** Maps classifier-captured workout words ("ran", "weight lifting", "bike ride") to a
 *  [WorkoutType] name for the task graph's flat string params. */
internal object WorkoutTypeWords {
    fun normalize(word: String?): String? {
        val w = word?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val canonical = when (w) {
            "ran" -> "run"
            "swam" -> "swim"
            "hiked", "hike", "hiking" -> "walk"
            else -> w
        }
        return WorkoutType.parse(canonical)?.name
    }
}
