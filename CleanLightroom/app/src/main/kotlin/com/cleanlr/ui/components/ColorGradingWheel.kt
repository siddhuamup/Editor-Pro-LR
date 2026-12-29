package com.cleanlr.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import com.cleanlr.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.model.ColorGrading
import com.cleanlr.model.ColorGradingWheel
import com.cleanlr.ui.theme.*
import kotlin.math.*

/**
 * Tip 252: 4-Way Color Grading Targets (Shadows, Midtones, Highlights, Global)
 */
enum class GradingTarget(val label: String) {
    SHADOWS("Shadows"),
    MIDTONES("Midtones"),
    HIGHLIGHTS("Highlights"),
    GLOBAL("Global")
}

/**
 * ColorGradingWheelWidget — Complete Pro 3-Way & Global Color Grading Wheels
 * Authentic Adobe Lightroom Architecture (Screenshot 083519 & 083543)
 */
@Composable
fun ColorGradingWheelWidget(
    colorGrading: ColorGrading,
    onColorGradingChanged: (ColorGrading) -> Unit,
    onTouchStart: () -> Unit = {},
    onTouchEnd: (actionName: String) -> Unit = {},
    onDone: () -> Unit = {},
    onSwitchToMixer: (() -> Unit)? = null,
    isTatActive: Boolean = false,
    onToggleTat: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var activeTarget by remember { mutableStateOf(GradingTarget.SHADOWS) }
    var is3UpMode by remember { mutableStateOf(false) }
    var isDetailSlidersExpanded by remember { mutableStateOf(false) }

    val activeWheel = when (activeTarget) {
        GradingTarget.SHADOWS -> colorGrading.shadows
        GradingTarget.MIDTONES -> colorGrading.midtones
        GradingTarget.HIGHLIGHTS -> colorGrading.highlights
        GradingTarget.GLOBAL -> colorGrading.global
    }

    fun updateWheelForTarget(target: GradingTarget, newWheel: ColorGradingWheel) {
        val updated = when (target) {
            GradingTarget.SHADOWS -> colorGrading.copy(shadows = newWheel)
            GradingTarget.MIDTONES -> colorGrading.copy(midtones = newWheel)
            GradingTarget.HIGHLIGHTS -> colorGrading.copy(highlights = newWheel)
            GradingTarget.GLOBAL -> colorGrading.copy(global = newWheel)
        }
        onColorGradingChanged(updated)
    }

    fun updateActiveWheel(newWheel: ColorGradingWheel) {
        updateWheelForTarget(activeTarget, newWheel)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Header Bar: "Color Grading" + dark flat "DONE" (Exact match to 083519 / 200814)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Color Grading",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal
            )

            Surface(
                color = LrControlBg,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(0.8.dp, LrHairlineBorder),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        SpectrumHaptics.tap(view)
                        onDone()
                    }
            ) {
                Text(
                    text = "DONE",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }

        // 2. Authentic 4-Target Switcher Row (with Lightroom horizontal swipe between Shadows/Midtones/Highlights/Global)
        var swipeAccumPx by remember { mutableFloatStateOf(0f) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { swipeAccumPx = 0f },
                        onDragEnd = {
                            val threshold = 48.dp.toPx()
                            val targets = GradingTarget.entries
                            val idx = targets.indexOf(activeTarget)
                            if (swipeAccumPx < -threshold && idx < targets.lastIndex) {
                                is3UpMode = false
                                activeTarget = targets[idx + 1]
                                SpectrumHaptics.tick(view)
                            } else if (swipeAccumPx > threshold && idx > 0) {
                                is3UpMode = false
                                activeTarget = targets[idx - 1]
                                SpectrumHaptics.tick(view)
                            }
                            swipeAccumPx = 0f
                        },
                        onHorizontalDrag = { _, dragAmount -> swipeAccumPx += dragAmount }
                    )
                }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GradingTarget.entries.forEachIndexed { idx, target ->
                if (idx == 3) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .width(1.dp)
                            .height(14.dp)
                            .background(Color(0xFF3A3A3E))
                    )
                }
                val isSelected = target == activeTarget && !is3UpMode
                val targetWheel = when (target) {
                    GradingTarget.SHADOWS -> colorGrading.shadows
                    GradingTarget.MIDTONES -> colorGrading.midtones
                    GradingTarget.HIGHLIGHTS -> colorGrading.highlights
                    GradingTarget.GLOBAL -> colorGrading.global
                }
                val isTargetModified = targetWheel.saturation > 0.01f || abs(targetWheel.luminance) > 0.01f
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            SpectrumHaptics.tick(view)
                            is3UpMode = false
                            activeTarget = target
                        }
                        .padding(horizontal = 4.dp, vertical = 3.dp)
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        val r = size.minDimension / 2f
                        when (target) {
                            GradingTarget.SHADOWS -> {
                                drawCircle(
                                    color = if (isSelected) Color.White else Color(0xFF626266),
                                    radius = r * 0.72f,
                                    style = Stroke(width = if (isSelected) 2.6.dp.toPx() else 1.8.dp.toPx())
                                )
                            }
                            GradingTarget.MIDTONES -> {
                                drawCircle(color = Color(0xFF6A6A6E), radius = r * 0.72f)
                                drawCircle(
                                    color = if (isSelected) Color.White else Color(0xFF98989E),
                                    radius = r * 0.72f,
                                    style = Stroke(width = if (isSelected) 2.2.dp.toPx() else 1.4.dp.toPx())
                                )
                            }
                            GradingTarget.HIGHLIGHTS -> {
                                drawCircle(
                                    color = if (isSelected) Color.White else Color(0xFFD8D8DC),
                                    radius = r * 0.72f
                                )
                            }
                            GradingTarget.GLOBAL -> {
                                drawArc(
                                    color = Color(0xFFDCDCE0),
                                    startAngle = -90f,
                                    sweepAngle = 180f,
                                    useCenter = true
                                )
                                drawCircle(
                                    color = if (isSelected) Color.White else Color(0xFF8E8E92),
                                    radius = r * 0.76f,
                                    style = Stroke(width = if (isSelected) 2.dp.toPx() else 1.4.dp.toPx())
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(modifier = Modifier.height(5.dp), contentAlignment = Alignment.Center) {
                        ModifiedAccentDot(visible = isTargetModified, size = 4.5.dp)
                    }
                }
            }

            // Optional compact overview toggle only (kept minimal like Lightroom)
            Box(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .size(26.dp)
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        is3UpMode = !is3UpMode
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_cg_3way_wheels),
                    contentDescription = "Overview Wheels",
                    tint = if (is3UpMode) SpectrumBlue else Color(0xFF727276),
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        if (is3UpMode) {
            val allWheels = listOf(
                listOf(GradingTarget.SHADOWS to colorGrading.shadows, GradingTarget.MIDTONES to colorGrading.midtones),
                listOf(GradingTarget.HIGHLIGHTS to colorGrading.highlights, GradingTarget.GLOBAL to colorGrading.global)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                allWheels.forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        pair.forEach { (target, wheel) ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        activeTarget = target
                                        is3UpMode = false
                                    }
                            ) {
                                Text(
                                    text = target.label,
                                    color = SpectrumTextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                SingleColorGradingWheelCanvas(
                                    wheel = wheel,
                                    diameterDp = 86,
                                    onWheelChanged = { updated -> updateWheelForTarget(target, updated) },
                                    onTouchStart = onTouchStart,
                                    onTouchEnd = { onTouchEnd("${target.label} Wheel") }
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (wheel.saturation > 0.01f) "${wheel.hue.toInt()}° • ${wheel.saturation.toInt()}" else "Neutral",
                                    color = SpectrumTextTertiary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Authentic Centered Wheel + Peeking Next Wheel Carousel (Screenshot 083519 & 200814)
            var isPrecisionHold by remember { mutableStateOf(false) }
            val nextTarget = when (activeTarget) {
                GradingTarget.SHADOWS -> GradingTarget.MIDTONES
                GradingTarget.MIDTONES -> GradingTarget.HIGHLIGHTS
                GradingTarget.HIGHLIGHTS -> GradingTarget.GLOBAL
                GradingTarget.GLOBAL -> GradingTarget.SHADOWS
            }
            val nextWheel = when (nextTarget) {
                GradingTarget.SHADOWS -> colorGrading.shadows
                GradingTarget.MIDTONES -> colorGrading.midtones
                GradingTarget.HIGHLIGHTS -> colorGrading.highlights
                GradingTarget.GLOBAL -> colorGrading.global
            }

            var wheelCarouselDragAccum by remember(activeTarget) { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(166.dp)
                    .pointerInput(activeTarget) {
                        detectHorizontalDragGestures(
                            onDragStart = { wheelCarouselDragAccum = 0f },
                            onDragCancel = { wheelCarouselDragAccum = 0f },
                            onDragEnd = { wheelCarouselDragAccum = 0f },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                wheelCarouselDragAccum += dragAmount
                                val threshold = 48.dp.toPx()
                                if (wheelCarouselDragAccum <= -threshold) {
                                    wheelCarouselDragAccum = 0f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    activeTarget = nextTarget
                                } else if (wheelCarouselDragAccum >= threshold) {
                                    wheelCarouselDragAccum = 0f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    activeTarget = when (activeTarget) {
                                        GradingTarget.SHADOWS -> GradingTarget.GLOBAL
                                        GradingTarget.MIDTONES -> GradingTarget.SHADOWS
                                        GradingTarget.HIGHLIGHTS -> GradingTarget.MIDTONES
                                        GradingTarget.GLOBAL -> GradingTarget.HIGHLIGHTS
                                    }
                                }
                            }
                        )
                    }
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .wrapContentWidth(unbounded = true)
                        .offset(x = 64.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SingleColorGradingWheelCanvas(
                        wheel = activeWheel,
                        diameterDp = 158,
                        precisionScale = if (isPrecisionHold) 0.4f else 1f,
                        onWheelChanged = { updated -> updateActiveWheel(updated) },
                        onTouchStart = onTouchStart,
                        onTouchEnd = { onTouchEnd("${activeTarget.label} Wheel") }
                    )

                    Spacer(Modifier.width(4.dp))

                    // Fine-tune dot toggle right of center wheel (matches Screenshot 083519)
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                isPrecisionHold = !isPrecisionHold
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(if (isPrecisionHold) SpectrumBlue else Color(0xFF7D7D82))
                        )
                    }

                    Spacer(Modifier.width(42.dp))

                    // Peeking right-side wheel (tap or swipe advances target!)
                    Box(
                        modifier = Modifier
                            .size(144.dp)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                activeTarget = nextTarget
                            }
                    ) {
                        SingleColorGradingWheelCanvas(
                            wheel = nextWheel,
                            diameterDp = 144,
                            dimmedAlpha = 0.42f,
                            interactive = false,
                            onWheelChanged = {},
                            onTouchStart = {},
                            onTouchEnd = {}
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            isDetailSlidersExpanded = !isDetailSlidersExpanded
                        }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${activeTarget.label}   •••",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_back_chevron),
                        contentDescription = if (isDetailSlidersExpanded) "Hide extra sliders" else "Show Blending and Balance",
                        tint = if (isDetailSlidersExpanded) SpectrumBlue else Color(0xFFB4B4B8),
                        modifier = Modifier
                            .size(15.dp)
                            .rotate(if (isDetailSlidersExpanded) -90f else 0f)
                    )
                }

                // Live Hue & Sat Readout matching 083519 ("Hue  0   Sat  0")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            isDetailSlidersExpanded = !isDetailSlidersExpanded
                        }
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    Text(
                        text = "Hue  ${activeWheel.hue.toInt()}°    Sat  ${activeWheel.saturation.toInt()}",
                        color = Color(0xFFC8C8CE),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                // Authentic Lightroom H-S-L slider order (Hue -> Saturation -> Luminance)
                AnimatedVisibility(visible = isDetailSlidersExpanded) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        RampedSlider(
                            label = "Hue",
                            value = activeWheel.hue,
                            minVal = 0f,
                            maxVal = 360f,
                            defaultValue = 0f,
                            isBipolar = false,
                            formatPattern = "%.0f°",
                            onValueChangeStart = onTouchStart,
                            onValueChange = { updateActiveWheel(activeWheel.copy(hue = it)) },
                            onValueChangeEnd = { onTouchEnd("${activeTarget.label} Hue") }
                        )
                        RampedSlider(
                            label = "Saturation",
                            value = activeWheel.saturation,
                            minVal = 0f,
                            maxVal = 100f,
                            defaultValue = 0f,
                            isBipolar = false,
                            formatPattern = "%.0f",
                            onValueChangeStart = onTouchStart,
                            onValueChange = { updateActiveWheel(activeWheel.copy(saturation = it)) },
                            onValueChangeEnd = { onTouchEnd("${activeTarget.label} Saturation") }
                        )
                    }
                }

                RampedSlider(
                    label = "Luminance",
                    value = activeWheel.luminance,
                    minVal = -100f,
                    maxVal = 100f,
                    defaultValue = 0f,
                    isBipolar = true,
                    onValueChangeStart = onTouchStart,
                    onValueChange = { updateActiveWheel(activeWheel.copy(luminance = it)) },
                    onValueChangeEnd = { onTouchEnd("${activeTarget.label} Luminance") }
                )

                // Blending & Balance always visible per Lightroom Mobile parity
                if (activeTarget != GradingTarget.GLOBAL) {
                    RampedSlider(
                        label = "Blending",
                        value = colorGrading.blending,
                        minVal = 0f,
                        maxVal = 100f,
                        defaultValue = 50f,
                        isBipolar = false,
                        onValueChangeStart = onTouchStart,
                        onValueChange = { onColorGradingChanged(colorGrading.copy(blending = it)) },
                        onValueChangeEnd = { onTouchEnd("Grading Blending") }
                    )
                    RampedSlider(
                        label = "Balance",
                        value = colorGrading.balance,
                        minVal = -100f,
                        maxVal = 100f,
                        defaultValue = 0f,
                        isBipolar = true,
                        onValueChangeStart = onTouchStart,
                        onValueChange = { onColorGradingChanged(colorGrading.copy(balance = it)) },
                        onValueChangeEnd = { onTouchEnd("Grading Balance") }
                    )
                }
            }
        }
    }
}
/**
 * Dedicated Canvas for a Single Color Grading Wheel
 * Authentic Lightroom appearance: bright vivid spectrum sweep fading into clean neutral gray center
 * and white double-ring reticle puck.
 */
@Composable
fun SingleColorGradingWheelCanvas(
    wheel: ColorGradingWheel,
    diameterDp: Int,
    onWheelChanged: (ColorGradingWheel) -> Unit,
    onTouchStart: () -> Unit = {},
    onTouchEnd: () -> Unit = {},
    dimmedAlpha: Float = 1f,
    precisionScale: Float = 1f,
    interactive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val currentWheel by rememberUpdatedState(wheel)
    var cachedHue by remember { mutableFloatStateOf(wheel.hue) }

    Box(
        modifier = modifier
            .size(diameterDp.dp)
            .then(
                if (interactive) {
                    Modifier
                        .pointerInput(diameterDp, precisionScale) {
                            detectTapGestures(
                                onDoubleTap = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onTouchStart()
                                    onWheelChanged(currentWheel.copy(saturation = 0f))
                                    onTouchEnd()
                                }
                            )
                        }
                        .pointerInput(diameterDp, precisionScale) {
                            detectDragGestures(
                                onDragStart = { onTouchStart() },
                                onDragEnd = { onTouchEnd() },
                                onDragCancel = { onTouchEnd() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    val cx = w / 2f
                                    val cy = h / 2f
                                    val radius = min(cx, cy) - 4.dp.toPx()

                                    if (precisionScale < 0.9f) {
                                        // Precision micro-step relative dragging
                                        val curAng = Math.toRadians(currentWheel.hue.toDouble())
                                        val curR = (currentWheel.saturation / 100f).coerceIn(0f, 1f).pow(1.0f / 1.3f) * radius
                                        val nx = (curR * cos(curAng).toFloat() + dragAmount.x * precisionScale)
                                        val ny = (curR * sin(curAng).toFloat() + dragAmount.y * precisionScale)
                                        val nDist = hypot(nx.toDouble(), ny.toDouble()).toFloat().coerceAtMost(radius)
                                        val sat = if (nDist < 3.dp.toPx()) 0f else (nDist / radius).coerceIn(0f, 1f).pow(1.3f) * 100f
                                        var ang = atan2(ny.toDouble(), nx.toDouble())
                                        if (ang < 0) ang += 2 * Math.PI
                                        onWheelChanged(currentWheel.copy(hue = Math.toDegrees(ang).toFloat(), saturation = sat))
                                    } else {
                                        val dx = change.position.x - cx
                                        val dy = change.position.y - cy
                                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtMost(radius)

                                        if (dist < 4.dp.toPx()) {
                                            onWheelChanged(currentWheel.copy(saturation = 0f))
                                        } else {
                                            val normalizedDist = (dist / radius).coerceIn(0f, 1f)
                                            val sat = normalizedDist.pow(1.3f) * 100f
                                            var angleRad = atan2(dy.toDouble(), dx.toDouble())
                                            if (angleRad < 0) angleRad += 2 * Math.PI
                                            val hueDeg = Math.toDegrees(angleRad).toFloat()
                                            cachedHue = hueDeg
                                            onWheelChanged(currentWheel.copy(hue = hueDeg, saturation = sat))
                                        }
                                    }
                                }
                            )
                        }
                } else {
                    Modifier
                }
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = min(cx, cy) - 4.dp.toPx()

            val sweepColors = listOf(
                Color.Red, Color.Yellow, Color.Green,
                Color.Cyan, Color.Blue, Color.Magenta, Color.Red
            )
            drawCircle(
                brush = Brush.sweepGradient(sweepColors, Offset(cx, cy)),
                radius = radius,
                center = Offset(cx, cy),
                alpha = 0.96f * dimmedAlpha
            )

            // Clean light neutral center gradient matching Lightroom wheel aesthetic
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFE0E0E4), Color(0x88CCCCCC), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = radius * 0.92f
                ),
                radius = radius,
                center = Offset(cx, cy),
                alpha = dimmedAlpha
            )

            val isWheelActive = currentWheel.saturation > 0.01f
            val angleRad = Math.toRadians(currentWheel.hue.toDouble())
            val normalizedSat = (currentWheel.saturation / 100f).coerceIn(0f, 1f)
            val visualDist = (normalizedSat.pow(1.0f / 1.3f) * radius).coerceAtMost(radius)
            val puckX = (cx + visualDist * cos(angleRad).toFloat()).coerceIn(cx - radius, cx + radius)
            val puckY = (cy + visualDist * sin(angleRad).toFloat()).coerceIn(cy - radius, cy + radius)

            val puckFill = if (isWheelActive) {
                Color.hsl((currentWheel.hue % 360f), (currentWheel.saturation / 100f).coerceIn(0f, 1f), 0.52f)
            } else {
                Color.White
            }

            if (dimmedAlpha > 0.7f) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = 9.5.dp.toPx(),
                    center = Offset(puckX, puckY)
                )
                drawCircle(
                    color = puckFill,
                    radius = 8.5.dp.toPx(),
                    center = Offset(puckX, puckY)
                )
                drawCircle(
                    color = Color(0xFF646468),
                    radius = 8.5.dp.toPx(),
                    center = Offset(puckX, puckY),
                    style = Stroke(width = 1.2.dp.toPx())
                )
                drawCircle(
                    color = if (isWheelActive) Color.White else Color(0xFF5C5C60),
                    radius = 2.dp.toPx(),
                    center = Offset(puckX, puckY)
                )
            }
        }
    }
}
