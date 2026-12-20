package com.cleanlr

import com.cleanlr.ai.SemanticSearchEngine
import com.cleanlr.engine.video.ProceduralBeatTrackGenerator
import com.cleanlr.export.C2paManifestSigner
import com.cleanlr.model.EditRecipe
import com.cleanlr.storage.db.CatalogVectorCodec
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CleanRoomParityModulesTest {

    @Test
    fun catalogVectorCodecRoundTripAndCosine() {
        val raw = floatArrayOf(1.0f, 2.0f, -0.5f, 4.0f)
        val norm = CatalogVectorCodec.l2Normalize(raw)
        val bytes = CatalogVectorCodec.floatArrayToBytes(norm)
        val decoded = CatalogVectorCodec.bytesToFloatArray(bytes)
        assertEquals(norm.size, decoded.size)
        val sim = CatalogVectorCodec.cosineSimilarity(norm, decoded)
        assertEquals(1.0f, sim, 1e-4f)
    }

    @Test
    fun semanticTokenizerHasFixed77LengthWithStartEndTokens() {
        val tokens = SemanticSearchEngine.tokenizeTextPrompt("Golden hour sunset sky")
        assertEquals(77, tokens.size)
        assertEquals(49406L, tokens[0])
        assertTrue(tokens.contains(49407L))
    }

    @Test
    fun c2paManifestSignsAndVerifiesCryptographically() {
        val dummyBytes = "jpeg_binary_payload_test_bytes".toByteArray()
        val recipe = EditRecipe()
        val manifest = C2paManifestSigner.buildAndSignManifest(dummyBytes, recipe)
        assertEquals("ES256", manifest.algorithm)
        assertTrue(manifest.assetSha256Hex.length == 64)
        assertTrue(manifest.manifestDigestHex.length == 64)
        assertTrue(C2paManifestSigner.verifyManifestSignature(manifest))
    }

    @Test
    fun proceduralBeatTrackWritesValidWavHeader() {
        val tmp = File.createTempFile("reel_test_", ".wav")
        try {
            ProceduralBeatTrackGenerator.generateWavToFile("track_golden_chill", 2.0f, tmp)
            assertTrue(tmp.exists())
            assertTrue(tmp.length() > 44L)
            val header = tmp.readBytes().copyOfRange(0, 4).decodeToString()
            assertEquals("RIFF", header)
        } finally {
            tmp.delete()
        }
    }
}
