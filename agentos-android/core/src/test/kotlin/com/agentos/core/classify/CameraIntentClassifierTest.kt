package com.agentos.core.classify

import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class CameraIntentClassifierTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    private suspend fun params(text: String): Map<String, String> {
        val intent = classifier.classify(text)
        val node = builder.build(intent)!!.nodes.single()
        return node.params + ("_tool" to node.toolName)
    }

    @Test
    fun `camera phrases map to mode and lens`() = runTest {
        assertEquals(mapOf("_tool" to ToolNames.OPEN_CAMERA), params("open the camera"))
        assertEquals("MACRO", params("open the camera in macro mode")["mode"])
        assertEquals("MACRO", params("switch to close-up mode")["mode"])
        assertEquals("VIDEO", params("record a video")["mode"])
        assertEquals("PHOTO", params("take a picture")["mode"])
        assertEquals("FRONT", params("take a selfie")["lens"])
        assertEquals("ULTRAWIDE", params("open the ultra-wide camera")["lens"])
        assertEquals("PORTRAIT", params("open portrait mode")["mode"])
        // Panorama is parked: an honest "not available yet", not a silent Photo.
        assertEquals("panorama", params("open the camera in panorama mode")["requestedMode"])
        assertEquals("panorama", params("take a panorama")["requestedMode"])
        assertEquals("PORTRAIT", params("take a portrait photo")["mode"])
        assertEquals("night", params("open night mode")["requestedMode"])
    }

    @Test
    fun `document scan phrases`() = runTest {
        for (t in listOf("scan this document", "read this letter", "scan my appointment slip", "scan the invitation")) {
            assertEquals(ToolNames.SCAN_DOCUMENT, params(t)["_tool"], t)
        }
        assertEquals(ToolNames.READ_PRESCRIPTION, params("scan this prescription")["_tool"])
        assertEquals(ToolNames.CAMERA_OCR, params("scan this text")["_tool"])
    }

    @Test
    fun `gallery phrases and albums`() = runTest {
        assertEquals(ToolNames.OPEN_GALLERY, params("open my gallery")["_tool"])
        assertEquals(ToolNames.OPEN_GALLERY, params("show my photos")["_tool"])
        assertEquals("VIDEOS", params("show my videos")["album"])
        assertEquals("SCREENSHOTS", params("open screenshots")["album"])
        assertEquals(ToolNames.OPEN_GALLERY, params("photos I've taken")["_tool"])
    }

    @Test
    fun `existing camera and other intents are unaffected`() = runTest {
        assertEquals("camera_ocr", classifier.classify("scan this text").action)
        assertEquals("camera_capabilities", classifier.classify("what camera modes are available").action)
        assertEquals("read_prescription", classifier.classify("scan my prescription").action)
        assertEquals("send_sms", classifier.classify("text Priya saying open the camera").action)
        assertNotEquals(Domain.CAMERA, classifier.classify("start a run").domain)
    }
}
