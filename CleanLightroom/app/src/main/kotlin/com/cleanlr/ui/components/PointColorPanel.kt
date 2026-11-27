package com.cleanlr.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.model.PointColorAdjustments
import com.cleanlr.model.PointColorSwatch
import com.cleanlr.ui.theme.SpectrumBlue
import com.cleanlr.ui.theme.SpectrumSurface
import com.cleanlr.ui.theme.SpectrumTextPrimary
import com.cleanlr.ui.theme.SpectrumTextSecondary

/**
 * Authentic Lightroom Mobile Point Color panel:
 * Eyedropper color sampling + 3D Hue/Saturation/Luminance shift + Range span + Visualize Range.
 */
@Composable
fun PointColorPanel(
    pointColor: PointColorAdjustments,
    onPointColorChanged: (PointColorAdjustments) -> Unit,
    isSampling: Boolean,
    onToggleSampling: () -> Unit,
    visualizeRange: Boolean,
    onToggleVisualizeRange: () -> Unit,
    onTouchStart: () -> Unit = {},
    onTouchEnd: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val swatches = pointColor.swatches
    val activeIdx = pointColor.activeIndex.coerceIn(0, (swatches.size - 1).coerceAtLeast(0))
    val activeSwatch: PointColorSwatch? = swatches.getOrNull(activeIdx)

    fun updateActiveSwatch(transform: (PointColorSwatch) -> PointColorSwatch) {
        if (activeSwatch == null) return
        val next = swatches.mapIndexed { idx, sw -> if (idx == activeIdx) transform(sw) else sw }
        onPointColorChanged(pointColor.copy(swatches = next))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Row 1: Eyedropper + Sampled Color Swatches + Visualize Range toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = if (isSampling) SpectrumBlue else Color(0xFF28282A),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, if (isSampling) SpectrumBlue else Color(0xFF4A4A4E)),
                    modifier = Modifier
                        .size(34.dp)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onToggleSampling()
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_color_target_tool),
                            contentDescription = "Sample Point Color",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                swatches.forEachIndexed { idx, sw ->
                    val swatchColor = Color.hsv(
                        hue = sw.sourceHue.coerceIn(0f, 360f),
                        saturation = sw.sourceSaturation.coerceIn(0.15f, 1f),
                        value = sw.sourceLuminance.coerceIn(0.25f, 1f)
                    )
                    val isSel = idx == activeIdx
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (isSel) 2.2.dp else 1.dp,
                                color = if (isSel) Color.White else Color(0xFF555558),
                                shape = CircleShape
                            )
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onPointColorChanged(pointColor.copy(activeIndex = idx))
                            }
                    )
                }

                if (swatches.isEmpty()) {
                    Text(
                        text = if (isSampling) "Tap any color on photo" else "Tap eyedropper to pick color",
                        color = if (isSampling) SpectrumBlue else SpectrumTextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Visualize", color = SpectrumTextSecondary, fontSize = 11.sp)
                SpectrumToggleSwitch(
                    checked = visualizeRange,
                    onCheckedChange = { onToggleVisualizeRange() }
                )
                if (activeSwatch != null) {
                    IconButton(
                        onClick = {
                            val remaining = swatches.filterIndexed { i, _ -> i != activeIdx }
                            onPointColorChanged(
                                PointColorAdjustments(
                                    swatches = remaining,
                                    activeIndex = (activeIdx - 1).coerceAtLeast(0)
                                )
                            )
                            onTouchEnd("Delete Point Color")
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_close),
                            contentDescription = "Remove swatch",
                            tint = Color(0xFFB0B0B4),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        if (activeSwatch != null) {
            val baseHue = activeSwatch.sourceHue
            val hueBrush = Brush.horizontalGradient(
                listOf(
                    Color.hsv((baseHue + 300f) % 360f, 0.8f, 0.9f),
                    Color.hsv(baseHue, 0.8f, 0.9f),
                    Color.hsv((baseHue + 60f) % 360f, 0.8f, 0.9f)
                )
            )
            val satBrush = Brush.horizontalGradient(
                listOf(Color.Gray, Color.hsv(baseHue, 1f, 0.9f))
            )
            val lumBrush = Brush.horizontalGradient(
                listOf(Color.Black, Color.hsv(baseHue, activeSwatch.sourceSaturation, 1f), Color.White)
            )

            RampedSlider(
                label = "Hue Shift",
                value = activeSwatch.hueShift,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                trackBrush = hueBrush,
                formatPattern = "%+.0f",
                onValueChangeStart = onTouchStart,
                onValueChange = { v -> updateActiveSwatch { it.copy(hueShift = v) } },
                onValueChangeEnd = { onTouchEnd("Point Hue Shift") }
            )
            RampedSlider(
                label = "Saturation Shift",
                value = activeSwatch.saturationShift,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                trackBrush = satBrush,
                formatPattern = "%+.0f",
                onValueChangeStart = onTouchStart,
                onValueChange = { v -> updateActiveSwatch { it.copy(saturationShift = v) } },
                onValueChangeEnd = { onTouchEnd("Point Saturation") }
            )
            RampedSlider(
                label = "Luminance Shift",
                value = activeSwatch.luminanceShift,
                minVal = -100f,
                maxVal = 100f,
                defaultValue = 0f,
                isBipolar = true,
                trackBrush = lumBrush,
                formatPattern = "%+.0f",
                onValueChangeStart = onTouchStart,
                onValueChange = { v -> updateActiveSwatch { it.copy(luminanceShift = v) } },
                onValueChangeEnd = { onTouchEnd("Point Luminance") }
            )
            RampedSlider(
                label = "Range",
                value = activeSwatch.range,
                minVal = 5f,
                maxVal = 100f,
                defaultValue = 50f,
                isBipolar = false,
                formatPattern = "%.0f",
                onValueChangeStart = onTouchStart,
                onValueChange = { v -> updateActiveSwatch { it.copy(range = v) } },
                onValueChangeEnd = { onTouchEnd("Point Range") }
            )
        } else {
            Surface(
                color = SpectrumSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.8.dp, Color(0xFF333336)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onToggleSampling()
                    }
            ) {
                Text(
                    text = if (isSampling) "Eyedropper active — tap a color on the canvas" else "Tap the eyedropper above to select a target color on your photo",
                    color = SpectrumTextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}
