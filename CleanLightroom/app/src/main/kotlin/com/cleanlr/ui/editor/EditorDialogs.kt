package com.cleanlr.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.model.GridOverlayType
import com.cleanlr.model.InfoOverlayMode
import com.cleanlr.ui.components.LrDividerColor
import com.cleanlr.ui.components.LrHairlineBorder
import com.cleanlr.ui.components.LrRecessedBg
import com.cleanlr.ui.components.SpectrumModalDialog
import com.cleanlr.ui.components.SpectrumSectionHeader
import com.cleanlr.ui.components.SpectrumSegmentedControl
import com.cleanlr.ui.components.SpectrumSwitch
import com.cleanlr.ui.components.spectrumTextFieldColors
import com.cleanlr.ui.theme.CanvasBackground
import com.cleanlr.ui.theme.SpectrumBlue
import com.cleanlr.ui.theme.SpectrumTextPrimary
import com.cleanlr.ui.theme.SpectrumTextSecondary

@Composable
internal fun PasteMasksConflictDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onMerge: () -> Unit,
    onReplace: () -> Unit
) {
    if (!show) return
    SpectrumModalDialog(
        title = "Paste Masks",
        onDismiss = onDismiss,
        confirmLabel = "Merge",
        onConfirm = onMerge,
        secondaryActionLabel = "Replace",
        secondaryActionDestructive = true,
        onSecondaryAction = onReplace
    ) {
        Text(
            text = "This photo already has masks. Do you want to replace existing masks or merge copied masks?",
            color = SpectrumTextSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }
}

@Composable
internal fun EditorHelpDialog(
    topic: String?,
    versionCount: Int,
    photoExif: PhotoExifInfo?,
    onDismiss: () -> Unit
) {
    if (topic == null) return
    val message = when (topic) {
        "Crop" -> "Drag corner or edge handles to reframe. Slide the protractor wheel for manual straightening, tap Auto for horizon leveling, or switch to Geometry for Upright vertical/horizontal perspective transforms and Guided lines."
        "Profiles" -> "Profiles define the base tone and color rendering before your sliders. Tap any group and profile card to preview; use Compare (Original) to verify against unedited RAW/sRGB tones."
        "Lens Blur" -> "Adjust Blur Amount and Bokeh Boost, pick Subject or Point focus (tap photo in Point mode), refine the focal depth range slab, or brush Focus/Blur areas with Refine and Visualize Depth."
        "Your Profile" -> "Local Non-Destructive Darkroom\nActive Photo: ${photoExif?.fileName ?: "Photo"}\nDimensions: ${photoExif?.width ?: 0} × ${photoExif?.height ?: 0}\nSaved Versions: $versionCount\nAll recipes, masks, and exports stay on-device."
        else -> "Gestures:\n• Tap photo: toggle Clean Screen\n• Long-press photo: Before / After Original\n• Double-tap photo: cycle Fit / 100% / Detail zoom\n• Long-press Undo: open interactive History steps\n• Drag with 2 fingers in Detail: preview Sharpening Mask"
    }
    SpectrumModalDialog(
        title = topic,
        onDismiss = onDismiss,
        dismissLabel = null,
        confirmLabel = "Got it",
        onConfirm = onDismiss
    ) {
        Text(message, color = SpectrumTextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
internal fun EditorViewOptionsDialog(
    viewModel: EditorViewModel,
    onDismiss: () -> Unit
) {
    val isInfoOverlayVisible by viewModel.isInfoOverlayVisible.collectAsState()
    val infoOverlayMode by viewModel.infoOverlayMode.collectAsState()
    val showGrid by viewModel.showGrid.collectAsState()
    val gridOverlayType by viewModel.gridOverlayType.collectAsState()
    val isHistogramVisible by viewModel.isHistogramVisible.collectAsState()
    val canvasBackground by viewModel.canvasBackground.collectAsState()
    val showOnlyUsedTools by viewModel.showOnlyUsedTools.collectAsState()
    val showFilmstrip by viewModel.showFilmstrip.collectAsState()
    val showReviewBar by viewModel.showReviewBar.collectAsState()
    val isZoomLocked by viewModel.isZoomLocked.collectAsState()
    val isSplitView by viewModel.isSplitView.collectAsState()
    val isSplitHorizontal by viewModel.isSplitHorizontal.collectAsState()

    SpectrumModalDialog(
        title = "View Options",
        onDismiss = onDismiss,
        dismissLabel = null,
        secondaryActionLabel = "Reset",
        onSecondaryAction = { viewModel.resetViewOptions() },
        confirmLabel = "Done",
        onConfirm = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 430.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Info Overlay toggle + Mode selector (None, Info 1, Info 2)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Info Overlay", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = isInfoOverlayVisible || infoOverlayMode != InfoOverlayMode.NONE,
                    onCheckedChange = { viewModel.toggleInfoOverlay() }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpectrumSectionHeader("Info Overlay Mode")
                SpectrumSegmentedControl(
                    options = InfoOverlayMode.entries.map { it.name to it.displayName },
                    selectedKey = infoOverlayMode.name,
                    onSelect = { key -> viewModel.setInfoOverlayMode(InfoOverlayMode.valueOf(key)) }
                )
            }

            HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)

            // Independent Permanent Histogram HUD switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Show Histogram", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                    Text("Permanent corner HUD on canvas", color = SpectrumTextSecondary, fontSize = 11.sp)
                }
                SpectrumSwitch(
                    checked = isHistogramVisible,
                    onCheckedChange = { viewModel.toggleHistogram() }
                )
            }

            HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)

            // Grid & Composition Guide switch + 6 GridOverlayType pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Grid & Composition Guide", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = showGrid,
                    onCheckedChange = { viewModel.toggleGrid() }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpectrumSectionHeader("Grid Overlay Type")
                GridOverlayType.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pair.forEach { gridType ->
                            val selected = gridOverlayType == gridType
                            Surface(
                                color = if (selected) SpectrumBlue.copy(alpha = 0.22f) else LrRecessedBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, if (selected) SpectrumBlue else LrDividerColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        viewModel.setGridOverlayType(gridType)
                                        if (!showGrid) viewModel.toggleGrid()
                                    }
                            ) {
                                Text(
                                    text = gridType.displayName,
                                    color = if (selected) Color.White else SpectrumTextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)

            // Canvas Background color swatches
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SpectrumSectionHeader("Canvas Background")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CanvasBackground.entries.forEach { bg ->
                        val selected = canvasBackground == bg
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.setCanvasBackground(bg) }
                                .padding(vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(bg.color)
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) SpectrumBlue else LrHairlineBorder,
                                        shape = CircleShape
                                    )
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = bg.label,
                                color = if (selected) Color.White else SpectrumTextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)

            // Show Only Used Tools
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Only Used Tools", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = showOnlyUsedTools,
                    onCheckedChange = { viewModel.toggleShowOnlyUsedTools() }
                )
            }

            // Show Filmstrip
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Filmstrip", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = showFilmstrip,
                    onCheckedChange = { viewModel.toggleFilmstrip() }
                )
            }

            // Show Rate & Review Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Rate & Review Bar", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = showReviewBar,
                    onCheckedChange = { viewModel.toggleReviewBar() }
                )
            }

            // Lock 100% Zoom
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Lock 100% Zoom", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = isZoomLocked,
                    onCheckedChange = { viewModel.toggleZoomLock() }
                )
            }

            // Split Screen Before/After + Orientation
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Split Screen Before/After", color = SpectrumTextPrimary, fontSize = 13.5.sp)
                SpectrumSwitch(
                    checked = isSplitView,
                    onCheckedChange = { viewModel.toggleSplitView() }
                )
            }
            if (isSplitView) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpectrumSectionHeader("Split Orientation")
                    SpectrumSegmentedControl(
                        options = listOf("V" to "Vertical", "H" to "Horizontal"),
                        selectedKey = if (isSplitHorizontal) "H" else "V",
                        onSelect = { key ->
                            if ((key == "H") != isSplitHorizontal) viewModel.toggleSplitOrientation()
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun CustomAspectRatioDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var widthInput by remember { mutableStateOf("2.39") }
    var heightInput by remember { mutableStateOf("1") }
    val wVal = widthInput.trim().toFloatOrNull()
    val hVal = heightInput.trim().toFloatOrNull()
    val isValid = wVal != null && hVal != null && wVal > 0f && hVal > 0f

    SpectrumModalDialog(
        title = "Custom Aspect Ratio",
        subtitle = "Enter Width : Height (e.g. 2.39:1 or 16:10)",
        onDismiss = onDismiss,
        confirmLabel = "Apply",
        confirmEnabled = isValid,
        onConfirm = {
            if (isValid) {
                onConfirm("${widthInput.trim()}:${heightInput.trim()}")
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = widthInput,
                    onValueChange = { widthInput = it },
                    label = { Text("Width", fontSize = 11.sp) },
                    singleLine = true,
                    colors = spectrumTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Text(":", color = SpectrumTextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = heightInput,
                    onValueChange = { heightInput = it },
                    label = { Text("Height", fontSize = 11.sp) },
                    singleLine = true,
                    colors = spectrumTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("2.39" to "1", "16" to "10", "21" to "9", "2" to "1").forEach { (w, h) ->
                    Surface(
                        color = LrRecessedBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.8.dp, LrDividerColor),
                        modifier = Modifier.clickable {
                            widthInput = w
                            heightInput = h
                        }
                    ) {
                        Text(
                            text = "$w:$h",
                            color = SpectrumTextPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}
