package com.cleanlr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleanlr.R
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.preset.Preset
import com.cleanlr.preset.PresetManager
import com.cleanlr.storage.LocalDocumentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
fun LibraryDrawerDetailDialog(
    topic: String,
    photoCount: Int,
    onOpenSamplePhoto: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    val store = remember { LocalDocumentStore(context) }

    var diskCacheBytes by remember(topic) { mutableLongStateOf(store.getDiskCacheSizeBytes()) }
    var autoToneOnImport by remember { mutableStateOf(prefs.getBoolean("auto_tone_import", false)) }
    var hapticsEnabled by remember { mutableStateOf(prefs.getBoolean("haptics_enabled", true)) }
    var preferP3Preview by remember { mutableStateOf(prefs.getBoolean("prefer_p3_preview", true)) }
    var highResAiMasks by remember { mutableStateOf(prefs.getBoolean("early_highres_masks", true)) }
    var liveFocusPeaking by remember { mutableStateOf(prefs.getBoolean("early_focus_peaking", true)) }
    var userRating by remember { mutableIntStateOf(prefs.getInt("user_app_rating", 5)) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1E1E20),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D0D4),
        title = {
            Text(topic, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (topic) {
                    "Account" -> {
                        Text("CleanLightroom Local Studio Account", color = Color.White, fontWeight = FontWeight.Medium)
                        Text("Indexed Assets: $photoCount photos", fontSize = 13.sp, color = Color(0xFFB0B0B6))
                        Text("Storage Mode: On-Device Non-Destructive Sidecars (XMP + JSON)", fontSize = 12.sp, color = Color(0xFF8E8E94))
                    }
                    "Premium Features" -> {
                        val engines = listOf(
                            "BiRefNet-Lite FP16" to "AI Subject & Portrait Matting",
                            "DepthAnythingV2 Small" to "16-Bit Monocular Depth Blur",
                            "LaMa FP16 Inpainter" to "Generative Object Remove",
                            "MobileSAM INT8" to "Object-Aware Tap Selection",
                            "Camera2 RAW_SENSOR" to "Hardware DNG Capture"
                        )
                        engines.forEach { (name, desc) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(desc, color = Color(0xFF9C9CA4), fontSize = 11.sp)
                                }
                                Text("ACTIVE", color = Color(0xFF4CD964), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    "Early access" -> {
                        PreferenceToggleRow("512px/1024px High-Res AI Masks", highResAiMasks) {
                            highResAiMasks = it
                            prefs.edit().putBoolean("early_highres_masks", it).apply()
                        }
                        PreferenceToggleRow("Live Sobel Camera Focus Peaking", liveFocusPeaking) {
                            liveFocusPeaking = it
                            prefs.edit().putBoolean("early_focus_peaking", it).apply()
                        }
                    }
                    "Preferences" -> {
                        PreferenceToggleRow("Auto-Tone on Import", autoToneOnImport) {
                            autoToneOnImport = it
                            prefs.edit().putBoolean("auto_tone_import", it).apply()
                        }
                        PreferenceToggleRow("Display P3 Wide Gamut Engine", preferP3Preview) {
                            preferP3Preview = it
                            prefs.edit().putBoolean("prefer_p3_preview", it).apply()
                        }
                        PreferenceToggleRow("Tactile Dial Haptics", hapticsEnabled) {
                            hapticsEnabled = it
                            prefs.edit().putBoolean("haptics_enabled", it).apply()
                        }
                    }
                    "What's New" -> {
                        val highlights = listOf(
                            "• 3D Point Color Mixer with Eyedropper & Range Visualization",
                            "• True Multi-Layer Mask Local Render Pipeline",
                            "• Physical 16-bit Depth Focal Range Slab + Depth Refine Brush",
                            "• Real Camera2 RAW/DNG Viewfinder with Sensor Spirit Level",
                            "• TIFF, Adobe RGB & Display P3 Export + MP4 Edit Replay"
                        )
                        highlights.forEach { Text(it, fontSize = 12.5.sp, color = Color(0xFFDCDCE0)) }
                    }
                    "About Lightroom" -> {
                        Text("CleanLightroom v11.8.15 Engine", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("16-bit RGBA16F Linear ProPhoto GPU Pipeline (OpenGL ES 3.0)", fontSize = 12.sp, color = Color(0xFFAAAAB0))
                        Text("ONNX Runtime AI Vision Pipeline • Non-Destructive Recipe Engine", fontSize = 12.sp, color = Color(0xFF8E8E94))
                    }
                    "Local storage" -> {
                        val mb = diskCacheBytes / (1024f * 1024f)
                        Text(
                            text = String.format(java.util.Locale.US, "Catalog, Versions & Retouch Cache: %.2f MB", mb),
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text("Includes saved non-destructive recipes, version snapshots, and Generative Remove plates.", fontSize = 12.sp, color = Color(0xFF9C9CA2))
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                store.clearDiskCaches()
                                diskCacheBytes = store.getDiskCacheSizeBytes()
                                statusNote = "Retouch & temp caches cleared"
                            },
                            border = BorderStroke(1.dp, Color(0xFF1686FF))
                        ) {
                            Text("Clear Cache", color = Color(0xFF1686FF))
                        }
                    }
                    "Help & Support" -> {
                        val tips = listOf(
                            "• Hold canvas: Temporary Before / After comparison",
                            "• Two-finger tap: Undo last edit",
                            "• Three-finger tap: Redo edit",
                            "• Pinch in Library Grid: Scale 2 to 5 columns",
                            "• Detail > 2-finger touch: Real-time Sharpen Masking edges"
                        )
                        tips.forEach { Text(it, fontSize = 12.5.sp, color = Color(0xFFDCDCE0)) }
                    }
                    "Rate Lightroom" -> {
                        Text("Enjoying CleanLightroom?", color = Color.White, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (star in 1..5) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                    contentDescription = "$star stars",
                                    tint = if (star <= userRating) Color(0xFFFFB300) else Color(0xFF4A4A4E),
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clickable {
                                            userRating = star
                                            prefs.edit().putInt("user_app_rating", star).apply()
                                            statusNote = "Thank you for rating $star/5 stars!"
                                        }
                                )
                            }
                        }
                    }
                    else -> {
                        Text("No unread alerts. Camera, Catalog & AI engines ready.", fontSize = 13.sp)
                    }
                }
                statusNote?.let {
                    Text(it, color = Color(0xFF4CD964), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (topic == "Help & Support") {
                    TextButton(onClick = {
                        onDismiss()
                        onOpenSamplePhoto()
                    }) {
                        Text("Open Editor", color = Color(0xFF1686FF))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", color = Color.White)
                }
            }
        }
    )
}

@Composable
private fun PreferenceToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF1686FF))
        )
    }
}

@Composable
fun LibrarySlideshowDialog(
    photos: List<MediaAsset>,
    onClose: () -> Unit
) {
    if (photos.isEmpty()) return
    val context = LocalContext.current
    var currentIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }

    LaunchedEffect(isPlaying, photos.size) {
        if (!isPlaying) return@LaunchedEffect
        while (isActive) {
            delay(3200L)
            currentIndex = (currentIndex + 1) % photos.size
        }
    }

    val currentAsset = photos[currentIndex.coerceIn(0, photos.lastIndex)]
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = currentAsset.uriString) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(currentAsset.uri, Size(1440, 1440), null)
                } else {
                    context.contentResolver.openInputStream(currentAsset.uri)?.use { BitmapFactory.decodeStream(it) }
                }
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = currentAsset.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Top Close & Index Counter
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = Color(0x88000000), shape = RoundedCornerShape(16.dp)) {
                    Text(
                        text = "${currentIndex + 1} / ${photos.size} • ${currentAsset.fileName}",
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(painter = painterResource(R.drawable.ic_lr_close), contentDescription = "Close Slideshow", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            // Bottom Prev / Play-Pause / Next Bar
            Surface(
                color = Color(0xBB161618),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    IconButton(onClick = {
                        currentIndex = (currentIndex - 1 + photos.size) % photos.size
                    }) {
                        Icon(painter = painterResource(R.drawable.ic_lr_variation_prev), contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Surface(
                        color = Color(0xFF1686FF),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.clickable { isPlaying = !isPlaying }
                    ) {
                        Text(
                            text = if (isPlaying) "Pause" else "Play",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp)
                        )
                    }
                    IconButton(onClick = {
                        currentIndex = (currentIndex + 1) % photos.size
                    }) {
                        Icon(painter = painterResource(R.drawable.ic_lr_variation_next), contentDescription = "Next", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

private data class CommunityShowcasePost(
    val id: String,
    val title: String,
    val author: String,
    val category: String,
    val gear: String,
    val gradientColors: List<Color>,
    val preset: Preset
)

@Composable
fun InteractiveCommunityWorkspace(
    photos: List<MediaAsset>,
    onOpenWithPreset: (MediaAsset, Preset) -> Unit,
    onPickPhoto: () -> Unit
) {
    var selectedCategory by remember { mutableStateOf("Featured") }
    var remixedStatus by remember { mutableStateOf<String?>(null) }
    val categories = listOf("Featured", "Portraits", "Cinematic", "Landscapes", "Vintage")

    val allPresets = remember { PresetManager.ALL_PRESETS }
    val posts = remember(allPresets) {
        val find: (String) -> Preset = { key ->
            allPresets.firstOrNull { it.name.contains(key, ignoreCase = true) } ?: allPresets.first()
        }
        listOf(
            CommunityShowcasePost(
                id = "c1",
                title = "Golden Hour Anamorphic Glow",
                author = "@arjun_raw",
                category = "Cinematic",
                gear = "35mm f/1.4 • ISO 100 • 1/1000s",
                gradientColors = listOf(Color(0xFF1A2A3A), Color(0xFFD47B3E), Color(0xFF281812)),
                preset = find("Teal")
            ),
            CommunityShowcasePost(
                id = "c2",
                title = "Editorial Skin & Soft Highlights",
                author = "@meera.frames",
                category = "Portraits",
                gear = "85mm f/1.2 • ISO 160 • 1/400s",
                gradientColors = listOf(Color(0xFF3A2D28), Color(0xFFE0B49B), Color(0xFF1D1816)),
                preset = find("Portrait")
            ),
            CommunityShowcasePost(
                id = "c3",
                title = "Alpine Contrast & Deep Sky",
                author = "@siddhu_lens",
                category = "Landscapes",
                gear = "24mm f/4 • ISO 64 • 1/250s",
                gradientColors = listOf(Color(0xFF0E294B), Color(0xFF4B89AC), Color(0xFF152028)),
                preset = find("Landscape")
            ),
            CommunityShowcasePost(
                id = "c4",
                title = "Kodak Matte Fade",
                author = "@filmgrain.lab",
                category = "Vintage",
                gear = "50mm f/1.8 • ISO 400 • 1/500s",
                gradientColors = listOf(Color(0xFF2B241E), Color(0xFFB59268), Color(0xFF1B1917)),
                preset = find("Vintage")
            )
        )
    }

    val filteredPosts = remember(selectedCategory, posts) {
        if (selectedCategory == "Featured") posts else posts.filter { it.category == selectedCategory }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F0F11))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { cat ->
                val sel = cat == selectedCategory
                Surface(
                    color = if (sel) Color(0xFF1686FF) else Color(0xFF222226),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.clickable { selectedCategory = cat }
                ) {
                    Text(
                        text = cat,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        remixedStatus?.let { msg ->
            Surface(
                color = Color(0xFF1B2E45),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Text(msg, color = Color(0xFF7CC0FF), fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            }
        }

        val context = LocalContext.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            itemsIndexed(filteredPosts, key = { _, p -> p.id }) { idx, post ->
                var showAfterPreview by remember { mutableStateOf(true) }
                val samplePhoto = if (photos.isNotEmpty()) photos[idx % photos.size] else null
                var sampleBitmap by remember(samplePhoto?.uri) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(samplePhoto?.uri) {
                    if (samplePhoto != null) {
                        sampleBitmap = withContext(Dispatchers.IO) {
                            loadCommunityThumbnail(context, samplePhoto.uri)
                        }
                    }
                }
                val presetMatrixFilter = remember(post.preset.recipe) {
                    val b = post.preset.recipe.basic
                    val p = post.preset.recipe.presence
                    val contrastScale = 1f + (b.contrast / 220f)
                    val expGain = Math.pow(2.0, b.exposure.toDouble()).toFloat().coerceIn(0.55f, 1.85f)
                    val totalScale = contrastScale * expGain
                    val contrastTranslate = 128f * (1f - contrastScale) + (b.blacks * 0.25f)
                    val sat = (1f + (p.saturation + p.vibrance * 0.5f) / 100f).coerceIn(0.0f, 1.8f)
                    val tempWarm = ((b.temperature - 5500f) / 4500f).coerceIn(-0.25f, 0.25f)
                    val satMat = android.graphics.ColorMatrix().apply { setSaturation(sat) }
                    val toneMat = android.graphics.ColorMatrix(
                        floatArrayOf(
                            totalScale * (1f + tempWarm * 0.35f), 0f, 0f, 0f, contrastTranslate,
                            0f, totalScale, 0f, 0f, contrastTranslate,
                            0f, 0f, totalScale * (1f - tempWarm * 0.35f), 0f, contrastTranslate,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    satMat.postConcat(toneMat)
                    androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                        androidx.compose.ui.graphics.ColorMatrix(satMat.array)
                    )
                }
                Surface(
                    color = Color(0xFF1B1B1E),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.8.dp, Color(0xFF2E2E34)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .background(
                                    if (showAfterPreview) Brush.verticalGradient(post.gradientColors)
                                    else Brush.verticalGradient(listOf(Color(0xFF2B2B2D), Color(0xFF4A4A4E), Color(0xFF1C1C1E)))
                                )
                                .clickable { showAfterPreview = !showAfterPreview }
                        ) {
                            sampleBitmap?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = post.title,
                                    contentScale = ContentScale.Crop,
                                    colorFilter = if (showAfterPreview) presetMatrixFilter else null,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color(0x33000000), Color(0xCC000000))
                                            )
                                        )
                                )
                            }
                            Surface(
                                color = Color(0xAA000000),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = if (showAfterPreview) "AFTER • Tap for Before" else "ORIGINAL • Tap for After",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(14.dp)
                            ) {
                                Text(post.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text("${post.author} • ${post.gear}", color = Color(0xFFD6D6DC), fontSize = 11.sp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Preset: ${post.preset.name}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(post.preset.description, color = Color(0xFF8E8E94), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Surface(
                                color = Color(0xFF1686FF),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.clickable {
                                    val firstPhoto = photos.firstOrNull()
                                    if (firstPhoto != null) {
                                        onOpenWithPreset(firstPhoto, post.preset)
                                    } else {
                                        remixedStatus = "Loaded preset '${post.preset.name}' — import a photo to apply"
                                        onPickPhoto()
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_community_remix_arrows),
                                        contentDescription = "Remix",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text("Remix Edit", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun loadCommunityThumbnail(context: Context, uri: Uri): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(uri, Size(480, 480), null)
        } else {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
    } catch (_: Exception) {
        null
    }
}
