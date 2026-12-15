package de.askurious.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** When the phone offers the camera for a file input of the page (element "Datei hochladen"). */
class CameraShotTest {
    @Test
    fun imagesOfferTheCameraAndCaptureOnlyTheCamera() {
        val images = listOf("image/jpeg", "image/png", "image/webp", "image/heic", ".heic")
        assertEquals(CameraShot.Mode.PICK_OR_CAMERA, CameraShot.mode(images, false))
        assertEquals(CameraShot.Mode.CAMERA, CameraShot.mode(images, true))
        assertEquals(CameraShot.Mode.PICK_OR_CAMERA, CameraShot.mode(images + "application/pdf", false))
    }

    @Test
    fun otherFilesOnlyThePicker() {
        assertEquals(CameraShot.Mode.PICK, CameraShot.mode(listOf("audio/*"), false))
        assertEquals(CameraShot.Mode.PICK, CameraShot.mode(listOf("application/pdf"), true))
        assertTrue(CameraShot.acceptsImages(listOf("")))
        assertFalse(CameraShot.acceptsImages(listOf(".mp3")))
    }

    @Test
    fun anEmptyShotIsNone() {
        val empty = File.createTempFile("shot", ".jpg")
        assertNull(CameraShot.taken(empty))
        assertFalse(empty.exists())
        val full = File.createTempFile("shot", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(full, CameraShot.taken(full))
        full.delete()
        assertNull(CameraShot.taken(null))
    }
}
