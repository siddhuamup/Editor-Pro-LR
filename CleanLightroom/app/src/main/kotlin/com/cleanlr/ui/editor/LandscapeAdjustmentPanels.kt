package com.cleanlr.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.model.*
import com.cleanlr.preset.Preset
import com.cleanlr.profile.ProfileManager
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

// =============================================================================
// CROP ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun CropLandscapeAdjustmentPanel(
    crop: CropAdjustments,
    cropPage: String,
    onCropPageSelected: (String) -> Unit,
    selectedAspectCategory: String,
    onAspectCategorySelected: (String) -> Unit,
    aspectRatioGuide: String?,
    onAspectRatioSelected: (String?) -> Unit,
    isExpandEnabled: Boolean,
    onExpandToggled: (Boolean) -> Unit,
    onExpandAiModeSelected: (String) -> Unit = {},
    constrainCrop: Boolean,
    onConstrainCropToggled: (Boolean) -> Unit,
    uprightMode: String,
    onUprightModeSelected: (String) -> Unit,
    distortion: Float,
    onDistortionChanged: (Float) -> Unit,
    vertical: Float,
    onVerticalChanged: (Float) -> Unit,
    horizontal: Float,
    onHorizontalChanged: (Float) -> Unit,
    rotate: Float,
    onRotateChanged: (Float) -> Unit,
    aspect: Float,
    onAspectChanged: (Float) -> Unit,
    scale: Float,
    onScaleChanged: (Float) -> Unit,
    xOffset: Float,
    onXOffsetChanged: (Float) -> Unit,
    yOffset: Float,
    onYOffsetChanged: (Float) -> Unit,
    onTouchStart: () -> Unit,
    onTouchEnd: (String) -> Unit,
    onToggleAspectLock: () -> Unit = {},
    onSwapAspectOrientation: () -> Unit = {},
    onAddGuidedLine: () -> Unit = {},
    onClearGuidedLines: () -> Unit = {}
) {
    val view = LocalView.current
    var showCustomRatioDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Tab Headers: Aspect vs Geometry
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            listOf("Aspect", "Geometry").forEach { tab ->
                val selected = cropPage == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onCropPageSelected(tab) }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tab,
                        color = if (selected) Color.White else SpectrumTextSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(4.dp))
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(2.dp)
                                .background(SpectrumBlue)
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = SpectrumGroupDivider)

        if (cropPage == "Aspect") {
            // Expand with AI Toggle Card
            Surface(
                color = Color(0xFF222222),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_quick_actions),
                            contentDescription = null,
                            tint = SpectrumBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Expand with AI", color = Color.White, fontSize = 13.sp)
                    }
                    SpectrumSwitch(
                        checked = isExpandEnabled,
                        onCheckedChange = onExpandToggled
                    )
                }
            }

            if (isExpandEnabled) {
                SpectrumSegmentedControl(
                    options = listOf(
                        "FAST_LAMA" to "Fast (LaMa)",
                        "GENERATIVE_SD_TURBO" to "Generative (SD)"
                    ),
                    selectedKey = crop.expandAiMode,
                    onSelect = onExpandAiModeSelected,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }

            // Pinned Aspect Header + Explicit Aspect Lock & Swap Orientation Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ASPECT RATIO",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Color(0xFF242426),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.8.dp, SpectrumInnerBorder),
                        modifier = Modifier.clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSwapAspectOrientation()
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_crop_swap_orient),
                            contentDescription = "Swap aspect orientation",
                            tint = Color.White,
                            modifier = Modifier.padding(6.dp).size(16.dp)
                        )
                    }
                    Surface(
                        color = if (crop.aspectLocked) SpectrumBlue.copy(alpha = 0.22f) else Color(0xFF242426),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.8.dp, if (crop.aspectLocked) SpectrumBlue else SpectrumInnerBorder),
                        modifier = Modifier.clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleAspectLock()
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (crop.aspectLocked) R.drawable.ic_lr_crop_lock_closed else R.drawable.ic_lr_crop_lock_open
                                ),
                                contentDescription = "Aspect Lock",
                                tint = if (crop.aspectLocked) SpectrumBlue else Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (crop.aspectLocked) "Locked" else "Lock",
                                color = if (crop.aspectLocked) SpectrumBlue else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            val ratios = listOf(
                "Original" to "Original",
                "Free" to "Free",
                "1:1" to "1:1",
                "4:5" to "4:5",
                "4:6" to "4:6",
                "5:4" to "5:4",
                "11:14" to "11:14",
                "16:9" to "16:9",
                "9:16" to "9:16",
                "3:2" to "3:2",
                "4:3" to "4:3",
                "1.91:1" to "1.91:1"
            )

            ratios.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { (label, ratioVal) ->
                        val isSelected = crop.aspectRatio.equals(ratioVal, ignoreCase = true) ||
                            (aspectRatioGuide != null && aspectRatioGuide.equals(ratioVal, ignoreCase = true))
                        Surface(
                            color = if (isSelected) Color(0xFF2C2C2E) else Color(0xFF1E1E1E),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (isSelected) SpectrumBlue else SpectrumInnerBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clickable {
                                    onAspectCategorySelected(if (ratioVal == "Original") "Original" else "Ratios")
                                    onAspectRatioSelected(ratioVal)
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label.replace(":", "×"),
                                    color = if (isSelected) Color.White else SpectrumTextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }

            // Custom Ratio... Button
            Surface(
                color = Color(0xFF1E1E1E),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, SpectrumBlue.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .height(42.dp)
                    .clickable { showCustomRatioDialog = true }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (ratios.none { it.second.equals(crop.aspectRatio, ignoreCase = true) } &&
                            crop.aspectRatio.contains(":")) {
                            "Custom Ratio (${crop.aspectRatio})..."
                        } else "Custom Ratio...",
                        color = SpectrumBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            // Geometry Page
            val uprightModes = listOf(
                Triple("Auto", R.drawable.ic_lr_upright_auto, "Auto"),
                Triple("Level", R.drawable.ic_lr_upright_level, "Level"),
                Triple("Vertical", R.drawable.ic_lr_upright_vertical, "Vertical"),
                Triple("Full", R.drawable.ic_lr_upright_full, "Full"),
                Triple("Guided", R.drawable.ic_lr_upright_guided, "Guided")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uprightModes.forEach { (mode, iconRes, label) ->
                    val selected = uprightMode == mode
                    Surface(
                        color = if (selected) Color(0xFF2C2C2E) else Color(0xFF1A1A1A),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (selected) Color.White else SpectrumInnerBorder),
                        modifier = Modifier
                            .size(54.dp)
                            .clickable { onUprightModeSelected(mode) }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = label,
                                tint = if (selected) Color.White else SpectrumIconNormal,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(label, color = if (selected) Color.White else SpectrumTextSecondary, fontSize = 9.sp)
                        }
                    }
                }
            }

            if (uprightMode.equals("Guided", ignoreCase = true)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onAddGuidedLine,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        Text("+ Add Guide", color = Color.White, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onClearGuidedLines,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        Text("Clear Guides", color = Color(0xFFFF6B6B), fontSize = 12.sp)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Constrain Crop", color = Color.White, fontSize = 13.sp)
                SpectrumSwitch(
                    checked = constrainCrop,
                    onCheckedChange = onConstrainCropToggled
                )
            }

            Text(
                text = "Manual Transforms",
                color = SpectrumTextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
            )

            RampedSlider("Distortion", distortion, -100f, 100f, onValueChangeStart = onTouchStart, onValueChange = onDistortionChanged, onValueChangeEnd = { onTouchEnd("Distortion") })
            RampedSlider("Vertical", vertical, -100f, 100f, onValueChangeStart = onTouchStart, onValueChange = onVerticalChanged, onValueChangeEnd = { onTouchEnd("Vertical") })
            RampedSlider("Horizontal", horizontal, -100f, 100f, onValueChangeStart = onTouchStart, onValueChange = onHorizontalChanged, onValueChangeEnd = { onTouchEnd("Horizontal") })
            RampedSlider("Rotate", rotate, -45f, 45f, onValueChangeStart = onTouchStart, onValueChange = onRotateChanged, onValueChangeEnd = { onTouchEnd("Rotate") })
            RampedSlider("Aspect", aspect, -100f, 100f, onValueChangeStart = onTouchStart, onValueChange = onAspectChanged, onValueChangeEnd = { onTouchEnd("Aspect") })
            RampedSlider("Scale", scale, 50f, 150f, defaultValue = 100f, isBipolar = false, onValueChangeStart = onTouchStart, onValueChange = onScaleChanged, onValueChangeEnd = { onTouchEnd("Scale") })
        }
    }

    if (showCustomRatioDialog) {
        CustomAspectRatioDialog(
            onDismiss = { showCustomRatioDialog = false },
            onConfirm = { custom ->
                onAspectCategorySelected("Ratios")
                onAspectRatioSelected(custom)
                showCustomRatioDialog = false
            }
        )
    }
}

// =============================================================================
// LIGHT ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun LightLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    isHdrModeActive: Boolean,
    hdrLimitEv: Float,
    onHdrToggle: (Boolean) -> Unit,
    onHdrLimitChange: (Float) -> Unit,
    onOpenCurves: () -> Unit,
    viewModel: EditorViewModel
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // Curve Navigation Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                color = SpectrumElevated,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, SpectrumInnerBorder),
                modifier = Modifier.clickable { onOpenCurves() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_curve),
                        contentDescription = "Curve",
                        tint = SpectrumBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Curve", color = SpectrumTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        val exposureTrackBrush = remember {
            Brush.horizontalGradient(listOf(Color(0xFF1A1A1A), Color(0xFFE0E0E0)))
        }
        val contrastTrackBrush = remember {
            Brush.horizontalGradient(listOf(Color(0xFF555555), Color(0xFF1A1A1A), Color(0xFF555555), Color(0xFFE0E0E0), Color(0xFF555555)))
        }
        val highlightsTrackBrush = remember {
            Brush.horizontalGradient(listOf(Color(0xFF606060), Color(0xFFFFFFFF)))
        }
        val shadowsTrackBrush = remember {
            Brush.horizontalGradient(listOf(Color(0xFF0A1118), Color(0xFF909090)))
        }

        RampedSlider(
            label = "Exposure",
            value = recipe.basic.exposure,
            minVal = -5.0f,
            maxVal = 5.0f,
            formatPattern = "%.2f",
            unitSuffix = "EV",
            trackBrush = exposureTrackBrush,
            showEvStops = true,
            onValueChangeStart = { viewModel.onSliderTouchStart() },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(exposure = it)) } },
            onValueChangeEnd = { viewModel.onSliderTouchEnd("Exposure") }
        )

        RampedSlider(
            label = "Contrast",
            value = recipe.basic.contrast,
            minVal = -100f,
            maxVal = 100f,
            trackBrush = contrastTrackBrush,
            onValueChangeStart = { viewModel.onSliderTouchStart() },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(contrast = it)) } },
            onValueChangeEnd = { viewModel.onSliderTouchEnd("Contrast") }
        )

        RampedSlider(
            label = "Highlights",
            value = recipe.basic.highlights,
            minVal = -100f,
            maxVal = 100f,
            trackBrush = highlightsTrackBrush,
            onValueChangeStart = { viewModel.onSliderTouchStart() },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(highlights = it)) } },
            onValueChangeEnd = { viewModel.onSliderTouchEnd("Highlights") }
        )

        RampedSlider(
            label = "Shadows",
            value = recipe.basic.shadows,
            minVal = -100f,
            maxVal = 100f,
            trackBrush = shadowsTrackBrush,
            onValueChangeStart = { viewModel.onSliderTouchStart() },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(shadows = it)) } },
            onValueChangeEnd = { viewModel.onSliderTouchEnd("Shadows") }
        )

        RampedSlider(
            label = "Whites",
            value = recipe.basic.whites,
            minVal = -100f,
            maxVal = 100f,
            trackBrush = highlightsTrackBrush,
            onValueChangeStart = {
                viewModel.onSliderTouchStart()
                viewModel.setAltClippingMode(1)
            },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(whites = it)) } },
            onValueChangeEnd = {
                viewModel.setAltClippingMode(0)
                viewModel.onSliderTouchEnd("Whites")
            }
        )

        RampedSlider(
            label = "Blacks",
            value = recipe.basic.blacks,
            minVal = -100f,
            maxVal = 100f,
            trackBrush = shadowsTrackBrush,
            onValueChangeStart = {
                viewModel.onSliderTouchStart()
                viewModel.setAltClippingMode(2)
            },
            onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(blacks = it)) } },
            onValueChangeEnd = {
                viewModel.setAltClippingMode(0)
                viewModel.onSliderTouchEnd("Blacks")
            }
        )

        Spacer(Modifier.height(8.dp))

        // HDR Mode Card
        Surface(
            color = Color(0xFF1E1E1E),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, if (isHdrModeActive) SpectrumBlue else SpectrumInnerBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = if (isHdrModeActive) SpectrumBlue else Color(0xFF333333),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "HDR",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Edit in HDR Mode", color = SpectrumTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("High dynamic range editing", color = SpectrumTextSecondary, fontSize = 10.sp)
                        }
                    }
                    SpectrumSwitch(
                        checked = isHdrModeActive,
                        onCheckedChange = onHdrToggle
                    )
                }

                if (isHdrModeActive) {
                    Spacer(Modifier.height(8.dp))
                    RampedSlider(
                        label = "HDR Limit",
                        value = hdrLimitEv,
                        minVal = 1.0f,
                        maxVal = 4.0f,
                        defaultValue = 2.3f,
                        isBipolar = false,
                        formatPattern = "%+.2f",
                        unitSuffix = "",
                        onValueChangeStart = { viewModel.onSliderTouchStart() },
                        onValueChange = onHdrLimitChange,
                        onValueChangeEnd = { viewModel.onSliderTouchEnd("HDR Limit") }
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.updateRecipe("Visualize HDR") { it.copy(visualizeHdr = !it.visualizeHdr) }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SpectrumSwitch(
                            checked = recipe.visualizeHdr,
                            onCheckedChange = { vis ->
                                viewModel.updateRecipe("Visualize HDR") { it.copy(visualizeHdr = vis) }
                            }
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Visualize HDR", color = SpectrumTextPrimary, fontSize = 12.5.sp)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.updateRecipe("Preview SDR") { it.copy(previewSdrDisplay = !it.previewSdrDisplay) }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SpectrumSwitch(
                            checked = recipe.previewSdrDisplay,
                            onCheckedChange = { previewSdr ->
                                viewModel.updateRecipe("Preview SDR") { it.copy(previewSdrDisplay = previewSdr) }
                            }
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Preview for SDR display", color = SpectrumTextPrimary, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

// =============================================================================
// COLOR ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun ColorLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    colorSubTab: String,
    onColorSubTabSelected: (String) -> Unit,
    viewModel: EditorViewModel
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // Sub-tabs row (WB, MIXER, GRADING)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("WB" to "White Balance", "MIXER" to "Color Mixer", "GRADING" to "Color Grading").forEach { (key, title) ->
                val selected = colorSubTab == key
                Surface(
                    color = if (selected) Color(0xFF2C2C2E) else Color.Transparent,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.5.dp, if (selected) SpectrumBlue else Color.Transparent),
                    modifier = Modifier.clickable { onColorSubTabSelected(key) }
                ) {
                    Text(
                        text = title,
                        color = if (selected) Color.White else SpectrumTextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = SpectrumGroupDivider)

        when (colorSubTab) {
            "WB" -> {
                val tempTrackBrush = remember {
                    Brush.horizontalGradient(listOf(Color(0xFF2B70E0), Color(0xFFE8E8E8), Color(0xFFFF9800)))
                }
                val tintTrackBrush = remember {
                    Brush.horizontalGradient(listOf(Color(0xFF2EBD59), Color(0xFFE8E8E8), Color(0xFFE040FB)))
                }
                val vibranceSatTrackBrush = remember {
                    Brush.horizontalGradient(listOf(
                        Color(0xFF757575), Color(0xFFE53935), Color(0xFFFF9800),
                        Color(0xFFFFEB3B), Color(0xFF4CAF50), Color(0xFF2196F3), Color(0xFF9C27B0)
                    ))
                }

                val isBw = recipe.presence.saturation <= -99f
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (isBw) SpectrumBlue else SpectrumElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, SpectrumInnerBorder),
                        modifier = Modifier.clickable {
                            val nextSat = if (isBw) 0f else -100f
                            viewModel.updateRecipe(if (isBw) "Exit B&W" else "Enter B&W") {
                                it.copy(
                                    basic = it.basic.copy(saturation = nextSat),
                                    presence = it.presence.copy(saturation = nextSat)
                                ).syncLegacyFields()
                            }
                        }
                    ) {
                        Text(
                            text = if (isBw) "B&W Active" else "B&W",
                            color = if (isBw) Color.White else SpectrumTextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                val isWbSampling by viewModel.isWbSampling.collectAsState()
                WhiteBalancePresetHeaderRow(
                    temperature = recipe.basic.temperature,
                    tint = recipe.basic.tint,
                    isEyedropperActive = isWbSampling,
                    onSelectPreset = { label, temp, tint ->
                        viewModel.setWbSampling(false)
                        viewModel.updateRecipe("WB: $label") {
                            it.copy(basic = it.basic.copy(temperature = temp, tint = tint)).syncLegacyFields()
                        }
                    },
                    onEyedropperNeutral = {
                        viewModel.setWbSampling(!isWbSampling)
                    }
                )

                RampedSlider(
                    label = "Temp",
                    value = recipe.basic.temperature,
                    minVal = 2000f,
                    maxVal = 50000f,
                    defaultValue = 5500f,
                    isBipolar = false,
                    useMiredScale = true,
                    unitSuffix = "K",
                    trackBrush = tempTrackBrush,
                    onValueChangeStart = { viewModel.onSliderTouchStart() },
                    onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(temperature = it)).syncLegacyFields() } },
                    onValueChangeEnd = { viewModel.onSliderTouchEnd("Temp") }
                )

                RampedSlider(
                    label = "Tint",
                    value = recipe.basic.tint,
                    minVal = -150f,
                    maxVal = 150f,
                    trackBrush = tintTrackBrush,
                    onValueChangeStart = { viewModel.onSliderTouchStart() },
                    onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(tint = it)).syncLegacyFields() } },
                    onValueChangeEnd = { viewModel.onSliderTouchEnd("Tint") }
                )

                RampedSlider(
                    label = "Vibrance",
                    value = recipe.presence.vibrance,
                    minVal = -100f,
                    maxVal = 100f,
                    trackBrush = vibranceSatTrackBrush,
                    onValueChangeStart = { viewModel.onSliderTouchStart() },
                    onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(vibrance = it), presence = r.presence.copy(vibrance = it)) } },
                    onValueChangeEnd = { viewModel.onSliderTouchEnd("Vibrance") }
                )

                RampedSlider(
                    label = "Saturation",
                    value = recipe.presence.saturation,
                    minVal = -100f,
                    maxVal = 100f,
                    trackBrush = vibranceSatTrackBrush,
                    onValueChangeStart = { viewModel.onSliderTouchStart() },
                    onValueChange = { viewModel.updateRecipe { r -> r.copy(basic = r.basic.copy(saturation = it), presence = r.presence.copy(saturation = it)) } },
                    onValueChangeEnd = { viewModel.onSliderTouchEnd("Saturation") }
                )
            }

            "MIXER" -> {
                val pointColorVisualize by viewModel.pointColorVisualize.collectAsState()
                val isPointColorSampling by viewModel.isPointColorSampling.collectAsState()
                val isTatActive by viewModel.isTatActive.collectAsState()
                val activeTatTargetName by viewModel.activeTatTargetName.collectAsState()
                val activeTatWeights by viewModel.activeTatWeights.collectAsState()
                HslMixerPanel(
                    hsl = recipe.hsl,
                    onHslChanged = { updated ->
                        viewModel.updateRecipe("Color Mixer") { it.copy(hsl = updated) }
                    },
                    activeTatWeights = activeTatWeights,
                    activeTatTargetName = activeTatTargetName,
                    isMonochrome = recipe.presence.saturation <= -99f,
                    onTouchStart = { viewModel.onSliderTouchStart() },
                    onTouchEnd = { viewModel.onSliderTouchEnd(it) },
                    isTatActive = isTatActive,
                    onToggleTat = { viewModel.toggleTat() },
                    isBlackAndWhite = recipe.isBlackAndWhite,
                    onToggleBlackAndWhite = { viewModel.toggleBlackAndWhite() },
                    grayMixer = recipe.grayMixer,
                    onGrayMixerChanged = { viewModel.updateGrayMixer(it) },
                    pointColor = recipe.pointColor,
                    onPointColorChanged = { viewModel.updatePointColor(it) },
                    pointColorVisualize = pointColorVisualize,
                    onPointColorVisualizeChanged = { viewModel.setPointColorVisualize(it) },
                    isPointColorSampling = isPointColorSampling,
                    onPointColorSamplingChanged = { viewModel.setPointColorSampling(it) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            "GRADING" -> {
                val isTatActive by viewModel.isTatActive.collectAsState()
                ColorGradingWheelWidget(
                    colorGrading = recipe.colorGrading,
                    onColorGradingChanged = { updated ->
                        viewModel.updateRecipe("Color Grading") { it.copy(colorGrading = updated) }
                    },
                    isTatActive = isTatActive,
                    onToggleTat = { viewModel.toggleTat() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// =============================================================================
// CURVES ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun CurvesLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    viewModel: EditorViewModel
) {
    val histogramData by viewModel.histogramData.collectAsState()
    val isTatActive by viewModel.isTatActive.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp)
    ) {
        ToneCurveWidget(
            curves = recipe.curves,
            onCurveChanged = { updated ->
                viewModel.updateRecipe("Tone Curve") { it.copy(curves = updated) }
            },
            histogramData = histogramData,
            isTatActive = isTatActive,
            onToggleTat = { viewModel.toggleTat() },
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
        )
    }
}

// =============================================================================
// BLUR ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun BlurLandscapeAdjustmentPanel(
    blurAmount: Float,
    selectedBokehShape: String,
    onBlurAmountChange: (Float) -> Unit,
    onBokehShapeChange: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Lens Blur",
            color = SpectrumTextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(14.dp)
        )

        RampedSlider(
            label = "Blur Amount",
            value = blurAmount,
            minVal = 0f,
            maxVal = 100f,
            isBipolar = false,
            onValueChange = onBlurAmountChange
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = "Bokeh Shape",
            color = SpectrumTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )

        val shapes = listOf("Circle", "Bubble", "5-Blade", "Ring", "Cat Eye")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            shapes.forEach { shape ->
                val isSelected = selectedBokehShape == shape
                Surface(
                    color = if (isSelected) Color(0xFF2C2C2E) else Color(0xFF1E1E1E),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isSelected) SpectrumBlue else SpectrumInnerBorder),
                    modifier = Modifier.clickable { onBokehShapeChange(shape) }
                ) {
                    Text(
                        text = shape,
                        color = if (isSelected) Color.White else SpectrumTextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

// =============================================================================
// EFFECTS ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun EffectsLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    subTab: String,
    onSubTabChange: (String) -> Unit,
    viewModel: EditorViewModel
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            listOf("Effects", "Vignette", "Grain").forEach { tab ->
                val selected = subTab == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSubTabChange(tab) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tab,
                        color = if (selected) Color.White else SpectrumTextSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(4.dp))
                    if (selected) {
                        Box(modifier = Modifier.width(32.dp).height(2.dp).background(SpectrumBlue))
                    }
                }
            }
        }

        HorizontalDivider(color = SpectrumGroupDivider)

        when (subTab) {
            "Effects" -> {
                RampedSlider("Texture", recipe.presence.texture, -100f, 100f, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(presence = r.presence.copy(texture = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Texture") })
                RampedSlider("Clarity", recipe.presence.clarity, -100f, 100f, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(presence = r.presence.copy(clarity = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Clarity") })
                RampedSlider("Dehaze", recipe.presence.dehaze, -100f, 100f, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(presence = r.presence.copy(dehaze = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Dehaze") })
            }
            "Vignette" -> {
                VignetteStyleDropdownRow(
                    currentStyle = recipe.effects.vignetteStyle,
                    onStyleSelected = { style ->
                        viewModel.updateRecipe("Vignette Style: $style") { r ->
                            r.copy(effects = r.effects.copy(vignetteStyle = style)).syncLegacyFields()
                        }
                    }
                )
                RampedSlider("Amount", recipe.effects.vignetteAmount, -100f, 100f, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(vignetteAmount = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Vignette") })
                RampedSlider("Midpoint", recipe.effects.vignetteMidpoint, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(vignetteMidpoint = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Midpoint") })
                RampedSlider("Feather", recipe.effects.vignetteFeather, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(vignetteFeather = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Feather") })
                RampedSlider("Roundness", recipe.effects.vignetteRoundness, -100f, 100f, defaultValue = 0f, isBipolar = true, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(vignetteRoundness = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Vignette Roundness") })
                RampedSlider("Highlights", recipe.effects.vignetteHighlights, 0f, 100f, defaultValue = 0f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(vignetteHighlights = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Vignette Highlights") })
            }
            "Grain" -> {
                RampedSlider("Amount", recipe.effects.grainAmount, 0f, 100f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(grainAmount = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Grain") })
                RampedSlider("Size", recipe.effects.grainSize, 0f, 100f, defaultValue = 25f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(grainSize = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Grain Size") })
                RampedSlider("Roughness", recipe.effects.grainRoughness, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(effects = r.effects.copy(grainRoughness = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Grain Roughness") })
            }
        }
    }
}

// =============================================================================
// DETAIL ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun DetailLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    subTab: String,
    onSubTabChange: (String) -> Unit,
    viewModel: EditorViewModel
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            listOf("Sharpening", "Noise", "Color Noise").forEach { tab ->
                val selected = subTab == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSubTabChange(tab) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tab,
                        color = if (selected) Color.White else SpectrumTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(4.dp))
                    if (selected) {
                        Box(modifier = Modifier.width(36.dp).height(2.dp).background(SpectrumBlue))
                    }
                }
            }
        }

        HorizontalDivider(color = SpectrumGroupDivider)

        when (subTab) {
            "Sharpening" -> {
                RampedSlider("Sharpening", recipe.detail.sharpening, 0f, 150f, defaultValue = 40f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart(); viewModel.setAltClippingMode(4) }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpening = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.setAltClippingMode(0); viewModel.onSliderTouchEnd("Sharpening") })
                RampedSlider("Radius", recipe.detail.sharpenRadius, 0.5f, 3.0f, defaultValue = 1.0f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart(); viewModel.setAltClippingMode(5) }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenRadius = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.setAltClippingMode(0); viewModel.onSliderTouchEnd("Radius") })
                RampedSlider("Detail", recipe.detail.sharpenDetail, 0f, 100f, defaultValue = 25f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart(); viewModel.setAltClippingMode(6) }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenDetail = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.setAltClippingMode(0); viewModel.onSliderTouchEnd("Detail") })
                RampedSlider("Masking", recipe.detail.sharpenMasking, 0f, 100f, defaultValue = 0f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart(); viewModel.setAltClippingMode(3) }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(sharpenMasking = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.setAltClippingMode(0); viewModel.onSliderTouchEnd("Masking") })
            }
            "Noise" -> {
                RampedSlider("Noise Reduction", recipe.detail.luminanceNoise, 0f, 100f, defaultValue = 0f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceNoise = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Reduction") })
                RampedSlider("Detail", recipe.detail.luminanceDetail, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceDetail = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Detail") })
                RampedSlider("Contrast", recipe.detail.luminanceContrast, 0f, 100f, defaultValue = 0f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(luminanceContrast = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Noise Contrast") })
                val isAiDenoiseProcessing by viewModel.isAiDenoiseProcessing.collectAsState()
                AiDenoiseControlCard(
                    isProcessing = isAiDenoiseProcessing,
                    canRestore = viewModel.canUndoGenerativeEdit(),
                    onApplyDenoise = { strength -> viewModel.applyAiDenoise(strength) },
                    onRestoreOriginal = { viewModel.undoLastGenerativeEdit() },
                    onTouchStart = { viewModel.onSliderTouchStart() },
                    onTouchEnd = { label -> viewModel.onSliderTouchEnd(label) }
                )
            }
            "Color Noise" -> {
                RampedSlider("Color Noise Reduction", recipe.detail.colorNoise, 0f, 100f, defaultValue = 25f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorNoise = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise") })
                RampedSlider("Detail", recipe.detail.colorDetail, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorDetail = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise Detail") })
                RampedSlider("Smoothness", recipe.detail.colorSmoothness, 0f, 100f, defaultValue = 50f, isBipolar = false, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { viewModel.updateRecipe { r -> r.copy(detail = r.detail.copy(colorSmoothness = it)).syncLegacyFields() } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Color Noise Smoothness") })
            }
        }
    }
}

// =============================================================================
// OPTICS ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun OpticsLandscapeAdjustmentPanel(
    recipe: EditRecipe,
    removeCa: Boolean,
    enableLensCorrections: Boolean,
    onRemoveCaChange: (Boolean) -> Unit,
    onEnableLensCorrectionsChange: (Boolean) -> Unit,
    viewModel: EditorViewModel
) {
    val photoExif by viewModel.photoExif.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Remove Chromatic Aberration", color = Color.White, fontSize = 13.sp)
            SpectrumSwitch(
                checked = removeCa,
                onCheckedChange = onRemoveCaChange
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Enable Lens Profile Corrections", color = Color.White, fontSize = 13.sp)
                val matchedProfile = com.cleanlr.engine.OpticsProfileDatabase.matchProfile(
                    cameraModel = photoExif?.cameraModel,
                    lensMake = recipe.optics.lensMake.ifBlank { photoExif?.cameraModel },
                    lensModel = photoExif?.lensModel?.ifBlank { null } ?: recipe.optics.lensModel,
                    focalLengthStr = photoExif?.focalLength
                )
                if (enableLensCorrections) {
                    Text(matchedProfile.displayName, color = SpectrumBlue, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            SpectrumSwitch(
                checked = enableLensCorrections,
                onCheckedChange = onEnableLensCorrectionsChange
            )
        }

        if (enableLensCorrections) {
            val matchedProfile = com.cleanlr.engine.OpticsProfileDatabase.matchProfile(
                cameraModel = photoExif?.cameraModel,
                lensMake = if (recipe.optics.lensModel != "Default Lens Profile") recipe.optics.lensMake else photoExif?.cameraModel,
                lensModel = if (recipe.optics.lensModel != "Default Lens Profile") recipe.optics.lensModel else (photoExif?.lensModel?.ifBlank { null } ?: recipe.optics.lensModel),
                focalLengthStr = photoExif?.focalLength
            )
            OpticsLensProfilePickerRow(
                lensMake = recipe.optics.lensMake,
                lensModel = recipe.optics.lensModel,
                matchedDisplayName = matchedProfile.displayName,
                onSelectProfile = { make, model ->
                    viewModel.updateRecipe("Select Lens Profile") {
                        it.copy(optics = it.optics.copy(enableLensCorrections = true, lensMake = make, lensModel = model))
                    }
                }
            )
        }

        RampedSlider("Distortion", recipe.optics.distortion, -100f, 100f, defaultValue = 0f, isBipolar = true, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { d -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(distortion = d)) } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Optics Distortion") })
        RampedSlider("Lens Vignette", recipe.optics.vignetteAmount, -100f, 100f, defaultValue = 0f, isBipolar = true, onValueChangeStart = { viewModel.onSliderTouchStart() }, onValueChange = { v -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(vignetteAmount = v)) } }, onValueChangeEnd = { viewModel.onSliderTouchEnd("Optics Vignette") })
        OpticsDefringeSection(
            optics = recipe.optics,
            onDefringePurpleChange = { p -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(defringePurpleAmount = p)) } },
            onPurpleHueMinChange = { v -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(purpleHueMin = v)) } },
            onPurpleHueMaxChange = { v -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(purpleHueMax = v)) } },
            onDefringeGreenChange = { g -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(defringeGreenAmount = g)) } },
            onGreenHueMinChange = { v -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(greenHueMin = v)) } },
            onGreenHueMaxChange = { v -> viewModel.updateRecipe { it.copy(optics = it.optics.copy(greenHueMax = v)) } },
            onTouchStart = { viewModel.onSliderTouchStart() },
            onTouchEnd = { label -> viewModel.onSliderTouchEnd(label) }
        )
    }
}

// =============================================================================
// PROFILES ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun ProfilesLandscapeAdjustmentPanel(
    sourceBitmap: Bitmap? = null,
    selectedGroup: String,
    selectedProfile: String,
    onGroupSelected: (String) -> Unit,
    onProfileSelected: (String) -> Unit,
    profileAmount: Float = 100f,
    onProfileAmountChange: (Float) -> Unit = {},
    onProfileAmountStart: () -> Unit = {},
    onProfileAmountEnd: () -> Unit = {},
    favoriteProfileIds: Set<String> = emptySet(),
    onToggleFavorite: ((String) -> Unit)? = null,
    customProfiles: List<com.cleanlr.profile.ProfileItem> = emptyList(),
    onImportXmpProfile: (() -> Unit)? = null
) {
    val view = LocalView.current
    var showGroupMenu by remember { mutableStateOf(false) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var isBrowseOpen by remember { mutableStateOf(false) }
    val groups = remember(customProfiles) { ProfileManager.getDisplayGroups(customProfiles) }
    val basicGroupList = remember { ProfileManager.getProfilesByGroup("Basic") }
    val isBasicSelected = remember(selectedProfile, basicGroupList) {
        basicGroupList.any { it.name.equals(selectedProfile, ignoreCase = true) }
    }
    val baseThumb = remember(sourceBitmap) {
        sourceBitmap?.let { bmp ->
            val maxDim = 200
            val scale = (maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1)).coerceAtMost(1f)
            val tw = (bmp.width * scale).toInt().coerceAtLeast(32)
            val th = (bmp.height * scale).toInt().coerceAtLeast(32)
            Bitmap.createScaledBitmap(bmp, tw, th, true)
        }
    }
    DisposableEffect(baseThumb, sourceBitmap) {
        onDispose {
            if (baseThumb != null && baseThumb !== sourceBitmap && !baseThumb.isRecycled) {
                baseThumb.recycle()
            }
        }
    }
    val activeList = remember(isBrowseOpen, selectedGroup, groups, customProfiles, favoriteProfileIds) {
        if (isBrowseOpen) {
            groups.flatMap { ProfileManager.getProfilesByGroup(it, customProfiles, favoriteProfileIds) }
                .distinctBy { it.id }
        } else {
            ProfileManager.getProfilesByGroup(selectedGroup, customProfiles, favoriteProfileIds)
        }
    }
    var previewMap by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    LaunchedEffect(baseThumb, activeList) {
        val thumb = baseThumb ?: return@LaunchedEffect
        val inProgress = mutableMapOf<String, Bitmap>()
        val rendered = try {
            withContext(Dispatchers.Default) {
                for (prof in activeList) {
                    if (!isActive) {
                        throw kotlinx.coroutines.CancellationException()
                    }
                    inProgress[prof.id] = ProfilePreviewEngine.renderThumbnail(thumb, prof)
                }
                inProgress.toMap()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            inProgress.values.forEach { bmp ->
                if (bmp !== thumb && bmp !== sourceBitmap && !bmp.isRecycled) bmp.recycle()
            }
            throw ce
        }
        val oldMap = previewMap
        previewMap = rendered
        oldMap.values.forEach { oldBmp ->
            if (oldBmp !== thumb && !oldBmp.isRecycled) oldBmp.recycle()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            previewMap.values.forEach { bmp ->
                if (bmp !== baseThumb && bmp !== sourceBitmap && !bmp.isRecycled) bmp.recycle()
            }
            previewMap = emptyMap()
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Authentic Lightroom Profiles Header Row (matches Portrait AuthenticProfilesPanel)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showGroupMenu = true }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isBrowseOpen) "Browse Profiles" else selectedGroup,
                        color = SpectrumTextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                        contentDescription = "Choose profile group",
                        tint = SpectrumTextPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                }
                DropdownMenu(
                    expanded = showGroupMenu,
                    onDismissRequest = { showGroupMenu = false },
                    modifier = Modifier.spectrumMenuSurface()
                ) {
                    groups.forEach { group ->
                        DropdownMenuItem(
                            text = {
                                val label = if (group == "Favorites") "Favorites (${favoriteProfileIds.size})" else group
                                Text(
                                    text = label,
                                    color = if (group == selectedGroup) SpectrumBlue else SpectrumTextPrimary,
                                    fontSize = 13.sp
                                )
                            },
                            leadingIcon = if (group == "Favorites") {
                                {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_star_filled),
                                        contentDescription = null,
                                        tint = Color(0xFFFFD54F),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                isBrowseOpen = false
                                onGroupSelected(group)
                                showGroupMenu = false
                            }
                        )
                    }
                    if (onImportXmpProfile != null) {
                        HorizontalDivider(color = SpectrumBorder)
                        DropdownMenuItem(
                            text = { Text("Import Profiles...", color = SpectrumBlue, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_import_add),
                                    contentDescription = null,
                                    tint = SpectrumBlue,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            onClick = {
                                showGroupMenu = false
                                onImportXmpProfile()
                            }
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    color = if (isBrowseOpen) SpectrumBlue.copy(alpha = 0.20f) else SpectrumElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.8.dp, if (isBrowseOpen) SpectrumBlue else SpectrumBorder),
                    modifier = Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        isBrowseOpen = !isBrowseOpen
                    }
                ) {
                    Text(
                        text = if (isBrowseOpen) "Done" else "Browse",
                        color = if (isBrowseOpen) SpectrumBlue else SpectrumTextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                Box {
                    IconButton(onClick = { showOptionsMenu = true }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_more_vert),
                            contentDescription = "Profile options",
                            tint = SpectrumTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showOptionsMenu,
                        onDismissRequest = { showOptionsMenu = false },
                        modifier = Modifier.spectrumMenuSurface()
                    ) {
                        DropdownMenuItem(
                            text = { Text("Favorites (${favoriteProfileIds.size})", color = SpectrumTextPrimary, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                    contentDescription = null,
                                    tint = Color(0xFFFFD54F),
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                isBrowseOpen = false
                                onGroupSelected("Favorites")
                            }
                        )
                        if (onImportXmpProfile != null) {
                            DropdownMenuItem(
                                text = { Text("Import .XMP Profile", color = SpectrumBlue, fontSize = 13.sp) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_import_add),
                                        contentDescription = null,
                                        tint = SpectrumBlue,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    onImportXmpProfile()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Reset to Adobe Color", color = SpectrumTextPrimary, fontSize = 13.sp) },
                            onClick = {
                                showOptionsMenu = false
                                onProfileSelected("Adobe Color")
                            }
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = SpectrumGroupDivider)

        // Hide Amount slider on Basic profiles (matches Adobe Lightroom Mobile)
        if (!isBasicSelected) {
            RampedSlider(
                label = "Amount",
                value = profileAmount,
                minVal = 0f,
                maxVal = 200f,
                defaultValue = 100f,
                isBipolar = false,
                unitSuffix = "",
                formatPattern = "%.0f",
                onValueChangeStart = onProfileAmountStart,
                onValueChange = onProfileAmountChange,
                onValueChangeEnd = onProfileAmountEnd
            )
        }

        if (isBrowseOpen) {
            val expandedGroups = remember { mutableStateMapOf<String, Boolean>().apply { put(selectedGroup, true) } }
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                groups.forEach { grp ->
                    val grpProfiles = ProfileManager.getProfilesByGroup(grp, customProfiles, favoriteProfileIds)
                    val isExpanded = expandedGroups[grp] ?: (grp == selectedGroup)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { expandedGroups[grp] = !isExpanded }
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = grp,
                            color = if (grp == selectedGroup) SpectrumBlue else SpectrumTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${grpProfiles.size}",
                            color = SpectrumTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (isExpanded && grpProfiles.isNotEmpty()) {
                        grpProfiles.chunked(2).forEachIndexed { rowIdx, rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowItems.forEach { profItem ->
                                    LandscapeProfileThumbnailCard(
                                        name = profItem.name,
                                        thumb = previewMap[profItem.id] ?: baseThumb,
                                        selected = selectedProfile.equals(profItem.name, ignoreCase = true),
                                        favorite = profItem.id in favoriteProfileIds,
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            onGroupSelected(grp)
                                            onProfileSelected(profItem.name)
                                        },
                                        onToggleFavorite = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            onToggleFavorite?.invoke(profItem.id)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowItems.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                            if (rowIdx == 0 && grp == "Favorites" && grpProfiles.size > 2) {
                                HorizontalDivider(color = SpectrumGroupDivider, thickness = 1.dp)
                            }
                        }
                        HorizontalDivider(color = SpectrumGroupDivider, thickness = 1.dp)
                    }
                }
            }
        } else {
            val profiles = remember(selectedGroup, customProfiles, favoriteProfileIds) {
                ProfileManager.getProfilesByGroup(selectedGroup, customProfiles, favoriteProfileIds)
            }
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (profiles.isEmpty()) {
                    Text(
                        text = if (selectedGroup == "Favorites") "Tap ★ on any profile to favorite" else "No profiles in $selectedGroup",
                        color = SpectrumTextSecondary,
                        fontSize = 12.sp
                    )
                } else {
                    profiles.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { profItem ->
                                LandscapeProfileThumbnailCard(
                                    name = profItem.name,
                                    thumb = previewMap[profItem.id] ?: baseThumb,
                                    selected = selectedProfile.equals(profItem.name, ignoreCase = true),
                                    favorite = profItem.id in favoriteProfileIds,
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onProfileSelected(profItem.name)
                                    },
                                    onToggleFavorite = {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onToggleFavorite?.invoke(profItem.id)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LandscapeProfileThumbnailCard(
    name: String,
    thumb: Bitmap?,
    selected: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SpectrumElevated,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.8.dp,
            color = if (selected) SpectrumBlue else SpectrumInnerBorder
        ),
        modifier = modifier
            .height(82.dp)
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(20.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (favorite) SpectrumBlue else Color(0x88000000))
                    .clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_star_filled),
                    contentDescription = if (favorite) "Remove favorite" else "Favorite",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(if (selected) SpectrumBlue else Color(0xBF0B0B0D))
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text(
                    text = name,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// =============================================================================
// PRESETS ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun PresetsLandscapeAdjustmentPanel(
    allPresets: List<Preset>,
    activePreset: Preset?,
    presetAmount: Float,
    onSelectPreset: (Preset) -> Unit,
    onPresetAmountChange: (Float) -> Unit,
    hiddenGroups: Set<String> = emptySet(),
    onImportArchiveOrFile: (() -> Unit)? = null
) {
    val visiblePresets = remember(allPresets, hiddenGroups) {
        if (hiddenGroups.isEmpty()) allPresets
        else allPresets.filter { p -> hiddenGroups.none { it.equals(p.group, ignoreCase = true) } }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
    ) {
        if (activePreset != null) {
            Text(
                text = "Preset: ${activePreset.name}",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            RampedSlider(
                label = "Amount",
                value = presetAmount,
                minVal = 0f,
                maxVal = 200f,
                defaultValue = 100f,
                isBipolar = false,
                onValueChange = onPresetAmountChange
            )
            Spacer(Modifier.height(14.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AVAILABLE PRESETS",
                color = SpectrumTextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            if (onImportArchiveOrFile != null) {
                Text(
                    text = "+ Import .ZIP/.DNG/.XMP",
                    color = SpectrumBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onImportArchiveOrFile() }
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        if (visiblePresets.isEmpty()) {
            Text("No presets found", color = SpectrumTextSecondary, fontSize = 12.sp)
        } else {
            for (preset in visiblePresets) {
                val isSelected = activePreset?.id == preset.id
                val isAdaptive = preset.group.startsWith("Adaptive:", ignoreCase = true)
                Surface(
                    color = if (isSelected) SpectrumBlue.copy(alpha = 0.2f) else Color(0xFF1E1E1E),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isSelected) SpectrumBlue else SpectrumInnerBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { onSelectPreset(preset) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = preset.name,
                            color = if (isSelected) SpectrumBlue else Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (isAdaptive) {
                            Spacer(Modifier.width(6.dp))
                            AdaptivePresetBadge()
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// REMOVE ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun RemoveLandscapeAdjustmentPanel(
    brushSize: Float,
    onBrushSizeChange: (Float) -> Unit,
    onApplyRemove: () -> Unit = {},
    detectObjects: Boolean = false,
    onDetectObjectsChange: (Boolean) -> Unit = {},
    generativeAi: Boolean = true,
    onGenerativeAiChange: (Boolean) -> Unit = {},
    isProcessing: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Button(
            onClick = onApplyRemove,
            enabled = !isProcessing,
            colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_generative_remove),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(if (isProcessing) "Removing…" else "Remove", color = Color.White, fontWeight = FontWeight.Bold)
        }

        RampedSlider(
            label = "Size",
            value = brushSize,
            minVal = 1f,
            maxVal = 100f,
            isBipolar = false,
            onValueChange = onBrushSizeChange
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Detect objects", color = SpectrumTextPrimary, fontSize = 13.sp)
            SpectrumSwitch(
                checked = detectObjects,
                onCheckedChange = onDetectObjectsChange
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Generative AI", color = SpectrumTextPrimary, fontSize = 13.sp)
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_lr_context_help),
                    contentDescription = null,
                    tint = SpectrumTextSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
            SpectrumSwitch(
                checked = generativeAi,
                onCheckedChange = onGenerativeAiChange
            )
        }
    }
}

// =============================================================================
// ACTIONS ADJUSTMENT PANEL (Column 2A)
// =============================================================================
@Composable
internal fun ActionsLandscapeAdjustmentPanel(
    onAutoTone: () -> Unit,
    onQuickAction: (String) -> Unit,
    onAnimateReplay: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
    ) {
        Surface(
            color = SpectrumElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(0.5.dp, SpectrumBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Auto Tone & Color", color = SpectrumTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("AI exposure & dynamic range adjustment", color = SpectrumTextSecondary, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onAutoTone,
                    colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = "QUICK ACTIONS",
            color = Color(0xFF888888),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(vertical = 4.dp)
        )

        val quickActions = listOf(
            "Enhance Details" to R.drawable.ic_lr_slider_clarity,
            "Select Subject" to R.drawable.ic_lr_mask_subject,
            "Select Sky" to R.drawable.ic_lr_mask_sky,
            "Select Background" to R.drawable.ic_lr_mask_background,
            "Portrait" to R.drawable.ic_lr_mask_people,
            "Skin Smooth" to R.drawable.ic_lr_mask_brush,
            "Eyes" to R.drawable.ic_lr_mask_radial_gradient,
            "Teeth" to R.drawable.ic_lr_auto
        )

        quickActions.forEach { (label, iconRes) ->
            Surface(
                color = Color(0xFF262626),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.5.dp, Color(0xFF242424)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onQuickAction(label) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(iconRes), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = Color.White, fontSize = 12.sp)
                }
            }
        }

        Surface(
            color = Color(0xFF262626),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(0.5.dp, Color(0xFF242424)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .clickable { onAnimateReplay() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painter = painterResource(R.drawable.ic_lr_edit_replay_video), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Edit Replay MP4", color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

