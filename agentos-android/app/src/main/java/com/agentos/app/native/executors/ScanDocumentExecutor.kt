package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.photos.PhotoStore
import com.agentos.app.proactive.MedicineScheduleMemory
import com.agentos.app.proactive.ScheduledIntentScheduler
import com.agentos.core.camera.DocumentKind
import com.agentos.core.camera.DocumentReader
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

private const val TAG = "ScanDocumentExecutor"

/**
 * Camera compound demo — camera → OCR → the service the page belongs to. Reads the capture the
 * camera's "Scan" tip staged ([PendingCameraCapture]; headless capture for the debug harness),
 * with the same oriented-box PaddleOCR the prescription flow uses, then routes on
 * [DocumentReader]'s verdict:
 *  - prescription → [MedicineScheduleMemory.proposeFromPageDetached] (medicine-reminder cards)
 *  - a dated notice/appointment/invitation → an "add to calendar" SUGGEST card whose approval
 *    runs calendar_write (still behind its own CONFIRM)
 *  - anything else → the text, saved with the photo to the gallery's Scans album
 * Never writes to another service directly: every follow-up waits for the user's tap.
 */
class ScanDocumentExecutor(private val appContext: Context, private val zone: ZoneId = ZoneId.systemDefault()) : ToolExecutor {
    private val camera = CameraXStillCapture(appContext)
    private val ocrEngine = PaddleOcrEngine(appContext, orientedBoxes = true)

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SCAN_DOCUMENT, appContext, listOf(Manifest.permission.CAMERA)) {
            val jpeg = PendingCameraCapture.take() ?: camera.captureJpeg()
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: error("failed to decode captured image")
            val page = withContext(Dispatchers.Default) { ocrEngine.recognizePage(bitmap) }
            val (text, confidence) = summarizeLines(page.lines)
            Log.i(TAG, "ocrConfidence=$confidence ocrText=${text.replace("\n", "\\n")}")
            val photo = PhotoStore.save(appContext, jpeg, text)
            if (text.isBlank()) {
                return@executeGuarded mapOf("summary" to "I couldn't find any text on that page — hold it flat, well lit, and try again".asParam(), "kind" to "NONE".asParam())
            }
            val reading = DocumentReader.read(text, System.currentTimeMillis(), zone)
            Log.i(TAG, "kind=${reading.kind} event=${reading.event}")
            val summary = when (reading.kind) {
                DocumentKind.PRESCRIPTION -> {
                    MedicineScheduleMemory.proposeFromPageDetached(appContext, page, text, confidence, photo.filePath)
                    "This looks like a prescription — reading the medicines now. Reminder suggestions will appear on your home screen"
                }
                DocumentKind.EVENT -> {
                    val e = reading.event!!
                    val graph = TaskGraph(
                        listOf(
                            ToolCall(
                                id = "calendar", toolName = ToolNames.CALENDAR_WRITE,
                                params = mapOf("title" to e.title, "startMillis" to e.startMillis.toString(), "endMillis" to e.endMillis.toString()),
                            ),
                        ),
                    )
                    val card = DocumentReader.describeEvent(e, zone)
                    val id = ScheduledIntentScheduler.proposeNow(appContext, Domain.CALENDAR, graph, CATEGORY_EVENT, card)
                    if (id != null) "Found a date on this page. $card — tap the card on your home screen"
                    else "Found a date on this page (\"${e.title}\"), but calendar suggestions are muted"
                }
                DocumentKind.TEXT -> "Read ${reading.lineCount} line(s): \"${reading.preview}\". Saved to Scans in your gallery"
            }
            mapOf(
                "summary" to summary.asParam(),
                "kind" to reading.kind.name.asParam(),
                "text" to text.asParam(),
                "confidence" to confidence.toDouble().asParam(),
            )
        }

    companion object {
        const val CATEGORY_EVENT = "document_event"
    }
}
