package com.agentos.app.ui.map

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** Opens the Places map (saved places, parking spot, frequent spots, one-tap routes). */
class OpenPlacesExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_PLACES, appContext) {
            com.agentos.app.camera.SurfaceRequests.openPlaces()
            mapOf("summary" to "Opening your places".asParam())
        }
}
