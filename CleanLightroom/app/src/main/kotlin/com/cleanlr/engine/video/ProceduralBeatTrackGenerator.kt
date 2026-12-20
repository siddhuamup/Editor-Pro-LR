package com.cleanlr.engine.video

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

data class ReelAudioTrack(
    val id: String,
    val title: String,
    val bpm: Int,
    val mood: String
)

/**
 * Clean-Room procedural WAV synthesizer generating royalty-free ambient/beat backing tracks
 * on-device so Reels Composer works 100% offline with zero copyrighted audio assets.
 */
object ProceduralBeatTrackGenerator {

    val BUILTIN_TRACKS = listOf(
        ReelAudioTrack("track_none", "Original Audio / Silent", 0, "Muted"),
        ReelAudioTrack("track_golden_chill", "Golden Horizon", 92, "Chill Ambient"),
        ReelAudioTrack("track_pulse_travel", "City Pulse", 118, "Upbeat Electronic"),
        ReelAudioTrack("track_cinematic_drift", "Deep Horizon", 78, "Cinematic")
    )

    fun generateWavToFile(trackId: String, durationSeconds: Float, outFile: File): File {
        val sampleRate = 44100
        val numSamples = (sampleRate * durationSeconds.coerceIn(1f, 60f)).toInt()
        val pcm = ShortArray(numSamples)
        val track = BUILTIN_TRACKS.firstOrNull { it.id == trackId } ?: BUILTIN_TRACKS[1]
        val bps = track.bpm / 60.0

        val chords = when (trackId) {
            "track_pulse_travel" -> arrayOf(
                doubleArrayOf(220.0, 261.63, 329.63),
                doubleArrayOf(174.61, 220.0, 261.63),
                doubleArrayOf(196.0, 246.94, 293.66)
            )
            "track_cinematic_drift" -> arrayOf(
                doubleArrayOf(130.81, 196.0, 246.94),
                doubleArrayOf(146.83, 220.0, 261.63)
            )
            else -> arrayOf(
                doubleArrayOf(196.0, 246.94, 293.66),
                doubleArrayOf(220.0, 261.63, 329.63)
            )
        }

        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val beatPhase = (t * bps) % 1.0
            val chordIdx = ((t * bps / 4.0).toInt()) % chords.size
            val notes = chords[chordIdx]

            var pad = 0.0
            for (freq in notes) {
                pad += sin(2.0 * PI * freq * t) / notes.size
            }
            val kick = if (beatPhase < 0.14) {
                val kickEnv = 1.0 - (beatPhase / 0.14)
                sin(2.0 * PI * (55.0 + 70.0 * kickEnv) * beatPhase) * kickEnv * 0.45
            } else 0.0

            val fadeIn = (t / 0.4).coerceIn(0.0, 1.0)
            val fadeOut = ((durationSeconds - t) / 0.5).coerceIn(0.0, 1.0)
            val mixed = (pad * 0.26 + kick) * fadeIn * fadeOut
            pcm[i] = (mixed.coerceIn(-0.98, 0.98) * Short.MAX_VALUE).toInt().toShort()
        }

        outFile.parentFile?.mkdirs()
        writeWavFile(outFile, pcm, sampleRate)
        return outFile
    }

    private fun writeWavFile(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16) // PCM chunk
        header.putShort(1) // PCM format
        header.putShort(1) // mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataSize)

        val pcmBytes = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) pcmBytes.putShort(s)

        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(pcmBytes.array())
        }
    }
}
