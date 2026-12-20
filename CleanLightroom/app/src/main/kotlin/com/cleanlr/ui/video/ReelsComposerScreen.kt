package com.cleanlr.ui.video

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.engine.video.ProceduralBeatTrackGenerator
import com.cleanlr.engine.video.ReelClipSpec
import com.cleanlr.engine.video.VideoExportAndFrameHelper
import com.cleanlr.model.EditRecipe
import com.cleanlr.preset.PresetManager
import kotlinx.coroutines.launch

/**
 * Clean-Room Multi-Clip 9:16 Reels Composer with Beat-Sync Procedural Audio & Preset Looks.
 */
@Composable
fun ReelsComposerScreen(
    availableAssets: List<MediaAsset>,
    initialSelection: List<MediaAsset>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var clips by remember {
        mutableStateOf(
            (if (initialSelection.isNotEmpty()) initialSelection else availableAssets.take(4)).map { asset ->
                ReelClipSpec(
                    uri = asset.uri,
                    fileName = asset.fileName,
                    isVideo = asset.isVideo,
                    durationMs = if (asset.isVideo && asset.durationMs > 0) asset.durationMs else 2400L
                )
            }
        )
    }
    var selectedPresetName by remember { mutableStateOf("Original") }
    var lookRecipe by remember { mutableStateOf(EditRecipe()) }
    var selectedAudioTrackId by remember { mutableStateOf("track_golden_chill") }
    var isExporting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(Color(0xFF1A1A1A))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(
                text = "Reels Composer (9:16)",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Button(
                enabled = !isExporting && clips.isNotEmpty(),
                onClick = {
                    scope.launch {
                        isExporting = true
                        val res = VideoExportAndFrameHelper.exportReel(
                            context = context,
                            clips = clips,
                            lookRecipe = lookRecipe,
                            audioTrackId = selectedAudioTrackId
                        )
                        isExporting = false
                        val msg = res.fold(
                            onSuccess = { "Reel exported (1080x1920 MP4) to Movies/CleanLightroom" },
                            onFailure = { "Reel export error: ${it.message}" }
                        )
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7C7B))
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text("Export Reel", fontSize = 13.sp)
                }
            }
        }

        // Storyboard Summary Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(16.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF121212))
                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
                Icon(Icons.Default.MovieCreation, contentDescription = null, tint = Color(0xFF1DB5A6), modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(10.dp))
                val totalSec = clips.sumOf { it.durationMs } / 1000.0
                Text(
                    text = "${clips.size} clips • %.1fs • 1080×1920".format(totalSec),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                val track = ProceduralBeatTrackGenerator.BUILTIN_TRACKS.firstOrNull { it.id == selectedAudioTrackId }
                Text(
                    text = "Look: $selectedPresetName • Audio: ${track?.title ?: "Silent"}",
                    color = Color(0xFFB5B5B5),
                    fontSize = 12.sp
                )
            }
        }

        // Clip Timeline
        Text(
            text = "Timeline Clips (tap duration or add from Library)",
            color = Color(0xFFB5B5B5),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(clips) { idx, clip ->
                Surface(
                    color = Color(0xFF242424),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.width(132.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = clip.fileName,
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                modifier = Modifier.size(20.dp),
                                onClick = { clips = clips.filterIndexed { i, _ -> i != idx } }
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = Color(0xFFEB5E5E), modifier = Modifier.size(16.dp))
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (clip.isVideo) "Video clip" else "Photo ${(clip.durationMs / 1000f)}s",
                            color = Color(0xFF1DB5A6),
                            fontSize = 11.sp,
                            modifier = Modifier.clickable {
                                if (!clip.isVideo) {
                                    val next = if (clip.durationMs >= 4000L) 1500L else clip.durationMs + 500L
                                    clips = clips.mapIndexed { i, c -> if (i == idx) c.copy(durationMs = next) else c }
                                }
                            }
                        )
                    }
                }
            }
        }

        // Beat-Sync Audio Selector
        Text(
            text = "Beat-Sync Music",
            color = Color(0xFFB5B5B5),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProceduralBeatTrackGenerator.BUILTIN_TRACKS.forEach { track ->
                val sel = track.id == selectedAudioTrackId
                Surface(
                    color = if (sel) Color(0xFF0E7C7B) else Color(0xFF2C2C2C),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.clickable { selectedAudioTrackId = track.id }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(track.title, color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }

        // Look / Preset Selector
        Text(
            text = "Color Look / Preset",
            color = Color(0xFFB5B5B5),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = if (selectedPresetName == "Original") Color(0xFF0E7C7B) else Color(0xFF2C2C2C),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.clickable {
                    selectedPresetName = "Original"
                    lookRecipe = EditRecipe()
                }
            ) {
                Text("Original", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            PresetManager.STARTER_PACK.take(10).forEach { preset ->
                val sel = selectedPresetName == preset.name
                Surface(
                    color = if (sel) Color(0xFF0E7C7B) else Color(0xFF2C2C2C),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.clickable {
                        selectedPresetName = preset.name
                        lookRecipe = PresetManager.applyPresetWithAmount(EditRecipe(), preset, 100f)
                    }
                ) {
                    Text(preset.name, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
        }
    }
}
