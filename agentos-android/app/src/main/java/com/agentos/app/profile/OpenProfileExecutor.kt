package com.agentos.app.profile

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** "open my profile" — shows Your profile (name, body details, goal, medicines). */
class OpenProfileExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_PROFILE, appContext) {
            com.agentos.app.camera.SurfaceRequests.openProfile()
            mapOf("summary" to "Opening your profile".asParam())
        }
}
