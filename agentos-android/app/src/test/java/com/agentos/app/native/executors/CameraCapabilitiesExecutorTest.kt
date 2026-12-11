package com.agentos.app.native.executors

import android.hardware.camera2.CameraExtensionCharacteristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraCapabilitiesExecutorTest {

    @Test
    fun `maps each real extension constant to its name`() {
        assertEquals("Portrait (Bokeh)", extensionName(CameraExtensionCharacteristics.EXTENSION_BOKEH))
        assertEquals("HDR", extensionName(CameraExtensionCharacteristics.EXTENSION_HDR))
        assertEquals("Night", extensionName(CameraExtensionCharacteristics.EXTENSION_NIGHT))
        assertEquals("Face Retouch", extensionName(CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH))
        assertEquals("Auto", extensionName(CameraExtensionCharacteristics.EXTENSION_AUTOMATIC))
    }

    @Test
    fun `returns null for an unrecognized extension value`() {
        // There is no "video mode" extension — Camera2 Extensions are a
        // still-photo-only concept, so an out-of-range value stays null,
        // not silently mapped to something misleading.
        assertNull(extensionName(-1))
        assertNull(extensionName(9999))
    }
}
