package com.agentos.app.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.native.executors.PendingCameraCapture
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug-only: stages a JPEG from the app's external files dir as the next camera capture, so
 * scan_document / camera_ocr / read_prescription can be exercised on known pages without holding
 * one in front of the lens.
 *   adb push page.jpg /sdcard/Android/data/com.agentos.app/files/page.jpg
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.camera.debug.STAGE_CAPTURE --es file page.jpg
 * DELETE_SCAN removes one saved scan (row + file) by its exact file name, e.g. a test page's:
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.camera.debug.DELETE_SCAN --es name 1793877951210_….jpg
 */
class CaptureDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.agentos.app.camera.debug.DELETE_SCAN") {
            val target = intent.getStringExtra("name") ?: run { Log.w(TAG, "--es name required"); return }
            val pending = goAsync()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                try {
                    val dao = com.agentos.app.data.AgentDatabase.get(context.applicationContext).capturedPhotoDao()
                    val row = dao.recent(500).firstOrNull { File(it.filePath).name == target }
                    if (row == null) Log.w(TAG, "no scan named $target")
                    else { dao.delete(row.id); Log.i(TAG, "deleted scan ${row.id} file=${File(row.filePath).delete()}") }
                } finally { pending.finish() }
            }
            return
        }
        val name = intent.getStringExtra("file") ?: run { Log.w(TAG, "--es file required"); return }
        val file = File(context.getExternalFilesDir(null), name)
        if (!file.isFile) { Log.w(TAG, "no such file: $file"); return }
        PendingCameraCapture.stage(file.readBytes())
        Log.i(TAG, "staged ${file.length()} B from $file")
    }

    private companion object { const val TAG = "CaptureDebug" }
}
