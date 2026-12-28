package com.cleanlr.engine.stage

import com.cleanlr.model.BasicAdjustments
import com.cleanlr.model.EditRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CubeLutExporterTest {

    private fun dataTriplets(cubeText: String): List<Triple<Float, Float, Float>> {
        return cubeText.lineSequence()
            .map { it.trim() }
            .filter {
                it.isNotEmpty() &&
                    !it.startsWith("#") &&
                    !it.startsWith("TITLE") &&
                    !it.startsWith("DOMAIN_") &&
                    !it.startsWith("LUT_3D_SIZE")
            }
            .map { line ->
                val parts = line.split(Regex("\\s+"))
                assertEquals("Expected 3 RGB floats on LUT line: $line", 3, parts.size)
                Triple(parts[0].toFloat(), parts[1].toFloat(), parts[2].toFloat())
            }
            .toList()
    }

    @Test
    fun `generateCubeString emits valid header, sanitized title, clamped size, and exact N3 triplets`() {
        val lutText = CubeLutExporter.generateCubeString(
            recipe = EditRecipe(),
            title = "Warm\n\"Cinema\"\t",
            size = 5 // should clamp to 9
        )
        assertTrue(lutText.contains("TITLE \"Warm 'Cinema'\""))
        assertTrue(lutText.contains("DOMAIN_MIN 0.000000 0.000000 0.000000"))
        assertTrue(lutText.contains("DOMAIN_MAX 1.000000 1.000000 1.000000"))
        assertTrue(lutText.contains("LUT_3D_SIZE 9"))

        val triplets = dataTriplets(lutText)
        assertEquals(9 * 9 * 9, triplets.size)

        // Black corner (0,0,0) stays 0
        val black = triplets.first()
        assertEquals(0.0f, black.first, 1e-4f)
        assertEquals(0.0f, black.second, 1e-4f)
        assertEquals(0.0f, black.third, 1e-4f)

        // Below AgX highlight roll-off (0.75, 0, 0), red varies fastest with near-zero channel bleed
        val midRed = triplets[6]
        assertTrue("Mid red lattice point should keep R dominant and zero G/B: $midRed", midRed.first in 0.70f..0.80f && midRed.second < 0.005f && midRed.third < 0.005f)

        // Full-peak red (1.0, 0, 0) applies soft AgX highlight roll-off while remaining overwhelmingly red
        val pureRed = triplets[8]
        assertTrue("Pure red lattice point should keep high R and low rolled-off G/B: $pureRed", pureRed.first > 0.90f && pureRed.second < 0.06f && pureRed.third < 0.06f)

        // Blue varies slowest: index 8 * 9 * 9 = (0, 0, 1)
        val pureBlue = triplets[8 * 9 * 9]
        assertTrue("Pure blue lattice point should keep high B and low R/G: $pureBlue", pureBlue.third > 0.90f && pureBlue.first < 0.06f && pureBlue.second < 0.06f)

        triplets.forEach { (r, g, b) ->
            assertTrue("R in [0,1] was $r", r in 0f..1f)
            assertTrue("G in [0,1] was $g", g in 0f..1f)
            assertTrue("B in [0,1] was $b", b in 0f..1f)
        }
    }

    @Test
    fun `generateCubeString reflects positive exposure boost and monochrome mode`() {
        val size = 17
        val neutralTriplets = dataTriplets(CubeLutExporter.generateCubeString(EditRecipe(), size = size))
        val brightRecipe = EditRecipe(basic = BasicAdjustments(exposure = 1.5f))
        val brightTriplets = dataTriplets(CubeLutExporter.generateCubeString(brightRecipe, size = size))

        val midIdx = (8 * size * size) + (8 * size) + 8 // center lattice node (0.5, 0.5, 0.5)
        assertTrue(
            "Positive +1.5 EV exposure must brighten mid-gray (${brightTriplets[midIdx].first} > ${neutralTriplets[midIdx].first})",
            brightTriplets[midIdx].first > neutralTriplets[midIdx].first + 0.15f
        )

        val bwTriplets = dataTriplets(
            CubeLutExporter.generateCubeString(
                EditRecipe(isBlackAndWhite = true),
                size = 9
            )
        )
        bwTriplets.forEach { (r, g, b) ->
            assertEquals("B&W LUT output R must equal G", r, g, 1e-4f)
            assertEquals("B&W LUT output G must equal B", g, b, 1e-4f)
        }
    }

    @Test
    fun `exportToCubeFile creates parent dirs and writes readable LUT file`() {
        val tempRoot = Files.createTempDirectory("cube_lut_test").toFile()
        try {
            val targetFile = tempRoot.resolve("nested/looks/filmic.cube")
            val written = CubeLutExporter.exportToCubeFile(
                recipe = EditRecipe(basic = BasicAdjustments(contrast = 20f)),
                outputFile = targetFile,
                title = "Filmic Punch",
                size = 17
            )
            assertTrue(written.exists())
            val content = written.readText(Charsets.UTF_8)
            assertTrue(content.contains("TITLE \"Filmic Punch\""))
            assertTrue(content.contains("LUT_3D_SIZE 17"))
            assertEquals(17 * 17 * 17, dataTriplets(content).size)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
