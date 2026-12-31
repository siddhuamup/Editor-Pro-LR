package com.cleanlr.ui.video

import com.cleanlr.ui.theme.*

import android.net.Uri
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cleanlr.R
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.cleanlr.engine.video.VideoExportAndFrameHelper
import com.cleanlr.engine.video.VideoRecipeEffect
import com.cleanlr.model.EditRecipe
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cleanlr.preset.PresetManager
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.ui.components.RampedSlider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var isExportingLut by remember { mutableStateOf(false) }
    var isComparingOriginal by remember { mutableStateOf(false) }

    val latestRecipe by rememberUpdatedState(recipe)
    val latestComparingOriginal by rememberUpdatedState(isComparingOriginal)

    val player = remember(videoUri) {
        ExoPlayer.Builder(context).build().apply {
            setVideoEffects(listOf(VideoRecipeEffect { if (latestComparingOriginal) EditRecipe() else latestRecipe }))
            setMediaItem(MediaItem.fromUri(videoUri))
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(player, lifecycleOwner) {
        var errorRetryCount = 0
        var wasPlayingBeforePause = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    errorRetryCount = 0
                }
                val rawDur = player.duration
                if (rawDur > 0L && rawDur != androidx.media3.common.C.TIME_UNSET) {
                    val dur = rawDur.coerceAtLeast(1000L)
                    if (durationMs != dur) {
                        durationMs = dur
                        if (trimEndMs == 10000L || trimEndMs > dur) trimEndMs = dur
                    }
                }
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (errorRetryCount < 2) {
                    errorRetryCount++
                    player.seekTo(trimStartMs.coerceAtLeast(0L))
                    player.prepare()
                    player.playWhenReady = true
                } else {
                    player.playWhenReady = false
                    isPlaying = false
                    Toast.makeText(context, "Video playback error: ${error.errorCodeName}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    wasPlayingBeforePause = player.playWhenReady
                    player.playWhenReady = false
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause) player.playWhenReady = true
                }
                else -> {}
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            docStore.saveRecipeDirect(recipeKey, latestRecipe)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, isPlaying, trimStartMs, trimEndMs, durationMs) {
        var lastLoopSeekMs = 0L
        while (true) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            positionMs = pos
            val hasCustomTrim = trimStartMs > 50L || (durationMs > 1000L && trimEndMs < durationMs - 250L)
            val nowMs = System.currentTimeMillis()
            if (hasCustomTrim && isPlaying && trimEndMs > trimStartMs + 250L && pos >= trimEndMs && (nowMs - lastLoopSeekMs) > 450L) {
                lastLoopSeekMs = nowMs
                player.seekTo(trimStartMs)
            }
            delay(80L)
        }
    }

    LaunchedEffect(recipe) {
        delay(350L)
        withContext(Dispatchers.IO) {
            docStore.saveRecipeDirect(recipeKey, recipe)
        }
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
                Icon(painter = painterResource(R.drawable.ic_lr_back_chevron), contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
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
                enabled = !isExporting && !isExportingLut,
                onClick = {
                    val activeRecipe = recipe
                    isExportingLut = true
                    scope.launch {
                        val lutSaved = try {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    val baseName = fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifBlank { "VideoLook" }
                                    val lutFileName = "${baseName}_StudioRAW.cube"
                                    val cubeText = com.cleanlr.engine.stage.CubeLutExporter.generateCubeString(
                                        recipe = activeRecipe,
                                        title = "$baseName StudioRAW Look",
                                        size = 33
                                    )
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                        val values = android.content.ContentValues().apply {
                                            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, lutFileName)
                                            put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                                            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/StudioRAW_LUTs")
                                        }
                                        val uri = context.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                            ?: error("Could not create LUT file")
                                        context.contentResolver.openOutputStream(uri)?.use { out ->
                                            out.write(cubeText.toByteArray(Charsets.UTF_8))
                                        } ?: error("Could not open LUT output stream")
                                    } else {
                                        val dir = java.io.File(
                                            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                                            "StudioRAW_LUTs"
                                        ).apply { mkdirs() }
                                        java.io.File(dir, lutFileName).writeText(cubeText, Charsets.UTF_8)
                                    }
                                    lutFileName
                                }
                            }
                        } finally {
                            isExportingLut = false
                        }
                        val msg = lutSaved.fold(
                            onSuccess = { "3D LUT saved: Downloads/StudioRAW_LUTs/$it" },
                            onFailure = { "LUT export failed: ${it.message}" }
                        )
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            ) {
                Text(if (isExportingLut) "LUT..." else "LUT", color = SpectrumBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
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
                Icon(painter = painterResource(R.drawable.ic_lr_video_extract_frame), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Frame", color = SpectrumBlue, fontSize = 13.sp)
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
                            onSuccess = { "Exported graded MP4 to Movies/StudioRAW" },
                            onFailure = { "Export failed: ${it.message}" }
                        )
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = SpectrumBlue, strokeWidth = 2.dp)
                } else {
                    Icon(painter = painterResource(R.drawable.ic_lr_share_export), contentDescription = "Export MP4", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }

        // Video Preview Viewport (Hold anywhere to compare Original vs Graded in real time)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            isComparingOriginal = true
                            try {
                                tryAwaitRelease()
                            } finally {
                                isComparingOriginal = false
                            }
                        }
                    )
                },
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
            if (isComparingOriginal) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                ) {
                    Text(
                        text = "ORIGINAL",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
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
                        painter = painterResource(if (isPlaying) R.drawable.ic_lr_cloud_paused else R.drawable.ic_lr_video_play),
                        contentDescription = "Play or Pause",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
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
                        color = if (sel) SpectrumBlue else Color(0xFF9E9E9E),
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
                        painter = painterResource(R.drawable.ic_lr_video_volume),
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
                    thumbColor = SpectrumBlue,
                    activeTrackColor = SpectrumBlue,
                    inactiveTrackColor = Color(0xFF393939)
                )
            )
        }

        // Video Non-Destructive Develop Panel
        var selectedHslChannel by remember { mutableStateOf("Red") }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(225.dp)
                .background(Color(0xFF1A1A1A))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF222222))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                listOf("Light", "Color", "HSL", "Grading", "Effects", "Detail", "Presets").forEach { tab ->
                    val active = selectedTab == tab
                    Text(
                        text = tab,
                        color = if (active) SpectrumBlue else Color(0xFFA2A2A2),
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Color(0xFF2C2C2C) else Color.Transparent)
                            .clickable { selectedTab = tab }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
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
                        RampedSlider(
                            label = "Whites",
                            value = recipe.basic.whites,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(whites = it)) }
                        )
                        RampedSlider(
                            label = "Blacks",
                            value = recipe.basic.blacks,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(basic = recipe.basic.copy(blacks = it)) }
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
                    "HSL" -> {
                        val channels = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")
                        val chColor = mapOf(
                            "Red" to Color(0xFFE53935), "Orange" to Color(0xFFFB8C00), "Yellow" to Color(0xFFFDD835),
                            "Green" to Color(0xFF43A047), "Aqua" to Color(0xFF00ACC1), "Blue" to Color(0xFF1E88E5),
                            "Purple" to Color(0xFF8E24AA), "Magenta" to Color(0xFFD81B60)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            channels.forEach { ch ->
                                val sel = selectedHslChannel == ch
                                Box(
                                    modifier = Modifier
                                        .size(if (sel) 26.dp else 22.dp)
                                        .clip(CircleShape)
                                        .background(chColor[ch] ?: Color.Gray)
                                        .clickable { selectedHslChannel = ch }
                                )
                            }
                        }
                        val cur = when (selectedHslChannel) {
                            "Red" -> recipe.hsl.red
                            "Orange" -> recipe.hsl.orange
                            "Yellow" -> recipe.hsl.yellow
                            "Green" -> recipe.hsl.green
                            "Aqua" -> recipe.hsl.aqua
                            "Blue" -> recipe.hsl.blue
                            "Purple" -> recipe.hsl.purple
                            else -> recipe.hsl.magenta
                        }
                        fun updateCh(fn: (com.cleanlr.model.HslChannel) -> com.cleanlr.model.HslChannel) {
                            val h = recipe.hsl
                            val next = when (selectedHslChannel) {
                                "Red" -> h.copy(red = fn(h.red))
                                "Orange" -> h.copy(orange = fn(h.orange))
                                "Yellow" -> h.copy(yellow = fn(h.yellow))
                                "Green" -> h.copy(green = fn(h.green))
                                "Aqua" -> h.copy(aqua = fn(h.aqua))
                                "Blue" -> h.copy(blue = fn(h.blue))
                                "Purple" -> h.copy(purple = fn(h.purple))
                                else -> h.copy(magenta = fn(h.magenta))
                            }
                            recipe = recipe.copy(hsl = next)
                        }
                        RampedSlider(
                            label = "$selectedHslChannel Hue",
                            value = cur.hue,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { v -> updateCh { it.copy(hue = v) } }
                        )
                        RampedSlider(
                            label = "$selectedHslChannel Sat",
                            value = cur.saturation,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { v -> updateCh { it.copy(saturation = v) } }
                        )
                        RampedSlider(
                            label = "$selectedHslChannel Lum",
                            value = cur.luminance,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { v -> updateCh { it.copy(luminance = v) } }
                        )
                    }
                    "Grading" -> {
                        RampedSlider(
                            label = "Shadows Hue",
                            value = recipe.colorGrading.shadows.hue,
                            minVal = 0f,
                            maxVal = 360f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(shadows = recipe.colorGrading.shadows.copy(hue = v))) }
                        )
                        RampedSlider(
                            label = "Shadows Sat",
                            value = recipe.colorGrading.shadows.saturation,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(shadows = recipe.colorGrading.shadows.copy(saturation = v))) }
                        )
                        RampedSlider(
                            label = "Highlights Hue",
                            value = recipe.colorGrading.highlights.hue,
                            minVal = 0f,
                            maxVal = 360f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(highlights = recipe.colorGrading.highlights.copy(hue = v))) }
                        )
                        RampedSlider(
                            label = "Highlights Sat",
                            value = recipe.colorGrading.highlights.saturation,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(highlights = recipe.colorGrading.highlights.copy(saturation = v))) }
                        )
                        RampedSlider(
                            label = "Global Hue",
                            value = recipe.colorGrading.global.hue,
                            minVal = 0f,
                            maxVal = 360f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(global = recipe.colorGrading.global.copy(hue = v))) }
                        )
                        RampedSlider(
                            label = "Global Sat",
                            value = recipe.colorGrading.global.saturation,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { v -> recipe = recipe.copy(colorGrading = recipe.colorGrading.copy(global = recipe.colorGrading.global.copy(saturation = v))) }
                        )
                    }
                    "Effects" -> {
                        RampedSlider(
                            label = "Texture",
                            value = recipe.effects.texture,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(texture = it)) }
                        )
                        RampedSlider(
                            label = "Clarity",
                            value = recipe.effects.clarity,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(clarity = it)) }
                        )
                        RampedSlider(
                            label = "Dehaze",
                            value = recipe.effects.dehaze,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(dehaze = it)) }
                        )
                        RampedSlider(
                            label = "Vignette",
                            value = recipe.effects.vignetteAmount,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(vignetteAmount = it)) }
                        )
                        RampedSlider(
                            label = "Grain",
                            value = recipe.effects.grainAmount,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { recipe = recipe.copy(effects = recipe.effects.copy(grainAmount = it)) }
                        )
                    }
                    "Detail" -> {
                        RampedSlider(
                            label = "Sharpening",
                            value = recipe.detail.sharpening,
                            minVal = 0f,
                            maxVal = 150f,
                            defaultValue = 0f,
                            isBipolar = false,
                            onValueChange = { recipe = recipe.copy(detail = recipe.detail.copy(sharpening = it)) }
                        )
                        RampedSlider(
                            label = "Curve Highlights",
                            value = recipe.curves.parametricHighlights,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(curves = recipe.curves.copy(parametricHighlights = it)) }
                        )
                        RampedSlider(
                            label = "Curve Shadows",
                            value = recipe.curves.parametricShadows,
                            minVal = -100f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            onValueChange = { recipe = recipe.copy(curves = recipe.curves.copy(parametricShadows = it)) }
                        )
                    }
                    "Presets" -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PresetManager.STARTER_PACK.take(16).forEach { preset ->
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
