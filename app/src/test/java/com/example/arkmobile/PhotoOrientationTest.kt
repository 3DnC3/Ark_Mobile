package com.example.arkmobile

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** EXIF orientation mapping, including the mirror/flip flags selfies carry. */
class PhotoOrientationTest {

    @Test
    fun normalIsIdentity() {
        assertTrue(exifTransform(ExifInterface.ORIENTATION_NORMAL).isIdentity)
        assertTrue(exifTransform(ExifInterface.ORIENTATION_UNDEFINED).isIdentity)
    }

    @Test
    fun rotationsMapToDegrees() {
        assertEquals(90, exifTransform(ExifInterface.ORIENTATION_ROTATE_90).rotateDegrees)
        assertEquals(180, exifTransform(ExifInterface.ORIENTATION_ROTATE_180).rotateDegrees)
        assertEquals(270, exifTransform(ExifInterface.ORIENTATION_ROTATE_270).rotateDegrees)
    }

    @Test
    fun mirroredOrientationsAreNotTreatedAsUpright() {
        val horizontal = exifTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        assertFalse(horizontal.isIdentity)
        assertTrue(horizontal.flipHorizontal)
        assertFalse(horizontal.flipVertical)

        val vertical = exifTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL)
        assertFalse(vertical.isIdentity)
        assertFalse(vertical.flipHorizontal)
        assertTrue(vertical.flipVertical)
    }

    @Test
    fun transposeAndTransverseCombineRotationWithFlip() {
        val transpose = exifTransform(ExifInterface.ORIENTATION_TRANSPOSE)
        assertEquals(90, transpose.rotateDegrees)
        assertTrue(transpose.flipHorizontal)

        val transverse = exifTransform(ExifInterface.ORIENTATION_TRANSVERSE)
        assertEquals(270, transverse.rotateDegrees)
        assertTrue(transverse.flipHorizontal)
    }
}
