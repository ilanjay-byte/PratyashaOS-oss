package com.agentos.app.photos

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Lists recently captured camera_ocr photos (see PhotoStore/CapturedPhotoEntity) — a plain
 * Room read, no camera session opened. "filePaths" is "|"-joined rather than a
 * ParamValue.ListValue specifically so ToolExecutorAdapter's generic details-flattening
 * doesn't collapse it to a bare count — see ResultSynthesizer's kdoc for the other half of
 * this. No permission check: reading AgentOS's own app-private files/Room DB needs none.
 */
class ViewPhotosExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.VIEW_PHOTOS, appContext) {
        val photos = PhotoStore.recent(appContext)
        mapOf(
            "filePaths" to photos.joinToString("|") { it.filePath }.asParam(),
            "count" to photos.size.asParam(),
        )
    }
}
