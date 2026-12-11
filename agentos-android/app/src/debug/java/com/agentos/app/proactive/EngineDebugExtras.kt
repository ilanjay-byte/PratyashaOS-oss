package com.agentos.app.proactive

import android.content.Intent
import com.agentos.app.ai.Qwen2VlEngine

/**
 * Applies the Qwen2VlEngine load-setting extras the debug harnesses accept, for on-device A/B runs:
 * `--ez vwarm`, `--ei vflash` (vision projector), `--ez repack`, `--ei ubatch` (language model).
 * A changed setting reloads the affected model on the next call.
 */
internal fun applyEngineDebugExtras(intent: Intent) {
    if (intent.hasExtra("vwarm")) Qwen2VlEngine.visionWarmup = intent.getBooleanExtra("vwarm", false)
    if (intent.hasExtra("vflash")) Qwen2VlEngine.visionFlashAttn = intent.getIntExtra("vflash", 1)
    if (intent.hasExtra("repack")) Qwen2VlEngine.repackWeights = intent.getBooleanExtra("repack", true)
    if (intent.hasExtra("ubatch")) Qwen2VlEngine.nUbatch = intent.getIntExtra("ubatch", 512)
}
