package com.cleanlr.ui.video

import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.cleanlr.engine.video.VideoExportAndFrameHelper
import com.cleanlr.engine.video.VideoRecipeEffect
import com.cleanlr.model.EditRecipe
import com.cleanlr.preset.PresetManager
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.ui.components.RampedSlider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Clean-Room Video Player, Non-Destructive GLSL Grading, Trim & Frame Grab Screen.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoEditorScreen(
    videoUri: Uri,
    fileName: String,
    onBack: () -> Unit,
    onFrameExtractedToEditor: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val docStore = remember { LocalDocumentStore(context) }
    val recipeKey = remember(videoUri) { LocalDocumentStore.recipeKeyForUri(videoUri.toString()) }

    var recipe by remember(recipeKey) {
        mutableStateOf(docStore.loadRecipeDirect(recipeKey) ?: EditRecipe(assetId = recipeKey))
    }
    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var durationMs by remember { mutableLongStateOf(10000L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var trimStartMs by remember { mutableLongStateOf(0L) }
    var trimEndMs by remember { mutableLongStateOf(10000L) }
    var selectedTab by remember { mutableStateOf("Light") }
    var isExporting by remember { mutableStateOf(false) }

    val latestRecipe by rememberUpdatedState(recipe)

    val player = remember(videoUri) {
        ExoPlayer.Builder(context).build().apply {
            setVideoEffects(listOf(VideoRecipeEffect { latestRecipe }))
            setMediaItem(MediaItem.fromUri(videoUri))
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = player.duration.coerceAtLeast(1000L)
                if (dur > 0 && durationMs != dur) {
                    durationMs = dur
                    if (trimEndMs == 10000L || trimEndMs > dur) trimEndMs = dur
                }
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        player.addListener(listener)
        onDispose {
            docStore.saveRecipeDirect(recipeKey, latestRecipe)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, isPlaying, trimStartMs, trimEndMs) {
        while (true) {
            val pos = player.currentPosition
            positionMs = pos
            if (isPlaying && trimEndMs > trimStartMs + 250L && pos >= trimEndMs) {
                player.seekTo(trimStartMs)
            }
            delay(80L)
        }
    }

    LaunchedEffect(recipe) {
        docStore.saveRecipeDirect(recipeKey, recipe)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Bar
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
                text = fileName,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                enabled = !isExporting,
                onClick = {
                    scope.launch {
                        val posUs = player.currentPosition * 1000L
                        val outUri = VideoExportAndFrameHelper.extractStillFrameToMediaStore(context, videoUri, posUs)
                        if (outUri != null) {
                            Toast.makeText(context, "Still frame saved & opening in Photo Editor", Toast.LENGTH_SHORT).show()
                            onFrameExtractedToEditor(outUri)
                        } else {
                            Toast.makeText(context, "Frame grab failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color(0xFF2680EB), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Frame", color = Color(0xFF2680EB), fontSize = 13.sp)
            }
            IconButton(
                enabled = !isExporting,
                onClick = {
                    scope.launch {
                        isExporting = true
                        val res = VideoExportAndFrameHelper.exportGradedVideo(
                            context = context,
                            sourceUri = videoUri,
                            recipe = recipe,
                            trimStartMs = trimStartMs,
                            trimEndMs = trimEndMs,
                            muteAudio = isMuted
                        )
                        isExporting = false
                        val msg = res.fold(
                            onSuccess = { "Exported graded MP4 to Movies/CleanLightroom" },
                            onFailure = { "Export failed: ${it.message}" }
                        )
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color(0xFF2680EB), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Share, contentDescription = "Export MP4", tint = Color.White)
                }
            }
        }

        // Video Preview Viewport
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        this.player = player
                    }
                }
            )
        }

        // Transport + Trim Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF141414))
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (player.isPlaying) player.pause() else player.play()
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2C2C2C))
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play or Pause",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${formatVideoMs(positionMs)} / ${formatVideoMs(durationMs)}",
                    color = Color(0xFFB5B5B5),
                    fontSize = 12.sp
                )
                Spacer(Modifier.weight(1f))
                listOf(0.5f, 1f, 1.5f, 2f).forEach { spd ->
                    val sel = kotlin.math.abs(speed - spd) < 0.05f
                    Text(
                        text = "${spd}x",
                        color = if (sel) Color(0xFF2680EB) else Color(0xFF9E9E9E),
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                speed = spd
                                player.setPlaybackSpeed(spd)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                IconButton(onClick = {
                    isMuted = !isMuted
                    player.volume = if (isMuted) 0f else 1f
                }) {
                    Icon(
                        if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Mute",
                        tint = if (isMuted) Color(0xFFEB5E5E) else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Trim Bar
            val durFloat = durationMs.toFloat().coerceAtLeast(1000f)
            Text(
                text = "Trim: ${formatVideoMs(trimStartMs)} – ${formatVideoMs(trimEndMs)}",
                color = Color(0xFF9E9E9E),
                fontSize = 11.sp
            )
            RangeSlider(
                value = trimStartMs.toFloat().coerceIn(0f, durFloat)..trimEndMs.toFloat().coerceIn(0f, durFloat),
                onValueChange = { range ->
                    trimStartMs = range.start.toLong()
                    trimEndMs = range.endInclusive.toLong().coerceAtLeast(trimStartMs + 300L)
                },
                valueRange = 0f..durFloat,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFF2680EB),
                    activeTrackColor = Color(0xFF2680EB),
                    inactiveTrackColor = Color(0xFF393939)
                )
            )
        }

        // Video Non-Destructive Develop Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(215.dp)
                .background(Color(0xFF1A1A1A))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF222222))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                listOf("Light", "Color", "Effects", "Presets").forEach { tab ->
                    val active = selectedTab == tab
                    Text(
                        text = tab,
                        color = if (active) Color(0xFF2680EB) else Color(0xFFA2A2A2),
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Color(0xFF2C2C2C) else Color.Transparent)
                            .clickable { selectedTab = tab }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                when (selectedTab) {
                    "Light" -> {
                        RampedSlider(
                            label = "Exposure",
                            value = recipe.basic.exposure,
                            minVal = -4f,
                            maxVal = 4f,
                            defaultValue = 0f,
                            formatPattern = "%+.2f",
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(exposure = it)) }
                        )
                        RampedSlider(
                            label = "Contrast",
                            value = recipe.basic.contrast,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(contrast = it)) }
                        )
                        RampedSlider(
                            label = "Highlights",
                            value = recipe.basic.highlights,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(highlights = it)) }
                        )
                        RampedSlider(
                            label = "Shadows",
                            value = recipe.basic.shadows,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(shadows = it)) }
                        )
                    }
                    "Color" -> {
                        RampedSlider(
                            label = "Temp",
                            value = recipe.basic.temperature,
                            minVal = 2000f,
                            maxVal = 12000f,
                            defaultValue = 5500f,
                            isBipolar = false,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(temperature = it)) }
                        )
                        RampedSlider(
                            label = "Tint",
                            value = recipe.basic.tint,
                            minVal = -150f,
                            maxVal = 150f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(tint = it)) }
                        )
                        RampedSlider(
                            label = "Vibrance",
                            value = recipe.basic.vibrance,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(vibrance = it)) }
                        )
                        RampedSlider(
                            label = "Saturation",
                            value = recipe.basic.saturation,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(saturation = it)) }
                        )
                    }
                    "Effects" -> {
                        RampedSlider(
                            label = "Vignette",
                            value = recipe.effects.vignetteAmount,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(vignetteAmount = it)) }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("B&W Look", color = Color.White, fontSize = 13.sp)
                            Switch(
                                checked = recipe.isBlackAndWhite,
                                onCheckedChange = { recipe = recipe.copy(isBlackAndWhite = it) }
                            )
                        }
                    }
                    "Presets" -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PresetManager.STARTER_PACK.take(12).forEach { preset ->
                                Surface(
                                    color = Color(0xFF2C2C2C),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.clickable {
                                        recipe = PresetManager.applyPresetWithAmount(recipe, preset, 100f)
                                    }
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(preset.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text(preset.group, color = Color(0xFF9E9E9E), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatVideoMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%d:%02d".format(min, sec)
}
