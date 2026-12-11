package com.agentos.app.native.sensor

import com.agentos.core.model.AgentContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide singleton holding the single writable AgentContext —
 * SensorFusionService is the only writer. This is the hand-off point:
 * Orchestration (Layer 4, not yet built) will read `current()` to build the
 * AgentContext it passes into ToolExecutor.execute().
 */
object AgentContextRepository {
    private val _state = MutableStateFlow(AgentContext())
    val state: StateFlow<AgentContext> = _state.asStateFlow()

    fun current(): AgentContext = _state.value

    fun update(transform: (AgentContext) -> AgentContext) {
        _state.value = transform(_state.value)
    }
}
