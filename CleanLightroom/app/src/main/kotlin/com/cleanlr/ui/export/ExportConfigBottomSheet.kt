package com.cleanlr.ui.export

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.export.ExportColorSpace
import com.cleanlr.export.ExportConfig
import com.cleanlr.export.ExportFormat
import com.cleanlr.export.OutputSharpening
import com.cleanlr.ui.theme.*

/**
 * Pro Export Config Bottom Sheet Dialog:
 * Supports JPEG, PNG, WebP, TIFF, AVIF, DNG/Original, sRGB/Display P3/Adobe RGB gamut,
 * Output Sharpening, Custom Pixel Dimensions, Watermark overlay, Filename Template, and 1-Tap Save Copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportConfigBottomSheet(
    onDismiss: () -> Unit,
    onExportConfirmed: (ExportConfig) -> Unit,
    onBatchExportRequested: ((ExportConfig) -> Unit)? = null,
    initialConfig: ExportConfig = ExportConfig()
) {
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
    var includeWatermark by remember { mutableStateOf(initialConfig.includeWatermark) }
    var watermarkText by remember { mutableStateOf(initialConfig.watermarkText) }
    var watermarkOpacity by remember { mutableFloatStateOf(initialConfig.watermarkOpacity) }
    var watermarkSizePercent by remember { mutableFloatStateOf(initialConfig.watermarkSizePercent) }
    var watermarkPosition by remember { mutableIntStateOf(initialConfig.watermarkPosition) }
    var watermarkFont by remember { mutableStateOf(initialConfig.watermarkFont) }
    var watermarkStyle by remember { mutableStateOf(initialConfig.watermarkStyle) }
    var filenameTemplate by remember { mutableStateOf(initialConfig.filenameTemplate) }
    var autoShare by remember { mutableStateOf(initialConfig.autoShare) }

    fun buildConfig(shareOverride: Boolean? = null): ExportConfig = ExportConfig(
        format = format,
        quality = quality.toInt().coerceIn(1, 100),
        maxDimension = if (dimensionMode == 1) 2048 else null,
        includeExif = includeExif && format == ExportFormat.JPEG,
        autoShare = shareOverride ?: autoShare,
        colorSpace = colorSpace,
        outputSharpening = sharpening,
        includeWatermark = includeWatermark,
        watermarkText = watermarkText,
        filenameTemplate = filenameTemplate,
        customWidthPx = if (dimensionMode == 2) customWidthStr.toIntOrNull()?.coerceIn(128, 12000) else null,
        stripLocationInfo = stripLocationInfo,
        watermarkOpacity = watermarkOpacity,
        watermarkSizePercent = watermarkSizePercent,
        watermarkPosition = watermarkPosition,
        watermarkFont = watermarkFont,
        watermarkStyle = watermarkStyle
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SpectrumElevated,
        contentColor = SpectrumTextPrimary,
        dragHandle = {
            Surface(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(36.dp)
                    .height(4.dp),
                color = SpectrumBorder,
                shape = RoundedCornerShape(2.dp)
            ) {}
        }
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

            HorizontalDivider(color = SpectrumBorder, thickness = 1.dp)

            // 1. File Format Selection (JPEG, PNG, WebP, TIFF, AVIF, DNG)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "FILE FORMAT",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpectrumSurface)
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
                        ExportFormat.DNG_ORIGINAL -> "Exports source DNG/RAW original master (or lossless TIFF)."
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

            // 6. Metadata, Watermark & Filename Template
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportToggleCard(
                    title = "Preserve Camera Exif & Edits",
                    subtitle = if (format == ExportFormat.JPEG) "Embeds camera EXIF & non-destructive recipe" else "Supported for JPEG exports",
                    checked = includeExif && format == ExportFormat.JPEG,
                    enabled = format == ExportFormat.JPEG,
                    onCheckedChange = { includeExif = it }
                )

                ExportToggleCard(
                    title = "Remove Location Info (GPS)",
                    subtitle = "Strips GPS coordinates & altitude before sharing",
                    checked = stripLocationInfo,
                    enabled = includeExif && format == ExportFormat.JPEG,
                    onCheckedChange = { stripLocationInfo = it }
                )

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
                        Switch(
                            checked = includeWatermark,
                            onCheckedChange = { includeWatermark = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SpectrumBlue)
                        )
                    }
                    if (includeWatermark) {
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
                        // Style & Font pills
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Text", "Badge").forEach { st ->
                                val sel = watermarkStyle == st
                                Surface(
                                    color = if (sel) SpectrumBlue else Color(0xFF28282C),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.weight(1f).clickable { watermarkStyle = st }
                                ) {
                                    Text(st, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }
                            }
                            listOf("Sans", "Serif", "Mono").forEach { fn ->
                                val sel = watermarkFont == fn
                                Surface(
                                    color = if (sel) SpectrumBlue else Color(0xFF28282C),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.weight(1f).clickable { watermarkFont = fn }
                                ) {
                                    Text(fn, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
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
                                Text("Opacity ${(watermarkOpacity * 100).toInt()}% • Size ${String.format(java.util.Locale.US, "%.1f", watermarkSizePercent)}%", color = Color(0xFF9A9AA0), fontSize = 10.sp)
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
                        Slider(
                            value = watermarkSizePercent,
                            onValueChange = { watermarkSizePercent = it },
                            valueRange = 1.4f..5.5f,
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
            .background(SpectrumSurface)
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = SpectrumBlue,
                uncheckedThumbColor = SpectrumTextSecondary,
                uncheckedTrackColor = SpectrumBorder
            )
        )
    }
}
