package com.cleanlr.ui.editor

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.model.EditRecipe
import com.cleanlr.profile.ProfileItem
import com.cleanlr.profile.ProfileManager
import com.cleanlr.ui.components.*
import com.cleanlr.ui.components.CurveChannel
import com.cleanlr.ui.components.RampedSlider
import com.cleanlr.ui.theme.SpectrumBlue
import com.cleanlr.ui.theme.*
import com.cleanlr.ui.theme.SpectrumSliderLabel
import com.cleanlr.ui.theme.spectrum_surface_dark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// =============================================================================
// 1. AUTHENTIC ADOBE LIGHTROOM v11.8.15 UNDO / REDO POPUP MENU (res/ixC.xml)
// =============================================================================

@Composable
fun AuthenticUndoRedoPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    resetLabel: String,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReset: () -> Unit,
    onOpenVersions: () -> Unit,
    historySteps: List<String> = emptyList(),
    onRestoreHistoryStep: ((Int) -> Unit)? = null
) {
    val view = LocalView.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .width(210.dp)
            .spectrumMenuSurface()
    ) {
        // Row 1: Side-by-side [ Undo ] | [ Redo ] (exact layout from undo_redo_menu res/ixC.xml)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp, 36.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (canUndo) LrControlBg else Color(0xFF17171A))
                    .border(0.75.dp, if (canUndo) LrHairlineBorder else Color(0xFF26262A), RoundedCornerShape(7.dp))
                    .clickable(enabled = canUndo) {
                        SpectrumHaptics.tap(view)
                        onUndo()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_undo),
                    contentDescription = "Undo",
                    tint = if (canUndo) Color.White else Color(0xFF55555C),
                    modifier = Modifier.size(20.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(72.dp, 36.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (canRedo) LrControlBg else Color(0xFF17171A))
                    .border(0.75.dp, if (canRedo) LrHairlineBorder else Color(0xFF26262A), RoundedCornerShape(7.dp))
                    .clickable(enabled = canRedo) {
                        SpectrumHaptics.tap(view)
                        onRedo()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_redo),
                    contentDescription = "Redo",
                    tint = if (canRedo) Color.White else Color(0xFF55555C),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        HorizontalDivider(color = Color(0xFF3A3A3E), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 2.dp))

        // Row 2: Reset (context-aware: Reset / Reset Crop / Reset Masking / Reset Lens Blur)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onDismiss()
                    onReset()
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_reset_all),
                contentDescription = resetLabel,
                tint = Color(0xFFE3E3E3),
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = resetLabel,
                color = Color(0xFFE3E3E3),
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1
            )
        }

        // Row 3: Versions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onDismiss()
                    onOpenVersions()
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_versions),
                contentDescription = "Versions",
                tint = Color(0xFFE3E3E3),
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = "Versions",
                color = Color(0xFFE3E3E3),
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1
            )
        }

        // Row 4+: Interactive Clickable Edit History Steps
        if (historySteps.isNotEmpty() && onRestoreHistoryStep != null) {
            HorizontalDivider(color = Color(0xFF3A3A3E), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 4.dp))
            Text(
                text = "HISTORY",
                color = Color(0xFF8A8A90),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                historySteps.asReversed().forEachIndexed { revIdx, desc ->
                    val realIdx = historySteps.lastIndex - revIdx
                    val isLatest = realIdx == historySteps.lastIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isLatest) SpectrumAccentContainer else Color.Transparent)
                            .clickable {
                                SpectrumHaptics.tap(view)
                                onRestoreHistoryStep(realIdx)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = desc,
                            color = if (isLatest) Color.White else Color(0xFFD6D6DA),
                            fontSize = 12.sp,
                            fontWeight = if (isLatest) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        ModifiedAccentDot(visible = isLatest, size = 5.5.dp)
                    }
                }
            }
        }
    }
}

// =============================================================================
// 2. AUTHENTIC ADOBE LIGHTROOM v11.8.15 LENS BLUR PANEL
//    (Reference Screenshots 083626, 200919, 200924 — ZERO Model Selector / AI Engine buttons!)
// =============================================================================

data class BlurUiState(
    val isFocusRangeMode: Boolean = false,
    val isVisualizeDepth: Boolean = false,
    val isRefineActive: Boolean = false,
    val isRefineFocus: Boolean = true,
    val refineBrushSize: Float = 24f,
    val refineBrushFeather: Float = 50f,
    val refineBrushFlow: Float = 80f,
    val refineBrushDepth: Float = 0.85f,
    val isRefineAutoMask: Boolean = false
)

@Composable
fun EditorBlurSection(
    recipe: com.cleanlr.model.EditRecipe,
    viewModel: com.cleanlr.ui.editor.EditorViewModel,
    blurUi: BlurUiState,
    onBlurUiChange: (BlurUiState) -> Unit,
    depthHistogramBins: FloatArray?
) {
    AuthenticLensBlurPanel(
        blurAmount = recipe.blur.amount,
        onBlurAmountChange = { amt ->
            viewModel.updateRecipe { it.copy(blur = it.blur.copy(amount = amt)) }
        },
        focalRangeStart = recipe.blur.focalRangeStart,
        focalRangeEnd = recipe.blur.focalRangeEnd,
        onFocalRangeChange = { s, e ->
            viewModel.updateRecipe {
                it.copy(blur = it.blur.copy(focalRangeStart = s, focalRangeEnd = e))
            }
        },
        selectedBokehShape = recipe.blur.bokehShape,
        onBokehShapeSelected = { shape ->
            viewModel.updateRecipe { it.copy(blur = it.blur.copy(bokehShape = shape)) }
        },
        isVisualizeDepthActive = blurUi.isVisualizeDepth,
        onToggleVisualizeDepth = { onBlurUiChange(blurUi.copy(isVisualizeDepth = !blurUi.isVisualizeDepth)) },
        isFocusRangeSubMode = blurUi.isFocusRangeMode,
        onFocusRangeSubModeChange = { onBlurUiChange(blurUi.copy(isFocusRangeMode = it)) },
        bokehBoost = recipe.blur.boost,
        onBokehBoostChange = { boostVal ->
            viewModel.updateRecipe { it.copy(blur = it.blur.copy(boost = boostVal)) }
        },
        focusMode = recipe.blur.focusMode,
        onFocusModeChange = { mode ->
            viewModel.updateRecipe("Blur Focus Mode") { it.copy(blur = it.blur.copy(focusMode = mode)) }
        },
        depthHistogramBins = depthHistogramBins,
        isBlurRefineActive = blurUi.isRefineActive,
        onBlurRefineActiveChange = { onBlurUiChange(blurUi.copy(isRefineActive = it)) },
        isBlurRefineFocus = blurUi.isRefineFocus,
        onBlurRefineFocusChange = { onBlurUiChange(blurUi.copy(isRefineFocus = it)) },
        refineBrushSize = blurUi.refineBrushSize,
        onRefineBrushSizeChange = { onBlurUiChange(blurUi.copy(refineBrushSize = it)) },
        refineBrushFeather = blurUi.refineBrushFeather,
        onRefineBrushFeatherChange = { onBlurUiChange(blurUi.copy(refineBrushFeather = it)) },
        refineBrushFlow = blurUi.refineBrushFlow,
        onRefineBrushFlowChange = { onBlurUiChange(blurUi.copy(refineBrushFlow = it)) },
        refineBrushDepth = blurUi.refineBrushDepth,
        onRefineBrushDepthChange = { onBlurUiChange(blurUi.copy(refineBrushDepth = it)) },
        isBlurAutoMask = blurUi.isRefineAutoMask,
        onBlurAutoMaskChange = { onBlurUiChange(blurUi.copy(isRefineAutoMask = it)) },
        onResetDepthRefinements = { viewModel.clearDepthRefinements() }
    )
}

@Composable
fun AuthenticLensBlurPanel(
    blurAmount: Float,
    onBlurAmountChange: (Float) -> Unit,
    focalRangeStart: Float,
    focalRangeEnd: Float,
    onFocalRangeChange: (Float, Float) -> Unit,
    selectedBokehShape: String,
    onBokehShapeSelected: (String) -> Unit,
    isVisualizeDepthActive: Boolean,
    onToggleVisualizeDepth: () -> Unit,
    isFocusRangeSubMode: Boolean,
    onFocusRangeSubModeChange: (Boolean) -> Unit,
    bokehBoost: Float = 0f,
    onBokehBoostChange: ((Float) -> Unit)? = null,
    focusMode: String = "Subject",
    onFocusModeChange: ((String) -> Unit)? = null,
    depthHistogramBins: FloatArray? = null,
    isBlurRefineActive: Boolean = false,
    onBlurRefineActiveChange: ((Boolean) -> Unit)? = null,
    isBlurRefineFocus: Boolean = true,
    onBlurRefineFocusChange: ((Boolean) -> Unit)? = null,
    refineBrushSize: Float = 24f,
    onRefineBrushSizeChange: ((Float) -> Unit)? = null,
    refineBrushFeather: Float = 50f,
    onRefineBrushFeatherChange: ((Float) -> Unit)? = null,
    refineBrushFlow: Float = 80f,
    onRefineBrushFlowChange: ((Float) -> Unit)? = null,
    refineBrushDepth: Float = 0.0f,
    onRefineBrushDepthChange: ((Float) -> Unit)? = null,
    isBlurAutoMask: Boolean = false,
    onBlurAutoMaskChange: ((Boolean) -> Unit)? = null,
    onResetDepthRefinements: (() -> Unit)? = null
) {
    val view = LocalView.current
    var tempStart by remember(focalRangeStart, isFocusRangeSubMode) { mutableFloatStateOf(focalRangeStart) }
    var tempEnd by remember(focalRangeEnd, isFocusRangeSubMode) { mutableFloatStateOf(focalRangeEnd) }

    if (isFocusRangeSubMode) {
        // ─── FOCUS RANGE SUB-PANEL (Exact Match to Screenshot 200919!) ───
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 236.dp)
                .background(spectrum_surface_dark)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Header: "Focus range" + Visualize Depth icon right-aligned
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Focus range",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleVisualizeDepth()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isVisualizeDepthActive) R.drawable.ic_lr_mask_overlay_on else R.drawable.ic_lr_mask_overlay_off
                            ),
                            contentDescription = "Visualize depth",
                            tint = if (isVisualizeDepthActive) SpectrumBlue else Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                // Focus mode row: "Focus" + [Subject] [Point]
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Focus",
                        color = SpectrumSliderLabel,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    )
                    listOf(
                        "Subject" to R.drawable.ic_lr_focus_subject,
                        "Point" to R.drawable.ic_lr_focus_point
                    ).forEach { (mode, iconRes) ->
                        val active = focusMode == mode
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF222224))
                                .border(
                                    width = if (active) 1.5.dp else 1.dp,
                                    color = if (active) SpectrumBlue else Color(0xFF424246),
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onFocusModeChange?.invoke(mode)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = "$mode focus",
                                tint = if (active) Color.White else Color(0xFFA2A2A2),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    if (focusMode == "Point") {
                        Text(
                            text = "Tap subject on photo",
                            color = SpectrumBlue,
                            fontSize = 11.sp
                        )
                    }
                }

                // Depth Histogram Range Slider ("Near" ... "Far")
                DepthHistogramRangeBar(
                    rangeStart = tempStart,
                    rangeEnd = tempEnd,
                    onRangeChange = { s, e ->
                        tempStart = s
                        tempEnd = e
                        onFocalRangeChange(s, e)
                    },
                    realBins = depthHistogramBins
                )
            }

            // Footer: [×] left + [Apply] blue pill right (Screenshot 200919)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onFocusRangeSubModeChange(false)
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_close),
                        contentDescription = "Cancel focus range",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Surface(
                    color = spectrum_400_blue,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onFocalRangeChange(tempStart, tempEnd)
                        onFocusRangeSubModeChange(false)
                    }
                ) {
                    Text(
                        text = "Apply",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp)
                    )
                }
            }
        }
        return
    }

    // ─── MAIN LENS BLUR PANEL (Exact Match to Screenshots 083626 & 200924) ───
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(spectrum_surface_dark)
            .padding(top = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Row 1: Blur amount slider (exact Lightroom "+ 21" / "+ 57" white track + 20dp hollow thumb)
        RampedSlider(
            label = "Blur amount",
            value = blurAmount,
            minVal = 0f,
            maxVal = 100f,
            defaultValue = 0f,
            isBipolar = false,
            formatPattern = "+ %.0f",
            onValueChange = onBlurAmountChange
        )

        if (onBokehBoostChange != null) {
            RampedSlider(
                label = "Boost",
                value = bokehBoost,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = false,
                formatPattern = "%.0f",
                onValueChange = onBokehBoostChange
            )
        }

        // Row 2: 6 Distinct Bokeh Shape Cards | Vertical Divider | Focus Button
        val bokehShapes = listOf("Circle", "Bubble", "5-blade", "7-blade", "9-blade", "Ring", "Oval", "Cat eye")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                bokehShapes.forEach { shapeName ->
                    val isSelected = selectedBokehShape.equals(shapeName, ignoreCase = true)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onBokehShapeSelected(shapeName)
                        }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) Color(0xFF222225) else Color(0xFF161618))
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) SpectrumBlue else Color(0xFF2E2E32),
                                    shape = RoundedCornerShape(8.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            BokehShapeGlyph(
                                shapeName = shapeName,
                                isSelected = isSelected,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = shapeName,
                            color = if (isSelected) Color.White else Color(0xFFA2A2A2),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }

            // Vertical divider between Bokeh Shapes and Focus button (exact match to Screenshot 083626)
            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 16.dp)
                    .width(1.dp)
                    .height(44.dp)
                    .background(Color(0xFF393939))
            )

            // Focus Range button (exact match to Screenshot 083626 & 200924)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onFocusRangeSubModeChange(true)
                }
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF262629))
                        .border(1.dp, Color(0xFF38383C), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_focus_subject),
                        contentDescription = "Focus",
                        tint = Color(0xFFE3E3E3),
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "Focus",
                    color = Color(0xFFE3E3E3),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal
                )
            }

            if (onBlurRefineActiveChange != null) {
                Spacer(Modifier.width(10.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onBlurRefineActiveChange(!isBlurRefineActive)
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isBlurRefineActive) Color(0xFF1E3A5F) else Color(0xFF262629))
                            .border(
                                width = if (isBlurRefineActive) 1.5.dp else 1.dp,
                                color = if (isBlurRefineActive) SpectrumBlue else Color(0xFF38383C),
                                shape = RoundedCornerShape(8.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_refine_brush),
                            contentDescription = "Refine depth",
                            tint = Color(0xFFE3E3E3),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "Refine",
                        color = if (isBlurRefineActive) SpectrumBlue else Color(0xFFE3E3E3),
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (isBlurRefineActive && onBlurRefineFocusChange != null && onRefineBrushSizeChange != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("Focus" to true, "Blur" to false).forEach { (lbl, foc) ->
                        val active = isBlurRefineFocus == foc
                        Surface(
                            color = if (active) SpectrumBlue else Color(0xFF262628),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onBlurRefineFocusChange(foc)
                            }
                        ) {
                            Text(
                                text = lbl,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                            )
                        }
                    }
                    if (onBlurAutoMaskChange != null) {
                        Surface(
                            color = if (isBlurAutoMask) SpectrumBlue.copy(alpha = 0.28f) else Color(0xFF262628),
                            shape = RoundedCornerShape(14.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                0.8.dp,
                                if (isBlurAutoMask) SpectrumBlue else Color(0xFF424246)
                            ),
                            modifier = Modifier.clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onBlurAutoMaskChange(!isBlurAutoMask)
                            }
                        ) {
                            Text(
                                text = "Auto Mask",
                                color = if (isBlurAutoMask) Color.White else Color(0xFFBBBBBF),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (onResetDepthRefinements != null) {
                        Text(
                            text = "Clear",
                            color = Color(0xFFE57373),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { onResetDepthRefinements() }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleVisualizeDepth()
                        }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isVisualizeDepthActive) R.drawable.ic_lr_mask_overlay_on else R.drawable.ic_lr_mask_overlay_off
                            ),
                            contentDescription = "Show Overlay",
                            tint = if (isVisualizeDepthActive) SpectrumBlue else Color(0xFFB8B8BE),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Show Overlay",
                            color = if (isVisualizeDepthActive) Color.White else Color(0xFFC8C8CE),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    com.cleanlr.ui.components.SpectrumToggleSwitch(
                        checked = isVisualizeDepthActive,
                        onCheckedChange = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleVisualizeDepth()
                        }
                    )
                }
                RampedSlider(
                    label = "Brush Size",
                    value = refineBrushSize,
                    minVal = 6f,
                    maxVal = 80f,
                    defaultValue = 24f,
                    isBipolar = false,
                    formatPattern = "%.0fdp",
                    onValueChange = onRefineBrushSizeChange
                )
                if (onRefineBrushFeatherChange != null) {
                    RampedSlider(
                        label = "Feather",
                        value = refineBrushFeather,
                        minVal = 0f,
                        maxVal = 100f,
                        defaultValue = 50f,
                        isBipolar = false,
                        formatPattern = "%.0f",
                        onValueChange = onRefineBrushFeatherChange
                    )
                }
                if (onRefineBrushFlowChange != null) {
                    RampedSlider(
                        label = "Flow",
                        value = refineBrushFlow,
                        minVal = 5f,
                        maxVal = 100f,
                        defaultValue = 80f,
                        isBipolar = false,
                        formatPattern = "%.0f",
                        onValueChange = onRefineBrushFlowChange
                    )
                }
                if (onRefineBrushDepthChange != null && !isBlurRefineFocus) {
                    RampedSlider(
                        label = "Amount",
                        value = (refineBrushDepth * 100f).coerceIn(0f, 100f),
                        minVal = 0f,
                        maxVal = 100f,
                        defaultValue = 85f,
                        isBipolar = false,
                        formatPattern = "%.0f",
                        onValueChange = { onRefineBrushDepthChange((it / 100f).coerceIn(0f, 1f)) }
                    )
                }
            }
        }
    }
}

/**
 * Exact Dual-Shape Bokeh Glyphs matching Adobe Lightroom v11.8.15 Screenshot 200924:
 * Circle, Bubble, 5-blade, Ring, Oval, Cat eye.
 */
@Composable
private fun BokehShapeGlyph(
    shapeName: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val primaryFill = if (isSelected) Color(0x88949498) else Color(0x6678787C)
    val secondaryFill = if (isSelected) Color(0xAAAEAEB2) else Color(0x888E8E92)
    val strokeColor = if (isSelected) Color(0xFFD0D0D4) else Color(0xFFA0A0A4)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val bigCenter = Offset(w * 0.58f, h * 0.42f)
        val smallCenter = Offset(w * 0.36f, h * 0.66f)
        val bigR = w * 0.34f
        val smallR = w * 0.20f

        when (shapeName.lowercase()) {
            "circle" -> {
                drawCircle(color = primaryFill, radius = bigR, center = bigCenter)
                drawCircle(color = secondaryFill, radius = smallR, center = smallCenter)
            }
            "bubble" -> {
                drawCircle(color = primaryFill.copy(alpha = 0.22f), radius = bigR, center = bigCenter)
                drawCircle(color = strokeColor, radius = bigR, center = bigCenter, style = Stroke(width = 1.2.dp.toPx()))
                drawCircle(color = secondaryFill.copy(alpha = 0.28f), radius = smallR, center = smallCenter)
                drawCircle(color = strokeColor, radius = smallR, center = smallCenter, style = Stroke(width = 1.2.dp.toPx()))
            }
            "5-blade", "7-blade", "9-blade" -> {
                val sides = when (shapeName.lowercase()) {
                    "7-blade" -> 7
                    "9-blade" -> 9
                    else -> 5
                }
                fun polygon(c: Offset, r: Float): Path = Path().apply {
                    for (i in 0 until sides) {
                        val a = (-PI / 2.0 + i * 2.0 * PI / sides).toFloat()
                        val x = c.x + r * cos(a)
                        val y = c.y + r * sin(a)
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                drawPath(polygon(bigCenter, bigR), color = primaryFill)
                drawPath(polygon(smallCenter, smallR), color = secondaryFill)
            }
            "ring" -> {
                drawCircle(
                    color = primaryFill,
                    radius = bigR * 0.86f,
                    center = bigCenter,
                    style = Stroke(width = bigR * 0.42f)
                )
                drawCircle(
                    color = secondaryFill,
                    radius = smallR * 0.85f,
                    center = smallCenter,
                    style = Stroke(width = smallR * 0.42f)
                )
            }
            "oval" -> {
                drawOval(
                    color = primaryFill,
                    topLeft = Offset(bigCenter.x - bigR * 0.56f, bigCenter.y - bigR * 1.05f),
                    size = Size(bigR * 1.12f, bigR * 2.10f)
                )
                drawOval(
                    color = secondaryFill,
                    topLeft = Offset(smallCenter.x - smallR * 0.58f, smallCenter.y - smallR * 1.02f),
                    size = Size(smallR * 1.16f, smallR * 2.04f)
                )
            }
            "cat eye" -> {
                fun catEyePath(c: Offset, rx: Float, ry: Float): Path = Path().apply {
                    moveTo(c.x - rx, c.y)
                    quadraticTo(c.x, c.y - ry, c.x + rx, c.y)
                    quadraticTo(c.x, c.y + ry, c.x - rx, c.y)
                    close()
                }
                rotate(degrees = 42f, pivot = bigCenter) {
                    drawPath(catEyePath(bigCenter, bigR * 1.08f, bigR * 0.82f), color = primaryFill)
                }
                rotate(degrees = 42f, pivot = smallCenter) {
                    drawPath(catEyePath(smallCenter, smallR * 1.08f, smallR * 0.82f), color = secondaryFill)
                }
            }
            else -> {
                drawCircle(color = primaryFill, radius = bigR, center = bigCenter)
                drawCircle(color = secondaryFill, radius = smallR, center = smallCenter)
            }
        }
    }
}

/**
 * Interactive Depth Histogram Focus-Range Slider matching Lightroom Screenshot 200919.
 */
@Composable
private fun DepthHistogramRangeBar(
    rangeStart: Float,
    rangeEnd: Float,
    onRangeChange: (Float, Float) -> Unit,
    realBins: FloatArray? = null
) {
    var activeHandle by remember { mutableStateOf(0) } // 1=left, 2=right, 3=center
    val curStart by rememberUpdatedState(rangeStart)
    val curEnd by rememberUpdatedState(rangeEnd)

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val nx = (offset.x / w).coerceIn(0f, 1f)
                            val dLeft = abs(nx - curStart)
                            val dRight = abs(nx - curEnd)
                            activeHandle = when {
                                dLeft < 0.10f -> 1
                                dRight < 0.10f -> 2
                                else -> 3
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount / w
                            when (activeHandle) {
                                1 -> {
                                    val ns = (curStart + dx).coerceIn(0f, (curEnd - 0.12f).coerceAtLeast(0f))
                                    onRangeChange(ns, curEnd)
                                }
                                2 -> {
                                    val ne = (curEnd + dx).coerceIn((curStart + 0.12f).coerceAtMost(1f), 1f)
                                    onRangeChange(curStart, ne)
                                }
                                else -> {
                                    val span = (curEnd - curStart).coerceAtLeast(0.12f)
                                    val ns = (curStart + dx).coerceIn(0f, 1f - span)
                                    onRangeChange(ns, ns + span)
                                }
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val barTop = 4.dp.toPx()
                val barH = h - 8.dp.toPx()

                // Checkerboard background
                val cell = 6.dp.toPx()
                val cols = (w / cell).toInt() + 1
                val rows = (barH / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val dark = (r + c) % 2 == 0
                        drawRect(
                            color = if (dark) Color(0xFF2C2C2F) else Color(0xFF38383C),
                            topLeft = Offset(c * cell, barTop + r * cell),
                            size = Size(cell.coerceAtMost(w - c * cell), cell.coerceAtMost(barTop + barH - (barTop + r * cell)))
                        )
                    }
                }

                // Real depth histogram from DepthAnythingV2 16-bit depth map (fallback until ready)
                val histBins = realBins?.takeIf { it.isNotEmpty() } ?: floatArrayOf(
                    0.05f, 0.08f, 0.22f, 0.55f, 0.85f, 0.70f, 0.45f, 0.30f, 0.12f, 0.06f,
                    0.04f, 0.03f, 0.03f, 0.04f, 0.05f, 0.06f, 0.08f, 0.10f, 0.12f, 0.14f,
                    0.18f, 0.25f, 0.42f, 0.65f, 0.88f, 0.72f, 0.48f, 0.90f
                )
                val binW = w / histBins.size
                histBins.forEachIndexed { idx, v ->
                    val bh = v * (barH * 0.86f)
                    drawRect(
                        color = Color(0x99B8B8BE),
                        topLeft = Offset(idx * binW, barTop + barH - bh),
                        size = Size(binW + 0.5f, bh)
                    )
                }

                // Active white-bordered focal-range window
                val sx = (rangeStart.coerceIn(0f, 0.88f)) * w
                val ex = (rangeEnd.coerceIn(rangeStart + 0.12f, 1f)) * w
                val winW = (ex - sx).coerceAtLeast(24.dp.toPx())

                drawRoundRect(
                    color = Color(0x40141416),
                    topLeft = Offset(sx, barTop),
                    size = Size(winW, barH),
                    cornerRadius = CornerRadius(4.dp.toPx())
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(sx, barTop),
                    size = Size(winW, barH),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx())
                )

                // Left & right white pill grab handles
                val pillW = 7.dp.toPx()
                val pillH = 22.dp.toPx()
                val pillY = barTop + (barH - pillH) / 2f
                listOf(sx - pillW * 0.5f, sx + winW - pillW * 0.5f).forEach { px ->
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(px, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(3.dp.toPx())
                    )
                }

                // Central hollow circular focal-plane indicator
                val midX = sx + winW * 0.5f
                val midY = barTop + barH * 0.5f
                drawCircle(color = Color(0xFF141414), radius = 6.dp.toPx(), center = Offset(midX, midY))
                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(midX, midY), style = Stroke(width = 2.dp.toPx()))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Near", color = Color(0xFFA2A2A2), fontSize = 12.sp)
            Text("Far", color = Color(0xFFA2A2A2), fontSize = 12.sp)
        }
    }
}

// =============================================================================
// 3. AUTHENTIC PROFILES PANEL WITH REAL LIVE PHOTO PREVIEW THUMBNAILS
//    (Reference Screenshot 083723 — shows ACTUAL edited photo with each profile applied!)
// =============================================================================

object ProfilePreviewEngine {

    /**
     * Returns an authentic 4x5 Android ColorMatrix modeling each Lightroom profile look
     * so profile thumbnails (and live photo preview) accurately display the user's photo!
     */
    fun colorMatrixForProfile(profile: ProfileItem): ColorMatrix {
        val spec = ProfileManager.computeProfileMatrixSpec(profile.name, profile.isMonochrome)
        return ColorMatrix(spec.matrix4x5)
    }

    fun renderThumbnail(baseThumb: Bitmap, profile: ProfileItem): Bitmap {
        val out = Bitmap.createBitmap(baseThumb.width, baseThumb.height, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(colorMatrixForProfile(profile))
        canvas.drawBitmap(baseThumb, 0f, 0f, paint)
        return out
    }

    /**
     * Applies the chosen creative profile look non-destructively via [EditRecipe.profile]
     * and [EditRecipe.profileAmount], rendered directly inside OpenGL Stage 6 & thumbnail previews.
     */
    fun applyProfileLookToRecipe(
        profileName: String,
        recipe: EditRecipe,
        customProfiles: List<ProfileItem> = emptyList()
    ): EditRecipe {
        val resetAmount = if (recipe.profile.equals(profileName, ignoreCase = true)) recipe.profileAmount else 100f
        return recipe.copy(
            profile = profileName,
            profileAmount = resetAmount
        ).syncLegacyFields()
    }
}

@Composable
fun AuthenticProfilesPanel(
    sourceBitmap: Bitmap?,
    selectedGroup: String,
    onGroupSelected: (String) -> Unit,
    selectedProfile: String,
    onProfileSelected: (String) -> Unit,
    profileAmount: Float = 100f,
    onProfileAmountChange: (Float) -> Unit = {},
    onProfileAmountStart: () -> Unit = {},
    onProfileAmountEnd: () -> Unit = {},
    favoriteProfileIds: Set<String> = emptySet(),
    onToggleFavorite: ((String) -> Unit)? = null,
    customProfiles: List<ProfileItem> = emptyList(),
    onImportXmpProfile: (() -> Unit)? = null
) {
    val view = LocalView.current
    var showGroupMenu by remember { mutableStateOf(false) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var isBrowseGridOpen by remember { mutableStateOf(false) }
    val displayGroups = remember(customProfiles) { ProfileManager.getDisplayGroups(customProfiles) }

    val basicGroupList = remember { ProfileManager.getProfilesByGroup("Basic") }
    val profiles = remember(selectedGroup, customProfiles, favoriteProfileIds) {
        when {
            selectedGroup.equals("Favorites", ignoreCase = true) ->
                ProfileManager.getProfilesByGroup("Favorites", customProfiles, favoriteProfileIds)
            selectedGroup == "Basic" ->
                basicGroupList + ProfileManager.getProfilesByGroup("Artistic").take(4)
            else ->
                ProfileManager.getProfilesByGroup(selectedGroup, customProfiles, favoriteProfileIds)
        }
    }

    // Amount slider is only active for Creative profiles (hidden on Adobe Basic / Camera Matching like Lightroom Mobile)
    val isBasicSelected = remember(selectedProfile, basicGroupList) {
        basicGroupList.any { it.name.equals(selectedProfile, ignoreCase = true) }
    }

    val baseThumb = remember(sourceBitmap) {
        sourceBitmap?.let { bmp ->
            val maxDim = 220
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

    val allBrowseProfiles = remember(isBrowseGridOpen, displayGroups, customProfiles, favoriteProfileIds) {
        if (!isBrowseGridOpen) emptyList()
        else displayGroups.flatMap { grp ->
            ProfileManager.getProfilesByGroup(grp, customProfiles, favoriteProfileIds)
        }.distinctBy { it.id }
    }

    val activeRenderList = if (isBrowseGridOpen) allBrowseProfiles else profiles
    var previewMap by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    LaunchedEffect(baseThumb, activeRenderList) {
        val thumb = baseThumb ?: return@LaunchedEffect
        val rendered = withContext(Dispatchers.Default) {
            activeRenderList.associate { prof ->
                prof.id to ProfilePreviewEngine.renderThumbnail(thumb, prof)
            }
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SpectrumSurface)
            .padding(top = 6.dp, bottom = 8.dp)
    ) {
        // Authentic Lightroom Profiles Header Row: Group selector on left, Browse toggle + Overflow on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showGroupMenu = true }
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isBrowseGridOpen) "Browse Profiles" else selectedGroup,
                        color = SpectrumTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                        contentDescription = "Choose profile group",
                        tint = SpectrumTextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }

                DropdownMenu(
                    expanded = showGroupMenu,
                    onDismissRequest = { showGroupMenu = false },
                    modifier = Modifier.spectrumMenuSurface()
                ) {
                    displayGroups.forEach { group ->
                        DropdownMenuItem(
                            text = {
                                val label = if (group == "Favorites") "Favorites (${favoriteProfileIds.size})" else group
                                Text(
                                    text = label,
                                    color = if (group == selectedGroup) SpectrumBlue else SpectrumTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = if (group == "Favorites") {
                                {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_star_filled),
                                        contentDescription = null,
                                        tint = Color(0xFFFFD54F),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                isBrowseGridOpen = false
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
                                    modifier = Modifier.size(16.dp)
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
                    color = if (isBrowseGridOpen) SpectrumBlue.copy(alpha = 0.20f) else SpectrumElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        0.8.dp,
                        if (isBrowseGridOpen) SpectrumBlue else SpectrumBorder
                    ),
                    modifier = Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        isBrowseGridOpen = !isBrowseGridOpen
                    }
                ) {
                    Text(
                        text = if (isBrowseGridOpen) "Done" else "Browse",
                        color = if (isBrowseGridOpen) SpectrumBlue else SpectrumTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Box {
                    IconButton(onClick = { showOptionsMenu = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_more_vert),
                            contentDescription = "Profile options",
                            tint = SpectrumTextSecondary,
                            modifier = Modifier.size(19.dp)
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
                                isBrowseGridOpen = false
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

        // Authentic Lightroom behavior: Amount slider shown for Creative profiles (hidden on Basic)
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

        Spacer(Modifier.height(6.dp))

        if (isBrowseGridOpen) {
            // Expanded Lightroom-style Category Accordion + 3-column Thumbnail Grid Browser
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                displayGroups.forEach { groupName ->
                    val groupItems = ProfileManager.getProfilesByGroup(groupName, customProfiles, favoriteProfileIds)
                    if (groupItems.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = groupName,
                                color = SpectrumTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            groupItems.chunked(3).forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEach { profileItem ->
                                        val isSelected = selectedProfile.equals(profileItem.name, ignoreCase = true)
                                        val isFavorite = profileItem.id in favoriteProfileIds
                                        val previewBmp = previewMap[profileItem.id]
                                        Surface(
                                            color = SpectrumElevated,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(
                                                width = if (isSelected) 2.dp else 0.8.dp,
                                                color = if (isSelected) SpectrumBlue else SpectrumBorder
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(86.dp)
                                                .clickable {
                                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    onGroupSelected(groupName)
                                                    onProfileSelected(profileItem.name)
                                                }
                                        ) {
                                            Box(modifier = Modifier.fillMaxSize()) {
                                                val bmpToShow = previewBmp ?: baseThumb
                                                if (bmpToShow != null) {
                                                    Image(
                                                        bitmap = bmpToShow.asImageBitmap(),
                                                        contentDescription = profileItem.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                                    contentDescription = if (isFavorite) "Remove favorite" else "Favorite",
                                                    tint = if (isFavorite) Color(0xFFFFD54F) else Color.White.copy(alpha = 0.55f),
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(5.dp)
                                                        .size(14.dp)
                                                        .clickable {
                                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                            onToggleFavorite?.invoke(profileItem.id)
                                                        }
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .fillMaxWidth()
                                                        .background(
                                                            if (isSelected) SpectrumBlue
                                                            else Color(0xB8000000)
                                                        )
                                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                                ) {
                                                    Text(
                                                        text = profileItem.name,
                                                        color = Color.White,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    repeat(3 - rowItems.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (profiles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (selectedGroup == "Favorites") "Tap ★ on any profile to save favorites" else "No custom profiles imported yet",
                        color = SpectrumTextSecondary,
                        fontSize = 12.sp
                    )
                    if (selectedGroup == "Custom" && onImportXmpProfile != null) {
                        OutlinedButton(onClick = onImportXmpProfile) {
                            Text("Import .XMP", color = SpectrumTextPrimary, fontSize = 11.sp)
                        }
                    }
                }
            }
        } else {
            val basicDividerIdx = (basicGroupList.size - 1).coerceAtLeast(0)
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(profiles, key = { _, item -> item.id }) { index, profileItem ->
                    val isSelected = selectedProfile.equals(profileItem.name, ignoreCase = true)
                    val isFavorite = profileItem.id in favoriteProfileIds
                    val previewBmp = previewMap[profileItem.id]

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = SpectrumElevated,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 0.8.dp,
                                color = if (isSelected) SpectrumBlue else SpectrumBorder
                            ),
                            modifier = Modifier
                                .size(width = 116.dp, height = 104.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onProfileSelected(profileItem.name)
                                }
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                val bmpToShow = previewBmp ?: baseThumb
                                if (bmpToShow != null) {
                                    Image(
                                        bitmap = bmpToShow.asImageBitmap(),
                                        contentDescription = profileItem.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(modifier = Modifier.fillMaxSize().background(SpectrumElevated))
                                }

                                // Subtle favorite star overlay top-right (preserves existing ic_lr_star_filled SVG)
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                    contentDescription = if (isFavorite) "Remove favorite" else "Favorite",
                                    tint = if (isFavorite) Color(0xFFFFD54F) else Color.White.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(15.dp)
                                        .clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            onToggleFavorite?.invoke(profileItem.id)
                                        }
                                )

                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .then(
                                            if (isSelected) {
                                                Modifier.background(SpectrumBlue)
                                            } else {
                                                Modifier.background(
                                                    Brush.verticalGradient(
                                                        listOf(Color.Transparent, Color(0xCC0D0D0F))
                                                    )
                                                )
                                            }
                                        )
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = profileItem.name,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (selectedGroup == "Basic" && index == basicDividerIdx) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 10.dp)
                                    .width(1.dp)
                                    .height(82.dp)
                                    .background(SpectrumBorder)
                            )
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 4. AUTHENTIC TONE CURVE BOTTOM CONTROLS (Screenshots 083439 & 083452)
// =============================================================================

@Composable
fun AuthenticToneCurveControls(
    selectedChannel: CurveChannel,
    isParametricMode: Boolean,
    onSelectChannel: (CurveChannel) -> Unit,
    onSelectParametric: () -> Unit,
    onDone: () -> Unit,
    parametricHighlights: Float = 0f,
    parametricLights: Float = 0f,
    parametricDarks: Float = 0f,
    parametricShadows: Float = 0f,
    onParametricChange: ((highlights: Float, lights: Float, darks: Float, shadows: Float) -> Unit)? = null
) {
    val view = LocalView.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(spectrum_surface_dark)
            .navigationBarsPadding()
            .padding(top = 10.dp, bottom = 14.dp)
    ) {
        // Header Row: "Curve" left + dark flat "DONE" button right (exact match to 083439 / 083452)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Curve",
                color = SpectrumSliderLabel,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal
            )
            Surface(
                color = Color(0xFF141414),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onDone()
                }
            ) {
                Text(
                    text = "DONE",
                    color = Color(0xFFA2A2A2),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 5 Evenly Spaced Channel Buttons: RGB, Red, Green, Blue, Parametric (083439 / 083452)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CurveChannel.entries.forEach { ch ->
                val isSelected = !isParametricMode && selectedChannel == ch
                val ringColor = when (ch) {
                    CurveChannel.RGB -> Color(0xFFE0E0E0)
                    CurveChannel.RED -> Color(0xFFD92B3A)
                    CurveChannel.GREEN -> Color(0xFF63C132)
                    CurveChannel.BLUE -> Color(0xFF3E4EB8)
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSelectChannel(ch)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        if (isSelected) {
                            drawCircle(color = if (ch == CurveChannel.RGB) Color(0xFFC8C8C8) else ringColor)
                            drawCircle(
                                color = if (ch == CurveChannel.RGB) Color(0xFF1A1A1A) else Color.White,
                                radius = 3.2.dp.toPx()
                            )
                        } else {
                            drawCircle(
                                color = ringColor,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                }
            }

            // 5th Button: Authentic Extracted Parametric Multi-Wave S-Curve Icon
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onSelectParametric()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_curve_parametric),
                    contentDescription = "Parametric Curve",
                    tint = if (isParametricMode) Color.White else Color(0xFF8E8E92),
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Parametric Sliders (Highlights, Lights, Darks, Shadows) matching Screenshot 083452
        if (isParametricMode && onParametricChange != null) {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = Color(0xFF2C2C2E), thickness = 0.8.dp)
            Spacer(Modifier.height(6.dp))
            RampedSlider(
                label = "Highlights",
                value = parametricHighlights,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                onValueChange = { onParametricChange(it, parametricLights, parametricDarks, parametricShadows) }
            )
            RampedSlider(
                label = "Lights",
                value = parametricLights,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                onValueChange = { onParametricChange(parametricHighlights, it, parametricDarks, parametricShadows) }
            )
            RampedSlider(
                label = "Darks",
                value = parametricDarks,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                onValueChange = { onParametricChange(parametricHighlights, parametricLights, it, parametricShadows) }
            )
            RampedSlider(
                label = "Shadows",
                value = parametricShadows,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                onValueChange = { onParametricChange(parametricHighlights, parametricLights, parametricDarks, it) }
            )
        }
    }
}
