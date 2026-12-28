package com.cleanlr.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryFrameRendererTest {

    @Test
    fun `NONE style returns exact source dimensions`() {
        val geom = GalleryFrameRenderer.computeFrameGeometry(4000, 3000, ExportBorderStyle.NONE)
        assertEquals(4000, geom.outWidth)
        assertEquals(3000, geom.outHeight)
        assertEquals(0f, geom.imageLeft, 0.001f)
        assertEquals(0f, geom.imageTop, 0.001f)
        assertEquals(0f, geom.bottomChinHeight, 0.001f)
    }

    @Test
    fun `GALLERY_WHITE and GALLERY_MATTE_DARK add symmetric side padding and bottom footer chin`() {
        val white = GalleryFrameRenderer.computeFrameGeometry(2000, 1500, ExportBorderStyle.GALLERY_WHITE)
        val dark = GalleryFrameRenderer.computeFrameGeometry(2000, 1500, ExportBorderStyle.GALLERY_MATTE_DARK)
        assertEquals(white, dark)
        assertTrue(white.outWidth > 2000)
        assertTrue(white.outHeight > 1500)
        assertTrue(white.bottomChinHeight > white.imageTop)
    }

    @Test
    fun `POLAROID_EXIF creates generous bottom chin larger than top border`() {
        val geom = GalleryFrameRenderer.computeFrameGeometry(1600, 2000, ExportBorderStyle.POLAROID_EXIF)
        assertTrue(geom.outWidth > 1600)
        assertTrue(geom.outHeight > 2000)
        assertTrue(geom.bottomChinHeight >= geom.imageTop * 2f)
    }

    @Test
    fun `CINEMA_LETTERBOX preserves width and adds symmetric top and bottom bars`() {
        val geom = GalleryFrameRenderer.computeFrameGeometry(3840, 2160, ExportBorderStyle.CINEMA_LETTERBOX)
        assertEquals(3840, geom.outWidth)
        assertEquals(0f, geom.imageLeft, 0.001f)
        assertTrue(geom.imageTop >= 36f)
        assertEquals(geom.imageTop, geom.bottomChinHeight, 0.001f)
        assertEquals(2160 + (geom.imageTop * 2f).toInt(), geom.outHeight)
    }

    @Test
    fun `resolveCaption prefers explicit borderCaption then customTitle then StudioRAW fallback`() {
        val c1 = ExportConfig(borderCaption = "Leica Q3 · 28mm f/1.7", customTitle = "Ignored")
        assertEquals("Leica Q3 · 28mm f/1.7", GalleryFrameRenderer.resolveCaption(c1))

        val c2 = ExportConfig(borderCaption = "   ", customTitle = "Golden Hour")
        assertEquals("Golden Hour", GalleryFrameRenderer.resolveCaption(c2))

        val c3 = ExportConfig(borderCaption = "", customTitle = "")
        assertEquals("SHOT ON STUDIORAW", GalleryFrameRenderer.resolveCaption(c3))
    }
}
