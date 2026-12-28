package com.cleanlr.ui.theme

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * StudioRAW / CleanLightroom Pro Darkroom UI Polish & Detailing Kit.
 *
 * Centralizes micro-interaction motion curves, haptic tokens, specular hairline borders,
 * darkroom surface hierarchy, tabular numeric readouts, and theme-reactive active indicators
 * (supports both StudioRAW Teal and Lightroom Blue without altering any existing SVG icons).
 */
object SpectrumMotion {
    const val MicroFadeMs = 120
    const val StandardTransitionMs = 180
    const val SliderResetMs = 150
    const val SheetExpandMs = 240

    val SnappySpring = spring<Float>(
        dampingRatio = 0.72f,
        stiffness = 780f
    )

    val TactileThumbSpring = spring<Float>(
        dampingRatio = 0.65f,
        stiffness = 820f
    )

    val GentlePanelSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val FastEase = tween<Float>(
        durationMillis = SliderResetMs,
        easing = FastOutSlowInEasing
    )
}

object SpectrumSpacing {
    val PanelHorizontal: Dp = 16.dp
    val SectionGap: Dp = 12.dp
    val ControlGap: Dp = 8.dp
    val MicroGap: Dp = 4.dp
    val MinTouchTarget: Dp = 44.dp
    val HairlineWidth: Dp = 0.8.dp
    val FocusRingWidth: Dp = 1.5.dp
}

object SpectrumHaptics {
    fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    fun tick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun endpoint(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
}

/**
 * Draws a crisp 1px specular highlight along the top edge of elevated darkroom sheets/modals,
 * giving physical glass-and-aluminum separation over OLED pure-black canvas backgrounds.
 */
fun Modifier.darkroomTopRim(
    rimColor: Color = SpectrumTopHighlight.copy(alpha = 0.55f)
): Modifier = this.drawWithContent {
    drawContent()
    drawLine(
        color = rimColor,
        start = Offset(0f, 0.5f),
        end = Offset(size.width, 0.5f),
        strokeWidth = 1f
    )
}

/**
 * Elevated darkroom card surface with consistent hairline border and optional active accent ring.
 */
fun Modifier.darkroomCardSurface(
    shape: Shape = RoundedCornerShape(10.dp),
    isSelected: Boolean = false,
    backgroundColor: Color = Color(0xFF1E1E21)
): Modifier = this
    .clip(shape)
    .background(backgroundColor, shape)
    .border(
        width = if (isSelected) 1.2.dp else SpectrumSpacing.HairlineWidth,
        color = if (isSelected) SpectrumBlue else SpectrumCardBorder,
        shape = shape
    )

/**
 * Floating darkroom pill surface for loupes, precision indicators, and transient HUD readouts.
 */
fun Modifier.darkroomFloatingPill(
    isAccent: Boolean = false
): Modifier = this
    .clip(RoundedCornerShape(999.dp))
    .background(Color(0xE6141416), RoundedCornerShape(999.dp))
    .border(
        width = 0.9.dp,
        color = if (isAccent) SpectrumBlue.copy(alpha = 0.85f) else SpectrumToastBorder,
        shape = RoundedCornerShape(999.dp)
    )

/**
 * Animated theme-reactive modification dot (appears beside modified sliders, wheels, and tabs).
 */
@Composable
fun ModifiedAccentDot(
    visible: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 5.dp
) {
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = SpectrumMotion.SnappySpring,
        label = "modifiedDotScale"
    )
    if (scale > 0.02f) {
        Box(
            modifier = modifier
                .size(size)
                .scale(scale)
                .clip(CircleShape)
                .background(SpectrumActiveDot)
        )
    }
}

/**
 * Compact darkroom tabular readout pill (e.g., EV, ISO, Kelvin, Zoom %, Delta).
 */
@Composable
fun SpectrumReadoutPill(
    text: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) SpectrumBlue else SpectrumCardBorder,
        animationSpec = tween(SpectrumMotion.MicroFadeMs),
        label = "readoutPillBorder"
    )
    Surface(
        color = if (highlighted) SpectrumAccentContainer else Color(0xFF1A1A1D),
        shape = RoundedCornerShape(5.dp),
        border = BorderStroke(0.75.dp, borderColor),
        modifier = modifier
    ) {
        Text(
            text = text,
            color = if (highlighted) Color.White else SpectrumTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
