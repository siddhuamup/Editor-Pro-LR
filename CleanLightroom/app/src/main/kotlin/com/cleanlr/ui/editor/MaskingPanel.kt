package com.cleanlr.ui.editor

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.model.*
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 5 Local Adjustment Categories for Masking
 * (Light, Color, Effects, Detail, Optics) matching Adobe Lightroom Mobile exactly.
 * Reference: Screenshots 201104, 201109, 201112, 201114, 201117.
 */
enum class LocalAdjustmentCategory(val title: String) {
    LIGHT("Light"),
    COLOR("Color"),
    EFFECTS("Effects"),
    DETAIL("Detail"),
    OPTICS("Optics")
}

typealias MaskAdjustmentCategory = LocalAdjustmentCategory

private val SELECT_PEOPLE_PARTS = listOf(
    "Entire Person",
    "Face Skin",
    "Body Skin",
    "Eyebrows",
    "Eye Sclera",
    "Iris & Pupil",
    "Lips",
    "Teeth",
    "Hair",
    "Facial Hair",
    "Clothes"
)

/**
 * Helper to get the authentic drawable icon for any SubMask type
 */
fun getSubMaskIconRes(subMask: SubMask): Int = when (subMask) {
    is SubMask.AISubject -> R.drawable.ic_lr_mask_subject
    is SubMask.AISky -> R.drawable.ic_lr_mask_sky
    is SubMask.AIBackground -> R.drawable.ic_lr_mask_background
    is SubMask.SelectPeople -> R.drawable.ic_lr_mask_people
    is SubMask.Objects -> R.drawable.ic_lr_mask_objects
    is SubMask.Brush -> R.drawable.ic_lr_mask_brush
    is SubMask.LinearGradient -> R.drawable.ic_lr_mask_linear_gradient
    is SubMask.RadialGradient -> R.drawable.ic_lr_mask_radial_gradient
    is SubMask.ColorRange -> R.drawable.ic_lr_mask_color_range
    is SubMask.LuminanceRange -> R.drawable.ic_lr_mask_luminance_range
    is SubMask.DepthRange -> R.drawable.ic_lr_mask_depth_range
}

/**
 * Helper to get the authentic label for any SubMask type
 */
fun getSubMaskDisplayName(subMask: SubMask): String = when (subMask) {
    is SubMask.AISubject -> "Subject"
    is SubMask.AISky -> "Sky"
    is SubMask.AIBackground -> "Background"
    is SubMask.SelectPeople -> if (subMask.personPart == "Entire Person") "People" else subMask.personPart
    is SubMask.Objects -> "Objects"
    is SubMask.Brush -> "Brush"
    is SubMask.LinearGradient -> "Linear Gradient"
    is SubMask.RadialGradient -> "Radial Gradient"
    is SubMask.ColorRange -> "Color Range"
    is SubMask.LuminanceRange -> "Luminance Range"
    is SubMask.DepthRange -> "Depth Range"
}

// -----------------------------------------------------------------------------
// Task 2: Canvas Overlay & Badge (Ruby Red Overlay & Centroid Active Mask Pin)
// -----------------------------------------------------------------------------

/**
 * Ruby Red Mask Overlay rendering helper (authentic Lightroom Mobile #E02B2B / #FF0033 at 50% alpha).
 * Renders over the active canvas to visualize masked regions.
 * Reference: Screenshot 201104_Lightroom.png.
 */
@Composable
fun MaskRubyRedOverlay(
    mask: MaskLayer?,
    isVisible: Boolean = true,
    overlayColor: Color = Color(0x80FF0033), // Ruby Red 50% alpha
    maskBitmap: Bitmap? = null,
    modifier: Modifier = Modifier
) {
    if (mask == null || !mask.enabled || !isVisible || mask.subMasks.isEmpty()) return

    val effectiveAlpha = (overlayColor.alpha * mask.opacity).coerceIn(0f, 1f)
    val tint = overlayColor.copy(alpha = effectiveAlpha)

    Canvas(modifier = modifier.fillMaxSize()) {
        val canvasWidth = size.width
        val canvasHeight = size.height

        if (maskBitmap != null) {
            drawImage(
                image = maskBitmap.asImageBitmap(),
                dstSize = androidx.compose.ui.unit.IntSize(canvasWidth.toInt(), canvasHeight.toInt()),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint, androidx.compose.ui.graphics.BlendMode.SrcIn)
            )
            return@Canvas
        }

        for (sub in mask.subMasks) {
            when (sub) {
                is SubMask.AISubject, is SubMask.AISky, is SubMask.AIBackground, is SubMask.SelectPeople -> Unit

                is SubMask.Objects -> {
                    val box = sub.boxRect
                    if (box != null && box.size == 4) {
                        val x0 = minOf(box[0], box[2]) * canvasWidth
                        val y0 = minOf(box[1], box[3]) * canvasHeight
                        val x1 = maxOf(box[0], box[2]) * canvasWidth
                        val y1 = maxOf(box[1], box[3]) * canvasHeight
                        drawRect(
                            color = tint.copy(alpha = 0.85f),
                            topLeft = Offset(x0, y0),
                            size = Size((x1 - x0).coerceAtLeast(8f), (y1 - y0).coerceAtLeast(8f)),
                            style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f))
                        )
                    } else {
                        val cx = sub.tapX * canvasWidth
                        val cy = sub.tapY * canvasHeight
                        drawCircle(
                            color = tint.copy(alpha = 0.85f),
                            radius = 20.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }

                is SubMask.Brush -> {
                    if (sub.points.isNotEmpty()) {
                        val strokePath = Path()
                        sub.points.forEachIndexed { i, pt ->
                            val px = pt.x * canvasWidth
                            val py = pt.y * canvasHeight
                            if (i == 0) strokePath.moveTo(px, py) else strokePath.lineTo(px, py)
                            // Draw individual stamp
                            val r = pt.radius.coerceAtLeast(12f)
                            drawCircle(
                                color = tint.copy(alpha = (effectiveAlpha * pt.flow).coerceIn(0f, 1f)),
                                radius = r,
                                center = Offset(px, py)
                            )
                        }
                        val firstRadius = sub.points.first().radius.coerceAtLeast(12f)
                        drawPath(
                            path = strokePath,
                            color = tint,
                            style = Stroke(
                                width = firstRadius * 2f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }

                is SubMask.LinearGradient -> {
                    val start = Offset(sub.startX * canvasWidth, sub.startY * canvasHeight)
                    val end = Offset(sub.endX * canvasWidth, sub.endY * canvasHeight)
                    val gradBrush = Brush.linearGradient(
                        colors = if (sub.isInverted) listOf(Color.Transparent, tint) else listOf(tint, Color.Transparent),
                        start = start,
                        end = end
                    )
                    drawRect(brush = gradBrush)
                }

                is SubMask.RadialGradient -> {
                    val center = Offset(sub.centerX * canvasWidth, sub.centerY * canvasHeight)
                    val radius = (sub.radiusX * canvasWidth).coerceAtLeast(40f)
                    val radBrush = Brush.radialGradient(
                        colors = if (sub.isInverted) listOf(Color.Transparent, tint) else listOf(tint, Color.Transparent),
                        center = center,
                        radius = radius
                    )
                    drawRect(brush = radBrush)
                }

                is SubMask.ColorRange -> {
                    // Color Range: Target eyedropper location with precision crosshair
                    val cx = canvasWidth * 0.5f
                    val cy = canvasHeight * 0.5f
                    drawCircle(
                        color = tint.copy(alpha = 0.85f),
                        radius = 18.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawLine(tint, Offset(cx - 24.dp.toPx(), cy), Offset(cx + 24.dp.toPx(), cy), strokeWidth = 1.5.dp.toPx())
                    drawLine(tint, Offset(cx, cy - 24.dp.toPx()), Offset(cx, cy + 24.dp.toPx()), strokeWidth = 1.5.dp.toPx())
                }

                is SubMask.LuminanceRange, is SubMask.DepthRange -> {
                    // Luminance / Depth Range: Precision targeting indicator
                    val cx = canvasWidth * 0.5f
                    val cy = canvasHeight * 0.5f
                    drawCircle(
                        color = tint.copy(alpha = 0.85f),
                        radius = 18.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }
        }
    }
}

/**
 * Centroid Active Mask Badge / Pin (Reference Screenshot 201104).
 * Displays a glowing circular/pill badge pinned to the centroid of the active mask on canvas,
 * showing the mask tool icon with blue tint and white circular halo/glow.
 */
@Composable
fun ActiveMaskCentroidPin(
    subMask: SubMask?,
    centroidFraction: Offset = Offset(0.5f, 0.48f),
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (subMask == null) return
    val iconRes = getSubMaskIconRes(subMask)

    Box(
        modifier = modifier
            .offset(
                x = (centroidFraction.x * 200 - 100).dp,
                y = (centroidFraction.y * 200 - 100).dp
            )
            .shadow(elevation = 8.dp, shape = CircleShape, ambientColor = spectrum_400_blue, spotColor = spectrum_400_blue)
            .size(34.dp)
            .clip(CircleShape)
            .background(Color.White)
            .border(2.dp, spectrum_400_blue, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = "Active Mask Centroid",
            tint = spectrum_400_blue,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * High-level Mask Overlay Canvas composable combining Ruby Red overlay and centroid pin.
 */
@Composable
fun MaskOverlayCanvas(
    masks: List<MaskLayer>,
    activeMaskIndex: Int,
    isOverlayVisible: Boolean = true,
    maskBitmap: Bitmap? = null,
    onPinClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeMask = masks.getOrNull(activeMaskIndex)
    Box(modifier = modifier.fillMaxSize()) {
        MaskRubyRedOverlay(
            mask = activeMask,
            isVisible = isOverlayVisible,
            maskBitmap = maskBitmap,
            modifier = Modifier.fillMaxSize()
        )
        if (activeMask != null && activeMask.enabled && isOverlayVisible) {
            val primarySub = activeMask.subMasks.firstOrNull()
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                ActiveMaskCentroidPin(
                    subMask = primarySub,
                    onClick = onPinClick
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Task 3: Floating Dock & Layer Stack (FloatingMaskDock)
// -----------------------------------------------------------------------------

/**
 * Floating Mask Dock on Loupe Canvas (Right Edge)
 * Exactly matches Reference Screenshots 083741 & 201104:
 * - Resting state (no masks): Compact pill at bottom-right (#222222) with white drag handle (3x28dp) + blue (+) circular FAB (46dp).
 * - Active state (masks present):
 *   - Collapsed state: Compact pill with thumbnail silhouette + grab handle + (+) button.
 *   - Expanded state: Vertical scrollable stack of mask layer cards docked to right edge.
 *     Each card shows thumbnail silhouette, layer name (e.g. "Mask 1"), eye visibility toggle, and 3-dot context menu (Duplicate, Invert, Delete).
 *     Vertical scrolling ensures large layer counts never overflow.
 */
@Composable
fun FloatingMaskDock(
    masks: List<MaskLayer>,
    activeMaskIndex: Int,
    onSelectMask: (Int) -> Unit,
    onToggleLayer: (Int) -> Unit,
    onInvertMask: (Int) -> Unit,
    onDuplicateMask: (Int) -> Unit,
    onDeleteMask: (Int) -> Unit,
    onAddNewMaskClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRenameMask: (Int, String) -> Unit = { _, _ -> },
    onDuplicateAndInvertMask: (Int) -> Unit = { onDuplicateMask(it); onInvertMask(it) },
    onIntersectMaskWith: (Int) -> Unit = {}
) {
    var isExpanded by remember { mutableStateOf(true) }
    var renameTargetIdx by remember { mutableStateOf<Int?>(null) }

    if (masks.isEmpty()) {
        // Resting State: Compact pill docked at bottom-right (Screenshot 083741)
        Surface(
            onClick = onAddNewMaskClick,
            color = Color(0xFF222222),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            border = BorderStroke(1.dp, Color(0xFF333333)),
            shadowElevation = 8.dp,
            modifier = modifier
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // White vertical grab handle bar
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(28.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(Color.White)
                )
                Spacer(modifier = Modifier.width(12.dp))
                // Circular Blue (+) Button (46dp)
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(spectrum_400_blue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_plus),
                        contentDescription = "Create new Mask",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    } else if (!isExpanded) {
        // Collapsed resting state with masks present (compact thumbnail silhouette pill, Screenshot 201104)
        val activeLayer = masks.getOrNull(activeMaskIndex) ?: masks.first()
        val primarySubMask = activeLayer.subMasks.firstOrNull()
        val iconRes = primarySubMask?.let { getSubMaskIconRes(it) } ?: R.drawable.ic_lr_mask_brush

        Surface(
            color = Color(0xFF1A1A1A).copy(alpha = 0.95f),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            border = BorderStroke(1.dp, Color(0xFF333333)),
            shadowElevation = 8.dp,
            modifier = modifier
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Grab handle: tapping toggles expanded state
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(28.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(Color.White.copy(alpha = 0.85f))
                        .clickable { isExpanded = true }
                )
                Spacer(modifier = Modifier.width(8.dp))
                // Thumbnail card showing mask silhouette
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF222222))
                        .border(1.5.dp, Color.White, RoundedCornerShape(8.dp))
                        .clickable { isExpanded = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = "Expand Masks",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                // Small (+) button
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(spectrum_400_blue)
                        .clickable { onAddNewMaskClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_plus),
                        contentDescription = "Add Mask",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    } else {
        // Expanded State: Vertical scrollable floating stack docked to right edge (Screenshot 083741)
        Surface(
            color = Color(0xFF1A1A1A).copy(alpha = 0.95f),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            border = BorderStroke(1.dp, Color(0xFF333333)),
            shadowElevation = 10.dp,
            modifier = modifier
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // White vertical grab handle on left edge (tap to collapse)
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(36.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(Color.White.copy(alpha = 0.85f))
                        .clickable { isExpanded = false }
                )

                Spacer(modifier = Modifier.width(8.dp))

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Vertical scrollable container: ensures large layer counts never overflow
                    Column(
                        modifier = Modifier
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        masks.forEachIndexed { idx, mask ->
                            val isSelected = idx == activeMaskIndex
                            var showCardMenu by remember { mutableStateOf(false) }
                            val primarySubMask = mask.subMasks.firstOrNull()
                            val iconRes = primarySubMask?.let { getSubMaskIconRes(it) } ?: R.drawable.ic_lr_mask_brush

                            Surface(
                                color = if (isSelected) Color(0xFF282828) else Color(0xFF202020),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    if (isSelected) 1.5.dp else 1.dp,
                                    if (isSelected) spectrum_400_blue else Color(0xFF383838)
                                ),
                                modifier = Modifier
                                    .width(76.dp)
                                    .clickable { onSelectMask(idx) }
                            ) {
                                Column(
                                    modifier = Modifier.padding(6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    // Top row of card: Eye toggle & 3-dot overflow menu
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Eye toggle
                                        IconButton(
                                            onClick = { onToggleLayer(idx) },
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_mask_hide_eye),
                                                contentDescription = "Toggle Mask Visibility",
                                                tint = if (mask.enabled) Color(0xFFE02B2B) else Color(0xFF777777),
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }

                                        // 3-dot overflow menu (Duplicate, Invert, Delete)
                                        Box {
                                            IconButton(
                                                onClick = { showCardMenu = true },
                                                modifier = Modifier.size(20.dp)
                                            ) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_lr_more_vert),
                                                    contentDescription = "Mask Options",
                                                    tint = Color.White.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }

                                            DropdownMenu(
                                                expanded = showCardMenu,
                                                onDismissRequest = { showCardMenu = false },
                                                modifier = Modifier.spectrumMenuSurface()
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Rename", color = Color.White, fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_edit_sliders),
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        renameTargetIdx = idx
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Invert", color = Color.White, fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_mask_invert),
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        onInvertMask(idx)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Duplicate", color = Color.White, fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_mask_duplicate),
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        onDuplicateMask(idx)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Duplicate and Invert", color = Color.White, fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_mask_invert),
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        onDuplicateAndInvertMask(idx)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Intersect with...", color = Color.White, fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_mask_add_subtract),
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        onSelectMask(idx)
                                                        onIntersectMaskWith(idx)
                                                    }
                                                )
                                                HorizontalDivider(color = Color(0xFF383838), thickness = 0.5.dp)
                                                DropdownMenuItem(
                                                    text = { Text("Delete", color = Color(0xFFFF5252), fontSize = 13.sp) },
                                                    leadingIcon = {
                                                        Icon(
                                                            painter = painterResource(R.drawable.ic_lr_close),
                                                            contentDescription = null,
                                                            tint = Color(0xFFFF5252),
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showCardMenu = false
                                                        onDeleteMask(idx)
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    // Miniature thumbnail box with ruby-red tint representing the mask
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xFF2E2E2E)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        // Ruby red wash
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color(0x40E02B2B))
                                        )
                                        // Mask type icon
                                        Icon(
                                            painter = painterResource(iconRes),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        // Invert badge indicator if inverted
                                        if (primarySubMask?.isInverted == true) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(2.dp)
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(spectrum_400_blue)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    // Mask Label (e.g. Mask 1)
                                    Text(
                                        text = mask.name.ifEmpty { "Mask ${idx + 1}" },
                                        color = if (isSelected) Color.White else Color(0xFFAAAAAA),
                                        fontSize = 10.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Floating (+) Blue FAB to add new mask
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(spectrum_400_blue)
                            .clickable { onAddNewMaskClick() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_plus),
                            contentDescription = "Add Mask",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }

    renameTargetIdx?.let { targetIdx ->
        val layer = masks.getOrNull(targetIdx)
        if (layer != null) {
            RenameMaskLayerDialog(
                initialName = layer.name.ifBlank { "Mask ${targetIdx + 1}" },
                onDismiss = { renameTargetIdx = null },
                onConfirm = { newName ->
                    onRenameMask(targetIdx, newName)
                    renameTargetIdx = null
                }
            )
        } else {
            renameTargetIdx = null
        }
    }
}

/**
 * Shared dialog to rename any active or non-active mask layer across Portrait, Landscape, and Floating Dock.
 */
@Composable
fun RenameMaskLayerDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draftName by remember(initialName) { mutableStateOf(initialName) }
    SpectrumModalDialog(
        title = "Rename Mask",
        onDismiss = onDismiss,
        confirmLabel = "Rename",
        confirmEnabled = draftName.trim().isNotEmpty(),
        onConfirm = {
            val trimmed = draftName.trim()
            if (trimmed.isNotEmpty()) onConfirm(trimmed)
        }
    ) {
        OutlinedTextField(
            value = draftName,
            onValueChange = { draftName = it },
            label = { Text("Mask name") },
            singleLine = true,
            colors = spectrumTextFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Shared offline multi-person picker strip (`All People`, `Person 1`, `Person 2`, ... with face crops).
 */
@Composable
fun SelectPeoplePersonPickerRow(
    selectedPersonIndex: Int?,
    detectedPersons: List<com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion>,
    sourceBitmap: Bitmap?,
    onSelectPersonIndex: (Int?) -> Unit,
    compact: Boolean = false
) {
    val thumbSize = if (compact) 36.dp else 44.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val isAllSelected = selectedPersonIndex == null
        Surface(
            color = if (isAllSelected) spectrum_400_blue.copy(alpha = 0.22f) else Color(0xFF252529),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                width = if (isAllSelected) 1.5.dp else 1.dp,
                color = if (isAllSelected) SpectrumBlue else Color(0xFF3A3A40)
            ),
            modifier = Modifier.clickable { onSelectPersonIndex(null) }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(thumbSize)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1B1B1E)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_mask_people),
                        contentDescription = "All People",
                        tint = if (isAllSelected) SpectrumBlue else Color(0xFFD0D0D5),
                        modifier = Modifier.size(if (compact) 18.dp else 22.dp)
                    )
                }
                Column {
                    Text(
                        text = "All People",
                        color = Color.White,
                        fontSize = if (compact) 11.sp else 12.sp,
                        fontWeight = if (isAllSelected) FontWeight.SemiBold else FontWeight.Medium
                    )
                    Text(
                        text = if (detectedPersons.isEmpty()) "Subject matte" else "${detectedPersons.size} detected",
                        color = Color(0xFF9A9AA2),
                        fontSize = 10.sp
                    )
                }
            }
        }

        detectedPersons.forEach { person ->
            val isPersonSelected = selectedPersonIndex == person.index
            val faceThumb = remember(sourceBitmap, person.index, person.faceLeftNorm, person.faceTopNorm) {
                runCatching {
                    val src = sourceBitmap ?: return@runCatching null
                    val x = (person.faceLeftNorm * src.width).toInt().coerceIn(0, (src.width - 2).coerceAtLeast(0))
                    val y = (person.faceTopNorm * src.height).toInt().coerceIn(0, (src.height - 2).coerceAtLeast(0))
                    val w = ((person.faceRightNorm - person.faceLeftNorm) * src.width).toInt().coerceIn(2, (src.width - x).coerceAtLeast(2))
                    val h = ((person.faceBottomNorm - person.faceTopNorm) * src.height).toInt().coerceIn(2, (src.height - y).coerceAtLeast(2))
                    Bitmap.createBitmap(src, x, y, w, h).asImageBitmap()
                }.getOrNull()
            }
            Surface(
                color = if (isPersonSelected) spectrum_400_blue.copy(alpha = 0.22f) else Color(0xFF252529),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    width = if (isPersonSelected) 1.5.dp else 1.dp,
                    color = if (isPersonSelected) SpectrumBlue else Color(0xFF3A3A40)
                ),
                modifier = Modifier.clickable { onSelectPersonIndex(person.index) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(thumbSize)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1B1B1E)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (faceThumb != null) {
                            Image(
                                bitmap = faceThumb,
                                contentDescription = "Person ${person.index + 1}",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_mask_people),
                                contentDescription = "Person ${person.index + 1}",
                                tint = SpectrumBlue,
                                modifier = Modifier.size(if (compact) 18.dp else 22.dp)
                            )
                        }
                    }
                    Text(
                        text = "Person ${person.index + 1}",
                        color = Color.White,
                        fontSize = if (compact) 11.sp else 12.sp,
                        fontWeight = if (isPersonSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
fun MaskToolsHelpDialog(onDismiss: () -> Unit) {
    SpectrumModalDialog(
        title = "Masking Tools Guide",
        onDismiss = onDismiss,
        dismissLabel = null,
        confirmLabel = "Got it",
        onConfirm = onDismiss
    ) {
        Text(
            text = "• AI Masks (Subject, Sky, Background, People, Objects): automatically isolate regions with edge refinement.\n" +
                "• Manual Masks (Brush, Linear, Radial): paint or drag directly on the canvas to shape falloff.\n" +
                "• Range Masks (Color, Luminance, Depth): target hue samples, brightness zones, or optical depth.\n" +
                "• Combine with + Add, - Subtract, or ∩ Intersect on the floating mask dock.",
            color = SpectrumTextSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
    }
}

// -----------------------------------------------------------------------------
// Task 4 & Task 5: Layer Operations & 5 Local Adjustment Categories
// -----------------------------------------------------------------------------

/**
 * 7-parameter overload called by EditorScreen.kt (backward compatible)
 */
@Composable
fun MaskingSlidersPanel(
    layers: List<MaskLayer>,
    activeLayerIndex: Int,
    selectedCategory: MaskAdjustmentCategory,
    onUpdateLayerAdjustments: (MaskLayer) -> Unit,
    onDeleteActiveLayer: () -> Unit,
    onAddSubMaskToActive: (SubMask) -> Unit,
    showCategoryTabs: Boolean = true,
    modifier: Modifier = Modifier,
    activeSubMaskIndex: Int = 0,
    detectedPersons: List<com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion> = emptyList(),
    sourceBitmap: Bitmap? = null
) {
    MaskingSlidersPanel(
        layers = layers,
        activeLayerIndex = activeLayerIndex,
        selectedCategory = selectedCategory,
        onCategorySelected = {},
        onUpdateLayerAdjustments = onUpdateLayerAdjustments,
        onDeleteActiveLayer = onDeleteActiveLayer,
        onAddSubMaskToActive = onAddSubMaskToActive,
        onSubtractSubMaskFromActive = onAddSubMaskToActive,
        onIntersectSubMaskWithActive = onAddSubMaskToActive,
        showCategoryTabs = showCategoryTabs,
        modifier = modifier,
        activeSubMaskIndex = activeSubMaskIndex,
        detectedPersons = detectedPersons,
        sourceBitmap = sourceBitmap
    )
}

/**
 * Complete 10-parameter MaskingSlidersPanel adhering strictly to PROJECT.md § Interface Contracts.
 * Supports all 5 categories: Light, Color, Effects, Detail, Optics.
 * Reference Screenshots: 201104 (Light), 201109 (Color), 201112 (Effects), 201114 (Detail), 201117 (Optics).
 */
@Composable
fun MaskingSlidersPanel(
    layers: List<MaskLayer>,
    activeLayerIndex: Int,
    selectedCategory: MaskAdjustmentCategory,
    onCategorySelected: (MaskAdjustmentCategory) -> Unit = {},
    onUpdateLayerAdjustments: (MaskLayer) -> Unit,
    onDeleteActiveLayer: () -> Unit,
    onAddSubMaskToActive: (SubMask) -> Unit,
    onSubtractSubMaskFromActive: (SubMask) -> Unit = onAddSubMaskToActive,
    onIntersectSubMaskWithActive: (SubMask) -> Unit = onAddSubMaskToActive,
    showCategoryTabs: Boolean = true,
    modifier: Modifier = Modifier,
    activeSubMaskIndex: Int = 0,
    detectedPersons: List<com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion> = emptyList(),
    sourceBitmap: Bitmap? = null
) {
    val activeLayer = layers.getOrNull(activeLayerIndex) ?: return
    val currentLayer by rememberUpdatedState(activeLayer)
    var showCombineSheet by remember { mutableStateOf(false) }

    // Internal category state allows direct category switching in panel header
    var currentCategory by remember(selectedCategory) { mutableStateOf(selectedCategory) }

    // Drag anchor for local Hue fine adjustment
    var hueDragAnchor by remember(activeLayer.id) { mutableFloatStateOf(activeLayer.localHue) }
    var hueDragStartNs by remember(activeLayer.id) { mutableLongStateOf(0L) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF1A1A1A))
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Authentic Lightroom Masking Sliders Header: clean uppercase category label + divider (Screenshots 201104 & 201109)
        val targetSubIdx = activeSubMaskIndex.coerceIn(0, (activeLayer.subMasks.lastIndex).coerceAtLeast(0))
        val primarySub = activeLayer.subMasks.getOrNull(targetSubIdx)
        if (primarySub != null) {
            when (primarySub) {
                is SubMask.SelectPeople -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "SELECT PEOPLE",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        SelectPeoplePersonPickerRow(
                            selectedPersonIndex = primarySub.personIndex,
                            detectedPersons = detectedPersons,
                            sourceBitmap = sourceBitmap,
                            onSelectPersonIndex = { pIdx ->
                                val updatedSub = primarySub.copy(personIndex = pIdx)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            },
                            compact = false
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SELECT_PEOPLE_PARTS.forEach { part ->
                                val isPartSelected = primarySub.personPart == part
                                Surface(
                                    color = if (isPartSelected) spectrum_400_blue else Color(0xFF252529),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isPartSelected) SpectrumBlue else Color(0xFF3A3A40)
                                    ),
                                    modifier = Modifier.clickable {
                                        val updatedSub = primarySub.copy(personPart = part)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    }
                                ) {
                                    Text(
                                        text = part,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isPartSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
                is SubMask.Objects -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "OBJECTS",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val modeLabel = if (primarySub.boxRect != null) {
                                "Box selection active — drag or tap photo"
                            } else {
                                "Tap or drag box on photo (${(primarySub.tapX * 100f).roundToInt()}%, ${(primarySub.tapY * 100f).roundToInt()}%)"
                            }
                            Text(
                                text = modeLabel,
                                color = Color(0xFFB4B4BA),
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            if (primarySub.boxRect != null) {
                                Text(
                                    text = "Clear Box",
                                    color = SpectrumBlue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable {
                                            val updatedSub = primarySub.copy(boxRect = null)
                                            val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                            onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                        }
                                        .padding(start = 8.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
                is SubMask.DepthRange -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "DEPTH RANGE",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        RampedSlider(
                            label = "Near / Min Depth",
                            value = primarySub.minDepth * 100f,
                            minVal = 0f,
                            maxVal = 98f,
                            defaultValue = 25f,
                            isBipolar = false,
                            onValueChange = { minPct ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.DepthRange ?: primarySub
                                val nextMin = (minPct / 100f).coerceIn(0f, (cur.maxDepth - 0.02f).coerceAtLeast(0f))
                                val updatedSub = cur.copy(minDepth = nextMin)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Far / Max Depth",
                            value = primarySub.maxDepth * 100f,
                            minVal = 2f,
                            maxVal = 100f,
                            defaultValue = 85f,
                            isBipolar = false,
                            onValueChange = { maxPct ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.DepthRange ?: primarySub
                                val nextMax = (maxPct / 100f).coerceIn((cur.minDepth + 0.02f).coerceAtMost(1f), 1f)
                                val updatedSub = cur.copy(maxDepth = nextMax)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Feather",
                            value = primarySub.feather,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 25f,
                            isBipolar = false,
                            onValueChange = { f ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.DepthRange ?: primarySub
                                val updatedSub = cur.copy(feather = f)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Refine",
                            value = primarySub.refine,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 50f,
                            isBipolar = false,
                            onValueChange = { refVal ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.DepthRange ?: primarySub
                                val updatedSub = cur.copy(refine = refVal)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                is SubMask.LuminanceRange -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "LUMINANCE RANGE",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        RampedSlider(
                            label = "Min Luminance",
                            value = primarySub.minLuminance,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 60f,
                            isBipolar = false,
                            onValueChange = { minL ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.LuminanceRange ?: primarySub
                                val updatedSub = cur.copy(minLuminance = minL)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Max Luminance",
                            value = primarySub.maxLuminance,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 100f,
                            isBipolar = false,
                            onValueChange = { maxL ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.LuminanceRange ?: primarySub
                                val updatedSub = cur.copy(maxLuminance = maxL)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Feather / Smoothness",
                            value = primarySub.feather,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 25f,
                            isBipolar = false,
                            onValueChange = { f ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.LuminanceRange ?: primarySub
                                val updatedSub = cur.copy(feather = f)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Refine",
                            value = primarySub.refine,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 50f,
                            isBipolar = false,
                            onValueChange = { refVal ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.LuminanceRange ?: primarySub
                                val updatedSub = cur.copy(refine = refVal)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                is SubMask.ColorRange -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "COLOR RANGE",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        val hues = if (primarySub.sampledHues.isNotEmpty()) primarySub.sampledHues else listOf(primarySub.targetHue)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Samples (${hues.size}/5)", color = Color(0xFFB4B4BA), fontSize = 11.sp)
                            hues.forEachIndexed { idx, hue ->
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.hsv(hue.coerceIn(0f, 359f), 0.85f, 0.95f))
                                        .border(1.2.dp, Color.White, CircleShape)
                                        .clickable {
                                            if (hues.size > 1) {
                                                val updated = hues.toMutableList().apply { removeAt(idx) }
                                                val updatedSub = primarySub.copy(sampledHues = updated, targetHue = updated.last())
                                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                            }
                                        }
                                )
                            }
                        }
                        RampedSlider(
                            label = "Target Hue",
                            value = primarySub.targetHue,
                            minVal = 0f,
                            maxVal = 360f,
                            defaultValue = 210f,
                            isBipolar = false,
                            onValueChange = { hue ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.ColorRange ?: primarySub
                                val updatedSub = cur.copy(
                                    targetHue = hue,
                                    sampledHues = if (cur.sampledHues.size <= 1) listOf(hue) else cur.sampledHues.dropLast(1) + hue
                                )
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Tolerance",
                            value = primarySub.hueTolerance,
                            minVal = 5f,
                            maxVal = 90f,
                            defaultValue = 30f,
                            isBipolar = false,
                            onValueChange = { tol ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.ColorRange ?: primarySub
                                val updatedSub = cur.copy(hueTolerance = tol)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Refine",
                            value = primarySub.refine,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 50f,
                            isBipolar = false,
                            onValueChange = { refVal ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.ColorRange ?: primarySub
                                val updatedSub = cur.copy(refine = refVal)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        RampedSlider(
                            label = "Feather",
                            value = primarySub.feather,
                            minVal = 0f,
                            maxVal = 60f,
                            defaultValue = 25f,
                            isBipolar = false,
                            onValueChange = { f ->
                                val cur = currentLayer.subMasks.getOrNull(targetSubIdx) as? SubMask.ColorRange ?: primarySub
                                val updatedSub = cur.copy(feather = f)
                                val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                            }
                        )
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                is SubMask.Brush -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BRUSH",
                                color = SpectrumBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                                Spacer(Modifier.width(6.dp))
                                SpectrumSwitch(
                                    checked = primarySub.isInverted,
                                    onCheckedChange = { inv ->
                                        val updatedSub = primarySub.copy(isInverted = inv)
                                        val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                        onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                    },
                                    modifier = Modifier.scale(0.85f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val updatedSub = primarySub.copy(autoMask = !primarySub.autoMask)
                                    val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                    onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto Mask (Edge Refine)",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Guided filter snaps brush edges on stroke end",
                                    color = Color(0xFF9A9AA2),
                                    fontSize = 10.sp
                                )
                            }
                            SpectrumSwitch(
                                checked = primarySub.autoMask,
                                onCheckedChange = { enabled ->
                                    val updatedSub = primarySub.copy(autoMask = enabled)
                                    val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                    onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                },
                                modifier = Modifier.scale(0.85f)
                            )
                        }
                        HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                is SubMask.LinearGradient, is SubMask.RadialGradient, is SubMask.AISky, is SubMask.AIBackground -> {
                    // Note: Subject Invert toggle removed above Amount slider per tasklist (still available in layer 3-dot menu)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = getSubMaskDisplayName(primarySub).uppercase(),
                            color = Color(0xFFC0C0C4),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Invert", color = Color(0xFFAAAAAA), fontSize = 11.sp)
                            Spacer(Modifier.width(6.dp))
                            SpectrumSwitch(
                                checked = primarySub.isInverted,
                                onCheckedChange = { inv ->
                                    val updatedSub = when (primarySub) {
                                        is SubMask.LinearGradient -> primarySub.copy(isInverted = inv)
                                        is SubMask.RadialGradient -> primarySub.copy(isInverted = inv)
                                        is SubMask.AISky -> primarySub.copy(isInverted = inv)
                                        is SubMask.AIBackground -> primarySub.copy(isInverted = inv)
                                        else -> primarySub
                                    }
                                    val updatedSubs = currentLayer.subMasks.toMutableList().apply { set(targetSubIdx, updatedSub) }
                                    onUpdateLayerAdjustments(currentLayer.copy(subMasks = updatedSubs))
                                },
                                modifier = Modifier.scale(0.85f)
                            )
                        }
                    }
                }
                else -> {}
            }
        }

        Text(
            text = currentCategory.title.uppercase(),
            color = Color(0xFFB8B8BE),
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        HorizontalDivider(color = Color(0xFF323236), thickness = 0.8.dp)

        // Mask Layer Master Amount Slider (0..200%, scales overall mask opacity/strength like Lightroom)
        RampedSlider(
            label = "Amount",
            value = activeLayer.opacity * 100f,
            minVal = 0f,
            maxVal = 200f,
            defaultValue = 100f,
            isBipolar = false,
            formatPattern = "%.0f",
            onValueChange = { pct ->
                onUpdateLayerAdjustments(currentLayer.copy(opacity = (pct / 100f).coerceIn(0f, 2f)))
            }
        )

        if (showCategoryTabs) {
        // 3. Category Header & Tab Selector Strip (Light | Color | Effects | Detail | Optics)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LocalAdjustmentCategory.values().forEach { cat ->
                val isCatSelected = cat == currentCategory
                Text(
                    text = cat.title.uppercase(),
                    color = if (isCatSelected) SpectrumBlue else Color(0xFF8E8E8E),
                    fontSize = 11.sp,
                    fontWeight = if (isCatSelected) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier
                        .clickable {
                            currentCategory = cat
                            onCategorySelected(cat)
                        }
                        .padding(vertical = 4.dp)
                )
            }
        }
    }

        // 4. 5 Local Adjustment Categories with Sliders
        when (currentCategory) {
            LocalAdjustmentCategory.LIGHT -> {
                // Exposure (-3 to +3 EV)
                RampedSlider(
                    label = "Exposure",
                    value = activeLayer.localAdjustments.exposure,
                    minVal = -3.0f,
                    maxVal = 3.0f,
                    defaultValue = 0f,
                    unitSuffix = "EV",
                    formatPattern = "%.2f",
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(exposure = v))
                        )
                    }
                )
                // Contrast (-100 to +100)
                RampedSlider(
                    label = "Contrast",
                    value = activeLayer.localAdjustments.contrast,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(contrast = v))
                        )
                    }
                )
                // Highlights (-100 to +100)
                RampedSlider(
                    label = "Highlights",
                    value = activeLayer.localAdjustments.highlights,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(highlights = v))
                        )
                    }
                )
                // Shadows (-100 to +100)
                RampedSlider(
                    label = "Shadows",
                    value = activeLayer.localAdjustments.shadows,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(shadows = v))
                        )
                    }
                )
                // Whites (-100 to +100)
                RampedSlider(
                    label = "Whites",
                    value = activeLayer.localAdjustments.whites,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(whites = v))
                        )
                    }
                )
                // Blacks (-100 to +100)
                RampedSlider(
                    label = "Blacks",
                    value = activeLayer.localAdjustments.blacks,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(blacks = v))
                        )
                    }
                )

                // Local Tone Curve (matches Lightroom v11.8.15 per-mask Tone Curve)
                var showLocalCurve by remember(activeLayer.id) { mutableStateOf(false) }
                val hasLocalCurve = activeLayer.curves != com.cleanlr.model.ToneCurves.default()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (showLocalCurve) Color(0xFF28282C) else Color(0xFF1E1E21))
                        .border(0.8.dp, if (hasLocalCurve) SpectrumBlue else Color(0xFF333338), RoundedCornerShape(8.dp))
                        .clickable { showLocalCurve = !showLocalCurve }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_curve),
                            contentDescription = "Local Tone Curve",
                            tint = if (hasLocalCurve) SpectrumBlue else Color(0xFFB0B0B6),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (hasLocalCurve) "Tone Curve (Modified)" else "Tone Curve",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (hasLocalCurve) {
                            Text(
                                text = "Reset",
                                color = SpectrumBlue,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    onUpdateLayerAdjustments(
                                        activeLayer.copy(curves = com.cleanlr.model.ToneCurves.default())
                                    )
                                }
                            )
                        }
                        Text(
                            text = if (showLocalCurve) "Hide" else "Edit",
                            color = Color(0xFF8E8E94),
                            fontSize = 11.5.sp
                        )
                    }
                }
                if (showLocalCurve) {
                    com.cleanlr.ui.components.ToneCurveWidget(
                        curves = activeLayer.curves,
                        onCurveChanged = { nextCurves ->
                            onUpdateLayerAdjustments(activeLayer.copy(curves = nextCurves))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                            .padding(top = 6.dp)
                    )
                }
            }

            LocalAdjustmentCategory.COLOR -> {
                // Temp (blue-amber gradient track, Screenshot 201109)
                val tempOffset = if (activeLayer.localAdjustments.temperature in -100f..100f) {
                    activeLayer.localAdjustments.temperature
                } else {
                    ((activeLayer.localAdjustments.temperature - 5500f) / 45f).coerceIn(-100f, 100f)
                }
                RampedSlider(
                    label = "Temp",
                    value = tempOffset,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = true,
                    trackBrush = Brush.horizontalGradient(
                        listOf(Color(0xFF3B72FF), Color(0xFF666666), Color(0xFFFFAA3B))
                    ),
                    onValueChange = { v ->
                        val newKelvin = 5500f + v * 45f
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(temperature = newKelvin))
                        )
                    }
                )

                // Tint (green-magenta gradient track, Screenshot 201109)
                RampedSlider(
                    label = "Tint",
                    value = activeLayer.localAdjustments.tint.coerceIn(-100f, 100f),
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = true,
                    trackBrush = Brush.horizontalGradient(
                        listOf(Color(0xFF2ECC71), Color(0xFF666666), Color(0xFFE02B8A))
                    ),
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(tint = v))
                        )
                    }
                )

                // Saturation (-100 to +100)
                RampedSlider(
                    label = "Saturation",
                    value = activeLayer.localAdjustments.saturation,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(localAdjustments = activeLayer.localAdjustments.copy(saturation = v))
                        )
                    }
                )

                // Hue (rainbow gradient track, Screenshot 201109)
                RampedSlider(
                    label = "Hue",
                    value = activeLayer.localHue,
                    minVal = 0.0f,
                    maxVal = 360.0f,
                    defaultValue = 0.0f,
                    isBipolar = false,
                    formatPattern = "%.1f",
                    trackBrush = Brush.horizontalGradient(
                        listOf(
                            Color.Red, Color.Yellow, Color.Green, Color.Cyan,
                            Color.Blue, Color.Magenta, Color.Red
                        )
                    ),
                    onValueChangeStart = {
                        hueDragAnchor = currentLayer.localHue
                        hueDragStartNs = System.nanoTime()
                    },
                    onValueChange = { v ->
                        val layer = currentLayer
                        val isInstantJump = (System.nanoTime() - hueDragStartNs) < 2_000_000L &&
                            kotlin.math.abs(v - hueDragAnchor) > 2.0f
                        val effective = if (layer.localHueFine && !isInstantJump) {
                            hueDragAnchor + (v - hueDragAnchor) * 0.5f
                        } else {
                            v
                        }
                        val step = if (layer.localHueFine) 0.1f else 1.0f
                        val snapped = (((effective / step).roundToInt()) * step).coerceIn(0.0f, 360.0f)
                        onUpdateLayerAdjustments(layer.copy(localHue = snapped))
                    }
                )

                // Use Fine Adjustment switch (Screenshot 201109): toggles 0.1° precision scrubbing directly on the Hue slider
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (activeLayer.localHueFine) "Use Fine Adjustment (0.1°)" else "Use Fine Adjustment",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Normal
                    )
                    SpectrumSwitch(
                        checked = activeLayer.localHueFine,
                        onCheckedChange = { fine ->
                            onUpdateLayerAdjustments(currentLayer.copy(localHueFine = fine))
                        }
                    )
                }

                // Color Swatch indicator: Color H:- S:0 (Screenshot 201109)
                val currentSat = activeLayer.localAdjustments.saturation.coerceAtLeast(0f)
                val currentHueVal = activeLayer.localHue.coerceIn(0f, 360f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val hText = if (currentSat > 0f || currentHueVal > 0.05f) {
                        if (activeLayer.localHueFine) String.format(Locale.US, "%.1f", currentHueVal) else "${currentHueVal.roundToInt()}"
                    } else "-"
                    val sText = "${currentSat.roundToInt()}"
                    Text(
                        text = "Color   H:$hText   S:$sText",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Normal
                    )
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(
                                if (currentSat > 0f || currentHueVal > 0.05f) {
                                    val satFrac = if (currentSat > 0f) (currentSat / 100f).coerceIn(0f, 1f) else 0.85f
                                    val hsv = floatArrayOf(currentHueVal % 360f, satFrac, 1.0f)
                                    Color(android.graphics.Color.HSVToColor(hsv))
                                } else {
                                    Color.White
                                }
                            )
                            .border(1.dp, Color(0xFF555555), CircleShape)
                    )
                }

                // Keep local Color Mixer ("Mix") toggleable directly; Grading, Point & Basic tabs removed per tasklist
                var showLocalMix by remember(activeLayer.id) { mutableStateOf(false) }
                val hasHsl = activeLayer.hslAdjustments != com.cleanlr.model.HslAdjustments.default()
                Surface(
                    color = if (showLocalMix) Color(0xFF333339) else Color(0xFF1A1A1D),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.8.dp, if (showLocalMix || hasHsl) SpectrumBlue.copy(alpha = 0.65f) else Color(0xFF34343A)),
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clickable { showLocalMix = !showLocalMix }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_color_mix),
                            contentDescription = "Mix",
                            tint = if (showLocalMix || hasHsl) SpectrumBlue else Color(0xFFBBBBBF),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (hasHsl) "Mix •" else "Mix",
                            color = if (showLocalMix) Color.White else if (hasHsl) SpectrumBlue else Color(0xFFB8B8BE),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (showLocalMix) {
                    com.cleanlr.ui.components.HslMixerPanel(
                        hsl = activeLayer.hslAdjustments,
                        onHslChanged = { nextHsl ->
                            onUpdateLayerAdjustments(activeLayer.copy(hslAdjustments = nextHsl))
                        },
                        onDone = { showLocalMix = false },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            LocalAdjustmentCategory.EFFECTS -> {
                // Texture (-100 to +100)
                RampedSlider(
                    label = "Texture",
                    value = activeLayer.effectsAdjustments.texture,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(effectsAdjustments = activeLayer.effectsAdjustments.copy(texture = v))
                        )
                    }
                )
                // Clarity (-100 to +100)
                RampedSlider(
                    label = "Clarity",
                    value = activeLayer.effectsAdjustments.clarity,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(effectsAdjustments = activeLayer.effectsAdjustments.copy(clarity = v))
                        )
                    }
                )
                // Dehaze (-100 to +100)
                RampedSlider(
                    label = "Dehaze",
                    value = activeLayer.effectsAdjustments.dehaze,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(effectsAdjustments = activeLayer.effectsAdjustments.copy(dehaze = v))
                        )
                    }
                )
            }

            LocalAdjustmentCategory.DETAIL -> {
                // Noise (0 to 100, unipolar, Screenshot 201114)
                RampedSlider(
                    label = "Noise",
                    value = activeLayer.detailAdjustments.luminanceNoise,
                    minVal = 0f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = false,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(detailAdjustments = activeLayer.detailAdjustments.copy(luminanceNoise = v))
                        )
                    }
                )
                // Sharpness (0 to 100, unipolar, Screenshot 201114)
                RampedSlider(
                    label = "Sharpness",
                    value = activeLayer.detailAdjustments.sharpening,
                    minVal = 0f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = false,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(
                            activeLayer.copy(detailAdjustments = activeLayer.detailAdjustments.copy(sharpening = v))
                        )
                    }
                )
            }

            LocalAdjustmentCategory.OPTICS -> {
                // Moiré (0 to 100, unipolar, Screenshot 201117)
                RampedSlider(
                    label = "Moiré",
                    value = activeLayer.moire,
                    minVal = 0f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = false,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(currentLayer.copy(moire = v))
                    }
                )
                // Defringe (0 to 100, unipolar, Screenshot 201117)
                RampedSlider(
                    label = "Defringe",
                    value = activeLayer.defringe,
                    minVal = 0f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = false,
                    onValueChange = { v ->
                        onUpdateLayerAdjustments(currentLayer.copy(defringe = v))
                    }
                )
            }
        }
    }

    // Combine with Mask Sheet (Add, Subtract, Intersect)
    if (showCombineSheet) {
        CombineSubMaskBottomSheet(
            onDismissRequest = { showCombineSheet = false },
            onSelectSubMask = { subMask ->
                when (subMask.combineMode) {
                    MaskCombineMode.ADD -> onAddSubMaskToActive(subMask)
                    MaskCombineMode.SUBTRACT -> onSubtractSubMaskFromActive(subMask)
                    MaskCombineMode.INTERSECT -> onIntersectSubMaskWithActive(subMask)
                }
                showCombineSheet = false
            }
        )
    }
}

/**
 * Combine Sub-Mask Bottom Sheet (Add, Subtract, Intersect)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CombineSubMaskBottomSheet(
    onDismissRequest: () -> Unit,
    onSelectSubMask: (SubMask) -> Unit,
    initialCombineMode: MaskCombineMode = MaskCombineMode.ADD
) {
    var combineMode by remember(initialCombineMode) { mutableStateOf(initialCombineMode) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val view = LocalView.current
    var showMaskHelpDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = LrModalBg,
        contentColor = Color.White,
        dragHandle = { SpectrumSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(vertical = 14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header: Title + Close Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Combine with Mask",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            showMaskHelpDialog = true
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_context_help),
                            contentDescription = "Help",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDismissRequest, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_close),
                            contentDescription = "Close",
                            tint = Color(0xFF8E8E93),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = Color(0xFF282828), thickness = 1.dp)

            // Operation selector tabs: Add | Subtract | Intersect
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    MaskCombineMode.ADD to "+ Add",
                    MaskCombineMode.SUBTRACT to "- Subtract",
                    MaskCombineMode.INTERSECT to "∩ Intersect"
                ).forEach { (mode, label) ->
                    val isSelected = combineMode == mode
                    Surface(
                        color = if (isSelected) spectrum_400_blue else Color(0xFF242428),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, if (isSelected) SpectrumBlue else Color(0xFF38383E)),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { combineMode = mode }
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) Color.White else Color(0xFFCCCCCC),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }

            // Options List
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Group 1: AI Tools (Cloud)
                MaskSheetItem(
                    title = "Select Subject",
                    iconRes = R.drawable.ic_lr_mask_subject,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.AISubject(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Select Sky",
                    iconRes = R.drawable.ic_lr_mask_sky,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.AISky(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Select Background",
                    iconRes = R.drawable.ic_lr_mask_background,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.AIBackground(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Select People",
                    iconRes = R.drawable.ic_lr_mask_people,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.SelectPeople(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Objects",
                    iconRes = R.drawable.ic_lr_mask_objects,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.Objects(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )

                // Divider
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(1.dp)
                            .background(Color(0xFF333333))
                    )
                }

                // Group 2: Manual Tools
                MaskSheetItem(
                    title = "Brush",
                    iconRes = R.drawable.ic_lr_mask_brush,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(SubMask.Brush(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Linear Gradient",
                    iconRes = R.drawable.ic_lr_mask_linear_gradient,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(
                            SubMask.LinearGradient(
                                id = UUID.randomUUID().toString(),
                                startX = 0.5f,
                                startY = 0.18f,
                                endX = 0.5f,
                                endY = 0.62f,
                                combineMode = combineMode
                            )
                        )
                    }
                )
                MaskSheetItem(
                    title = "Radial Gradient",
                    iconRes = R.drawable.ic_lr_mask_radial_gradient,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(SubMask.RadialGradient(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )

                // Divider
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(1.dp)
                            .background(Color(0xFF333333))
                    )
                }

                // Group 3: Range Tools
                MaskSheetItem(
                    title = "Color Range",
                    iconRes = R.drawable.ic_lr_mask_color_range,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(SubMask.ColorRange(id = UUID.randomUUID().toString(), targetHue = 210f, hueTolerance = 30f, feather = 25f, combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Luminance Range",
                    iconRes = R.drawable.ic_lr_mask_luminance_range,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(SubMask.LuminanceRange(id = UUID.randomUUID().toString(), minLuminance = 60f, maxLuminance = 100f, feather = 25f, combineMode = combineMode))
                    }
                )
                MaskSheetItem(
                    title = "Depth Range",
                    iconRes = R.drawable.ic_lr_mask_depth_range,
                    showCloud = true,
                    onClick = {
                        onSelectSubMask(SubMask.DepthRange(id = UUID.randomUUID().toString(), combineMode = combineMode))
                    }
                )
            }
        }
    }

    if (showMaskHelpDialog) {
        MaskToolsHelpDialog(onDismiss = { showMaskHelpDialog = false })
    }
}

// -----------------------------------------------------------------------------
// Task 1: "Create new Mask" Bottom Sheet (CreateNewMaskBottomSheet)
// -----------------------------------------------------------------------------

/**
 * Create New Mask Bottom Sheet exactly matching Reference Screenshot 083730:
 * - Top header with title and help icon (?)
 * - 3 distinct tool categories with rounded dark buttons (#222222):
 *   - Group 1 (AI Cloud): Select Subject, Select Sky, Select Background, Select People, Objects.
 *   - Group 2 (Manual): Brush, Linear Gradient, Radial Gradient.
 *   - Group 3 (Range): Color Range, Luminance Range, Depth Range.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateNewMaskBottomSheet(
    onDismissRequest: () -> Unit,
    onSelectSubMask: (SubMask) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val view = LocalView.current
    var showMaskHelpDialog by remember { mutableStateOf(false) }
    var showSelectPeopleParts by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = LrModalBg,
        contentColor = Color.White,
        dragHandle = { SpectrumSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header Row: "Create new Mask" + crisp white Help Icon (Screenshots 083730 & 201045)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showSelectPeopleParts) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_back_chevron),
                            contentDescription = "Back",
                            tint = Color.White,
                            modifier = Modifier
                                .size(22.dp)
                                .clickable { showSelectPeopleParts = false }
                        )
                    }
                    Text(
                        text = if (showSelectPeopleParts) "Select People" else "Create new Mask",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        showMaskHelpDialog = true
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_context_help),
                        contentDescription = "Help",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            HorizontalDivider(color = Color(0xFF2E2E32), thickness = 0.8.dp)

            if (showSelectPeopleParts) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SELECT_PEOPLE_PARTS.forEach { part ->
                        MaskSheetItem(
                            title = part,
                            iconRes = R.drawable.ic_lr_mask_people,
                            showCloud = true,
                            onClick = {
                                onSelectSubMask(
                                    SubMask.SelectPeople(
                                        id = UUID.randomUUID().toString(),
                                        personPart = part
                                    )
                                )
                            }
                        )
                    }
                }
            } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Group 1: AI (Select Subject, Select Sky, Select Background, Select People, Objects) with cloud icon badge
                MaskSheetItem(
                    title = "Select Subject",
                    iconRes = R.drawable.ic_lr_mask_subject,
                    showCloud = true,
                    onClick = { onSelectSubMask(SubMask.AISubject(id = UUID.randomUUID().toString())) }
                )
                MaskSheetItem(
                    title = "Select Sky",
                    iconRes = R.drawable.ic_lr_mask_sky,
                    showCloud = true,
                    onClick = { onSelectSubMask(SubMask.AISky(id = UUID.randomUUID().toString())) }
                )
                MaskSheetItem(
                    title = "Select Background",
                    iconRes = R.drawable.ic_lr_mask_background,
                    showCloud = true,
                    onClick = { onSelectSubMask(SubMask.AIBackground(id = UUID.randomUUID().toString())) }
                )
                MaskSheetItem(
                    title = "Select People",
                    iconRes = R.drawable.ic_lr_mask_people,
                    showCloud = true,
                    onClick = { showSelectPeopleParts = true }
                )
                MaskSheetItem(
                    title = "Objects",
                    iconRes = R.drawable.ic_lr_mask_objects,
                    showCloud = true,
                    onClick = { onSelectSubMask(SubMask.Objects(id = UUID.randomUUID().toString())) }
                )

                // Centered subtle divider line (Screenshot 083730)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(1.dp)
                            .background(Color(0xFF333333))
                    )
                }

                // Group 2: Manual (Brush, Linear Gradient, Radial Gradient)
                MaskSheetItem(
                    title = "Brush",
                    iconRes = R.drawable.ic_lr_mask_brush,
                    showCloud = false,
                    onClick = { onSelectSubMask(SubMask.Brush(id = UUID.randomUUID().toString())) }
                )
                MaskSheetItem(
                    title = "Linear Gradient",
                    iconRes = R.drawable.ic_lr_mask_linear_gradient,
                    showCloud = false,
                    onClick = {
                        onSelectSubMask(
                            SubMask.LinearGradient(
                                id = UUID.randomUUID().toString(),
                                startX = 0.5f,
                                startY = 0.18f,
                                endX = 0.5f,
                                endY = 0.62f
                            )
                        )
                    }
                )
                MaskSheetItem(
                    title = "Radial Gradient",
                    iconRes = R.drawable.ic_lr_mask_radial_gradient,
                    showCloud = false,
                    onClick = { onSelectSubMask(SubMask.RadialGradient(id = UUID.randomUUID().toString())) }
                )

                // Centered subtle divider line (Screenshot 083730)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(1.dp)
                            .background(Color(0xFF333333))
                    )
                }

                // Group 3: Range (Color Range, Luminance Range, Depth Range)
                MaskSheetItem(
                    title = "Color Range",
                    iconRes = R.drawable.ic_lr_mask_color_range,
                    showCloud = false,
                    onClick = { onSelectSubMask(SubMask.ColorRange(id = UUID.randomUUID().toString(), targetHue = 210f, hueTolerance = 30f, feather = 25f)) }
                )
                MaskSheetItem(
                    title = "Luminance Range",
                    iconRes = R.drawable.ic_lr_mask_luminance_range,
                    showCloud = false,
                    onClick = { onSelectSubMask(SubMask.LuminanceRange(id = UUID.randomUUID().toString(), minLuminance = 60f, maxLuminance = 100f, feather = 25f)) }
                )
                MaskSheetItem(
                    title = "Depth Range",
                    iconRes = R.drawable.ic_lr_mask_depth_range,
                    showCloud = true,
                    onClick = { onSelectSubMask(SubMask.DepthRange(id = UUID.randomUUID().toString())) }
                )
            }
            }
        }
    }

    if (showMaskHelpDialog) {
        MaskToolsHelpDialog(onDismiss = { showMaskHelpDialog = false })
    }
}

/**
 * Individual recessed dark button item for mask creation (Exact Screenshots 083730 & 201045: #111113 card inside #1E1E20 sheet!)
 */
@Composable
private fun MaskSheetItem(
    title: String,
    iconRes: Int,
    showCloud: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = Color(0xFF262629),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(0.6.dp, Color(0xFF343439)),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = title,
                tint = Color(0xFFEAEAEF),
                modifier = Modifier.size(21.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (showCloud) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_cloud_filled),
                    contentDescription = "AI Mask",
                    tint = SpectrumTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_chevron_right),
                    contentDescription = null,
                    tint = Color(0xFF7A7A82),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
