package com.cleanlr.ui.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.export.ExportBorderStyle
import com.cleanlr.export.ExportColorSpace
import com.cleanlr.export.ExportConfig
import com.cleanlr.export.ExportFormat
import com.cleanlr.export.OutputSharpening
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Pro Export Config Bottom Sheet Dialog:
 * Supports JPEG, PNG, WebP, TIFF, AVIF, DNG/Original, sRGB/Display P3/Adobe RGB gamut,
 * Output Sharpening, Custom Pixel Dimensions, Text/Badge/PNG Logo Watermark overlay,
 * 7-option Metadata Checklist, Filename Template, and 1-Tap Save Copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportConfigBottomSheet(
    onDismiss: () -> Unit,
    onExportConfirmed: (ExportConfig) -> Unit,
    onBatchExportRequested: ((ExportConfig) -> Unit)? = null,
    onExportCubeLutRequested: (() -> Unit)? = null,
    initialConfig: ExportConfig = ExportConfig()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var format by remember { mutableStateOf(initialConfig.format) }
    var quality by remember { mutableFloatStateOf(initialConfig.quality.toFloat()) }
    var dimensionMode by remember {
        mutableIntStateOf(
            when {
                initialConfig.customWidthPx != null -> 2
                initialConfig.maxDimension == 2048 -> 1
                else -> 0
            }
        )
    }
    var customWidthStr by remember { mutableStateOf((initialConfig.customWidthPx ?: 2560).toString()) }
    var colorSpace by remember { mutableStateOf(initialConfig.colorSpace) }
    var sharpening by remember { mutableStateOf(initialConfig.outputSharpening) }
    var includeExif by remember { mutableStateOf(initialConfig.includeExif) }
    var stripLocationInfo by remember { mutableStateOf(initialConfig.stripLocationInfo) }

    // 7-Option Metadata Checklist + custom inputs
    var metaAll by remember { mutableStateOf(initialConfig.metaAll) }
    var metaCameraRaw by remember { mutableStateOf(initialConfig.metaCameraRaw) }
    var metaCopyrightOnly by remember { mutableStateOf(initialConfig.metaCopyrightOnly) }
    var metaTitleCaption by remember { mutableStateOf(initialConfig.metaTitleCaption) }
    var metaKeywords by remember { mutableStateOf(initialConfig.metaKeywords) }
    var metaPerson by remember { mutableStateOf(initialConfig.metaPerson) }
    var metaLocation by remember { mutableStateOf(initialConfig.metaLocation && !initialConfig.stripLocationInfo) }
    var customCopyright by remember { mutableStateOf(initialConfig.customCopyright) }
    var customTitle by remember { mutableStateOf(initialConfig.customTitle) }
    var customCaption by remember { mutableStateOf(initialConfig.customCaption) }
    var customKeywords by remember { mutableStateOf(initialConfig.customKeywords) }
    var customPersonInfo by remember { mutableStateOf(initialConfig.customPersonInfo) }
    var includeContentCredentials by remember(initialConfig) {
        val defaultC2pa = context
            .getSharedPreferences("cleanlr_library_prefs", android.content.Context.MODE_PRIVATE)
            .getBoolean("c2pa_default_enabled", false)
        mutableStateOf(initialConfig.includeContentCredentials || defaultC2pa)
    }
    var superResolution2x by remember { mutableStateOf(initialConfig.superResolution2x) }
    var borderStyle by remember { mutableStateOf(initialConfig.borderStyle) }
    var borderCaption by remember { mutableStateOf(initialConfig.borderCaption) }

    // Watermark State (Text, Badge, PNG Logo)
    var includeWatermark by remember { mutableStateOf(initialConfig.includeWatermark) }
    var watermarkText by remember { mutableStateOf(initialConfig.watermarkText) }
    var watermarkOpacity by remember { mutableFloatStateOf(initialConfig.watermarkOpacity) }
    var watermarkSizePercent by remember { mutableFloatStateOf(initialConfig.watermarkSizePercent) }
    var watermarkPosition by remember { mutableIntStateOf(initialConfig.watermarkPosition) }
    var watermarkFont by remember { mutableStateOf(initialConfig.watermarkFont) }
    var watermarkStyle by remember { mutableStateOf(initialConfig.watermarkStyle) }
    var watermarkImagePath by remember { mutableStateOf(initialConfig.watermarkImagePath) }
    var watermarkPreviewBmp by remember { mutableStateOf<Bitmap?>(null) }

    var filenameTemplate by remember { mutableStateOf(initialConfig.filenameTemplate) }
    var autoShare by remember { mutableStateOf(initialConfig.autoShare) }

    LaunchedEffect(watermarkImagePath) {
        watermarkPreviewBmp = withContext(Dispatchers.IO) {
            val path = watermarkImagePath ?: return@withContext null
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }

    val logoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val savedPath = runCatching {
                    val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    } ?: return@runCatching null
                    val maxEdge = maxOf(decoded.width, decoded.height)
                    val scaled = if (maxEdge > 1024) {
                        val s = 1024f / maxEdge
                        Bitmap.createScaledBitmap(
                            decoded,
                            (decoded.width * s).toInt().coerceAtLeast(1),
                            (decoded.height * s).toInt().coerceAtLeast(1),
                            true
                        ).also { if (it !== decoded) decoded.recycle() }
                    } else {
                        decoded
                    }
                    val dir = File(context.filesDir, "watermarks").apply { mkdirs() }
                    val outFile = File(dir, "watermark_logo_${System.currentTimeMillis()}.png")
                    FileOutputStream(outFile).use { fos ->
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                    scaled.recycle()
                    outFile.absolutePath
                }.getOrNull()

                if (savedPath != null) {
                    withContext(Dispatchers.Main) {
                        watermarkImagePath = savedPath
                        watermarkStyle = "PNG Logo"
                        includeWatermark = true
                        if (watermarkSizePercent < 6f) {
                            watermarkSizePercent = 12f
                        }
                    }
                }
            }
        }
    }

    val supportsExifFormat = format == ExportFormat.JPEG || format == ExportFormat.PNG || format == ExportFormat.WEBP

    fun syncAllMetaFlag() {
        metaAll = !metaCopyrightOnly && metaCameraRaw && metaTitleCaption && metaKeywords && metaPerson && metaLocation
    }

    fun buildConfig(shareOverride: Boolean? = null): ExportConfig = ExportConfig(
        format = format,
        quality = quality.toInt().coerceIn(1, 100),
        maxDimension = if (dimensionMode == 1) 2048 else null,
        includeExif = includeExif && supportsExifFormat,
        autoShare = shareOverride ?: autoShare,
        colorSpace = colorSpace,
        outputSharpening = sharpening,
        includeWatermark = includeWatermark,
        watermarkText = watermarkText,
        filenameTemplate = filenameTemplate,
        customWidthPx = if (dimensionMode == 2) customWidthStr.toIntOrNull()?.coerceIn(128, 12000) else null,
        stripLocationInfo = stripLocationInfo || !metaLocation || metaCopyrightOnly,
        watermarkOpacity = watermarkOpacity,
        watermarkSizePercent = watermarkSizePercent,
        watermarkPosition = watermarkPosition,
        watermarkFont = watermarkFont,
        watermarkStyle = watermarkStyle,
        watermarkImagePath = watermarkImagePath,
        metaAll = metaAll,
        metaCameraRaw = metaCameraRaw,
        metaCopyrightOnly = metaCopyrightOnly,
        metaTitleCaption = metaTitleCaption,
        metaKeywords = metaKeywords,
        metaPerson = metaPerson,
        metaLocation = metaLocation && !stripLocationInfo,
        customCopyright = customCopyright,
        customTitle = customTitle,
        customCaption = customCaption,
        customKeywords = customKeywords,
        customPersonInfo = customPersonInfo,
        includeContentCredentials = includeContentCredentials,
        superResolution2x = superResolution2x,
        borderStyle = borderStyle,
        borderCaption = borderCaption
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = LrSheetBg,
        contentColor = SpectrumTextPrimary,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = { SpectrumSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_edit_sliders),
                        contentDescription = null,
                        tint = SpectrumBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Export Settings",
                        color = SpectrumTextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_close),
                        contentDescription = "Close",
                        tint = SpectrumTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            HorizontalDivider(color = LrDividerColor, thickness = 0.85.dp)

            // 1. File Format Selection (JPEG, PNG, WebP, TIFF, AVIF, DNG)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SpectrumSectionHeader(text = "File Format")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(9.dp))
                        .background(LrRecessedBg)
                        .border(0.8.dp, LrHairlineBorder, RoundedCornerShape(9.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ExportFormat.values().forEach { fmt ->
                        val isSelected = format == fmt
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) SpectrumBlue else Color.Transparent)
                                .clickable { format = fmt }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (fmt) {
                                    ExportFormat.JPEG -> "JPEG"
                                    ExportFormat.PNG -> "PNG"
                                    ExportFormat.WEBP -> "WebP"
                                    ExportFormat.TIFF -> "TIFF"
                                    ExportFormat.AVIF -> "AVIF"
                                    ExportFormat.DNG_ORIGINAL -> "DNG"
                                },
                                color = if (isSelected) Color.White else SpectrumTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
                Text(
                    text = when (format) {
                        ExportFormat.JPEG -> "Universal photo export with camera Exif & embedded XMP."
                        ExportFormat.PNG -> "Lossless 32-bit RGBA PNG export."
                        ExportFormat.WEBP -> "Modern high-efficiency web compression."
                        ExportFormat.TIFF -> "Uncompressed 32-bit TIFF master for print & Photoshop."
                        ExportFormat.AVIF -> "HDR / next-gen compact export."
                        ExportFormat.DNG_ORIGINAL -> "Exports source DNG/RAW original master (or Baseline DNG TIFF-EP)."
                    },
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp
                )
            }

            // 2. Dimensions Selection (Original, 2048px, Custom px)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "DIMENSIONS",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpectrumSurface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Original (Full)", "Web (2048px)", "Custom px").forEachIndexed { idx, label ->
                        val isSelected = dimensionMode == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) SpectrumBlue else Color.Transparent)
                                .clickable { dimensionMode = idx }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else SpectrumTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
                if (dimensionMode == 2) {
                    OutlinedTextField(
                        value = customWidthStr,
                        onValueChange = { s -> customWidthStr = s.filter { it.isDigit() }.take(5) },
                        label = { Text("Long edge width (px)", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpectrumBlue,
                            unfocusedBorderColor = SpectrumBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }
            }

            // 3. Color Space (sRGB / Display P3 / Adobe RGB)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "COLOR SPACE",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpectrumSurface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ExportColorSpace.values().forEach { cs ->
                        val isSelected = colorSpace == cs
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) SpectrumBlue else Color.Transparent)
                                .clickable { colorSpace = cs }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cs.label.replace(" (1998)", ""),
                                color = if (isSelected) Color.White else SpectrumTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 4. Output Sharpening
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "OUTPUT SHARPENING",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutputSharpening.values().forEach { shp ->
                        val isSelected = sharpening == shp
                        Surface(
                            color = if (isSelected) SpectrumBlue else SpectrumSurface,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(0.8.dp, if (isSelected) SpectrumBlue else SpectrumBorder),
                            modifier = Modifier.clickable { sharpening = shp }
                        ) {
                            Text(
                                text = shp.label,
                                color = if (isSelected) Color.White else SpectrumTextSecondary,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // 5. Quality Slider (JPEG / WebP / AVIF)
            if (format == ExportFormat.JPEG || format == ExportFormat.WEBP || format == ExportFormat.AVIF) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "QUALITY",
                            color = SpectrumTextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "${quality.toInt()}%",
                            color = SpectrumBlue,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = quality,
                        onValueChange = { quality = it },
                        valueRange = 10f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = SpectrumBlue,
                            activeTrackColor = SpectrumBlue,
                            inactiveTrackColor = SpectrumBorder
                        )
                    )
                }
            }

            // 6. Metadata Checklist, Watermark (Text / Badge / PNG Logo) & Filename Template
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportToggleCard(
                    title = "Preserve Camera Exif & Edits",
                    subtitle = if (supportsExifFormat) "Embeds EXIF/IPTC/XMP & non-destructive recipe" else "Supported for JPEG, PNG, and WebP exports",
                    checked = includeExif && supportsExifFormat,
                    enabled = supportsExifFormat,
                    onCheckedChange = { includeExif = it }
                )

                ExportToggleCard(
                    title = "Remove Location Info (GPS)",
                    subtitle = "Strips GPS coordinates & altitude before sharing",
                    checked = stripLocationInfo || !metaLocation || metaCopyrightOnly,
                    enabled = includeExif && supportsExifFormat && !metaCopyrightOnly,
                    onCheckedChange = { strip ->
                        stripLocationInfo = strip
                        metaLocation = !strip
                        syncAllMetaFlag()
                    }
                )

                // 7-Option Metadata Checklist
                if (includeExif && supportsExifFormat) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SpectrumSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "METADATA CHECKLIST",
                            color = SpectrumTextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )

                        MetadataCheckRow(
                            label = "All Metadata",
                            checked = metaAll,
                            onCheckedChange = { checked ->
                                metaAll = checked
                                if (checked) {
                                    metaCopyrightOnly = false
                                    metaCameraRaw = true
                                    metaTitleCaption = true
                                    metaKeywords = true
                                    metaPerson = true
                                    metaLocation = true
                                    stripLocationInfo = false
                                } else {
                                    metaCameraRaw = false
                                    metaTitleCaption = false
                                    metaKeywords = false
                                    metaPerson = false
                                    metaLocation = false
                                    stripLocationInfo = true
                                }
                            }
                        )
                        MetadataCheckRow(
                            label = "Camera & Camera Raw Info",
                            checked = !metaCopyrightOnly && metaCameraRaw,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = false
                                metaCameraRaw = checked
                                syncAllMetaFlag()
                            }
                        )
                        MetadataCheckRow(
                            label = "Copyright Only",
                            checked = metaCopyrightOnly,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = checked
                                if (checked) {
                                    metaAll = false
                                    metaCameraRaw = false
                                    metaTitleCaption = false
                                    metaKeywords = false
                                    metaPerson = false
                                    metaLocation = false
                                    stripLocationInfo = true
                                } else {
                                    syncAllMetaFlag()
                                }
                            }
                        )
                        if (metaCopyrightOnly || metaAll) {
                            ExportMetaTextField(
                                value = customCopyright,
                                onValueChange = { customCopyright = it },
                                label = "Copyright / Artist (e.g. © 2026 Studio)"
                            )
                        }

                        MetadataCheckRow(
                            label = "Title & Caption",
                            checked = !metaCopyrightOnly && metaTitleCaption,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = false
                                metaTitleCaption = checked
                                syncAllMetaFlag()
                            }
                        )
                        if (!metaCopyrightOnly && metaTitleCaption) {
                            ExportMetaTextField(
                                value = customTitle,
                                onValueChange = { customTitle = it },
                                label = "Title (optional)"
                            )
                            ExportMetaTextField(
                                value = customCaption,
                                onValueChange = { customCaption = it },
                                label = "Caption (optional)"
                            )
                        }

                        MetadataCheckRow(
                            label = "Keywords",
                            checked = !metaCopyrightOnly && metaKeywords,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = false
                                metaKeywords = checked
                                syncAllMetaFlag()
                            }
                        )
                        if (!metaCopyrightOnly && metaKeywords) {
                            ExportMetaTextField(
                                value = customKeywords,
                                onValueChange = { customKeywords = it },
                                label = "Keywords (comma-separated, optional)"
                            )
                        }

                        MetadataCheckRow(
                            label = "Person Info",
                            checked = !metaCopyrightOnly && metaPerson,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = false
                                metaPerson = checked
                                syncAllMetaFlag()
                            }
                        )
                        if (!metaCopyrightOnly && metaPerson) {
                            ExportMetaTextField(
                                value = customPersonInfo,
                                onValueChange = { customPersonInfo = it },
                                label = "Person in Image (optional)"
                            )
                        }

                        MetadataCheckRow(
                            label = "Location Info",
                            checked = !metaCopyrightOnly && metaLocation && !stripLocationInfo,
                            onCheckedChange = { checked ->
                                metaCopyrightOnly = false
                                metaLocation = checked
                                stripLocationInfo = !checked
                                syncAllMetaFlag()
                            }
                        )

                        MetadataCheckRow(
                            label = "Content Credentials (ES256 C2PA Manifest)",
                            checked = includeContentCredentials,
                            onCheckedChange = { checked ->
                                includeContentCredentials = checked
                            }
                        )
                        MetadataCheckRow(
                            label = "AI Super Resolution (2x Enhance Upscale)",
                            checked = superResolution2x,
                            onCheckedChange = { checked ->
                                superResolution2x = checked
                            }
                        )
                    }
                }

                // Phase 5: Gallery Border & EXIF Frame Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpectrumSurface)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Gallery Border & Frame",
                            color = SpectrumTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            borderStyle.label,
                            color = if (borderStyle == ExportBorderStyle.NONE) SpectrumTextSecondary else SpectrumBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ExportBorderStyle.entries.forEach { styleOption ->
                            val selected = borderStyle == styleOption
                            Surface(
                                color = if (selected) SpectrumBlue else Color(0xFF28282C),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { borderStyle = styleOption }
                            ) {
                                Text(
                                    text = styleOption.label,
                                    color = if (selected) Color.White else SpectrumTextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }
                    }
                    if (borderStyle != ExportBorderStyle.NONE) {
                        OutlinedTextField(
                            value = borderCaption,
                            onValueChange = { borderCaption = it },
                            placeholder = {
                                Text(
                                    "Frame caption (default: SHOT ON STUDIORAW)",
                                    color = SpectrumTextSecondary,
                                    fontSize = 12.sp
                                )
                            },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(color = SpectrumTextPrimary, fontSize = 12.sp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Watermark Card (Text, Badge, Graphic PNG Logo)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpectrumSurface)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { includeWatermark = !includeWatermark },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_watermark),
                                contentDescription = null,
                                tint = SpectrumTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text("Include Watermark", color = SpectrumTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        SpectrumSwitch(
                            checked = includeWatermark,
                            onCheckedChange = { includeWatermark = it }
                        )
                    }
                    if (includeWatermark) {
                        // Style pills: Text | Badge | PNG Logo
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Text", "Badge", "PNG Logo").forEach { st ->
                                val sel = watermarkStyle == st
                                Surface(
                                    color = if (sel) SpectrumBlue else Color(0xFF28282C),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            watermarkStyle = st
                                            if (st == "PNG Logo" && watermarkSizePercent < 6f) {
                                                watermarkSizePercent = 12f
                                            } else if (st != "PNG Logo" && watermarkSizePercent > 5.5f) {
                                                watermarkSizePercent = 2.6f
                                            }
                                        }
                                ) {
                                    Text(
                                        text = st,
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(vertical = 7.dp),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        if (watermarkStyle == "PNG Logo") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF202024))
                                    .border(1.dp, SpectrumBorder, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF2E2E34))
                                        .border(1.dp, Color(0xFF45454C), RoundedCornerShape(6.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val bmp = watermarkPreviewBmp
                                    if (bmp != null && !bmp.isRecycled) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "PNG Watermark Preview",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(4.dp)
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_watermark),
                                            contentDescription = null,
                                            tint = SpectrumTextSecondary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (watermarkPreviewBmp != null) "PNG Logo Loaded" else "No PNG Logo Selected",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = watermarkPreviewBmp?.let { "${it.width}×${it.height}px" }
                                            ?: "Pick a transparent PNG logo file",
                                        color = SpectrumTextSecondary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { logoPickerLauncher.launch("image/png") },
                                    border = BorderStroke(1.dp, SpectrumBlue),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (watermarkPreviewBmp != null) "Change" else "Upload PNG",
                                        color = SpectrumBlue,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = watermarkText,
                                onValueChange = { watermarkText = it },
                                label = { Text("Watermark signature", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SpectrumBlue,
                                    unfocusedBorderColor = SpectrumBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Sans", "Serif", "Mono").forEach { fn ->
                                    val sel = watermarkFont == fn
                                    Surface(
                                        color = if (sel) SpectrumBlue else Color(0xFF28282C),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.weight(1f).clickable { watermarkFont = fn }
                                    ) {
                                        Text(
                                            fn,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(vertical = 6.dp),
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        // 3x3 Watermark Anchor Grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Position Anchor", color = SpectrumTextSecondary, fontSize = 11.sp)
                                Text(
                                    "Opacity ${(watermarkOpacity * 100).toInt()}% • Size ${String.format(java.util.Locale.US, "%.1f", watermarkSizePercent)}%",
                                    color = Color(0xFF9A9AA0),
                                    fontSize = 10.sp
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                for (rowIdx in 0..2) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        for (colIdx in 0..2) {
                                            val posIdx = rowIdx * 3 + colIdx
                                            val isAnchor = watermarkPosition == posIdx
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(if (isAnchor) SpectrumBlue else Color(0xFF333338))
                                                    .clickable { watermarkPosition = posIdx }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Slider(
                            value = watermarkOpacity,
                            onValueChange = { watermarkOpacity = it },
                            valueRange = 0.15f..1.0f,
                            colors = SliderDefaults.colors(thumbColor = SpectrumBlue, activeTrackColor = SpectrumBlue, inactiveTrackColor = SpectrumBorder)
                        )
                        val sizeRange = if (watermarkStyle == "PNG Logo") 4.0f..30.0f else 1.4f..5.5f
                        Slider(
                            value = watermarkSizePercent.coerceIn(sizeRange.start, sizeRange.endInclusive),
                            onValueChange = { watermarkSizePercent = it },
                            valueRange = sizeRange,
                            colors = SliderDefaults.colors(thumbColor = SpectrumBlue, activeTrackColor = SpectrumBlue, inactiveTrackColor = SpectrumBorder)
                        )
                    }
                }

                OutlinedTextField(
                    value = filenameTemplate,
                    onValueChange = { filenameTemplate = it },
                    label = { Text("File naming ({name}, {date}, {format})", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpectrumBlue,
                        unfocusedBorderColor = SpectrumBorder,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                ExportToggleCard(
                    title = "Share Photo After Export",
                    subtitle = "Automatically opens the system Share Sheet",
                    checked = autoShare,
                    enabled = true,
                    onCheckedChange = { autoShare = it }
                )
            }

            // 7. Action Buttons (1-Tap Save Copy, Batch, Full Export)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onExportConfirmed(buildConfig(shareOverride = false))
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, SpectrumBorder),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Save Copy", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    if (onBatchExportRequested != null) {
                        OutlinedButton(
                            onClick = {
                                onBatchExportRequested(buildConfig())
                                onDismiss()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SpectrumBlue),
                            border = BorderStroke(1.dp, SpectrumBlue.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Batch Export", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (onExportCubeLutRequested != null) {
                    OutlinedButton(
                        onClick = {
                            onExportCubeLutRequested()
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SpectrumBlue),
                        border = BorderStroke(1.dp, SpectrumBlue.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Export 3D .cube LUT (33×33×33)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SpectrumTextSecondary),
                        border = BorderStroke(1.dp, SpectrumBorder),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Cancel", fontSize = 14.sp)
                    }

                    Button(
                        onClick = {
                            onExportConfirmed(buildConfig())
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1.5f)
                            .height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_save_to_device),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Photo", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataCheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = SpectrumBlue,
                uncheckedColor = SpectrumTextSecondary,
                checkmarkColor = Color.White
            )
        )
        Text(
            text = label,
            color = if (checked) SpectrumTextPrimary else SpectrumTextSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal
        )
    }
}

@Composable
private fun ExportMetaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = SpectrumBlue,
            unfocusedBorderColor = SpectrumBorder,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White
        )
    )
}

@Composable
private fun ExportToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(LrRecessedBg)
            .border(0.8.dp, LrDividerColor, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) SpectrumTextPrimary else SpectrumTextDisabled,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = subtitle, color = SpectrumTextSecondary, fontSize = 11.sp)
        }
        SpectrumSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}
