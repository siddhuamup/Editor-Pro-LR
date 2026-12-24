package com.cleanlr.ui.editor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.ui.components.SpectrumSheetDragHandle
import com.cleanlr.ui.theme.*

data class ContextualHelpTopic(
    val id: String,
    val title: String,
    val subtitle: String,
    val steps: List<String>
)

private val DEFAULT_HELP_TOPICS = listOf(
    ContextualHelpTopic(
        id = "remove",
        title = "Generative AI Remove",
        subtitle = "On-device LaMa FP16 + Cloud FLUX / 3 Variations",
        steps = listOf(
            "1. Paint over unwanted objects or people on the photo.",
            "2. Enable 'Detect objects' for automatic MobileSAM edge snapping.",
            "3. Tap 'Remove' to generate 3 selectable variations (Option 1–3)."
        )
    ),
    ContextualHelpTopic(
        id = "blur",
        title = "Lens Blur & Depth Refine",
        subtitle = "16-bit DepthAnything V2 + Focus/Blur Brushes",
        steps = listOf(
            "1. Adjust Blur Amount & Bokeh shape (Circle, Bubble, 5-Blade, Ring, Cat Eye).",
            "2. Tap 'Refine' and paint with Focus or Blur brush to fix foreground/background edges.",
            "3. Toggle 'Visualize Depth' to inspect the 16-bit depth map."
        )
    ),
    ContextualHelpTopic(
        id = "masking",
        title = "AI & Range Masking",
        subtitle = "Subject, Sky, Background, Color/Luminance/Depth Range",
        steps = listOf(
            "1. Tap '+' to add Subject, Sky, Background, Brush, or Gradient masks.",
            "2. Long-press the Eye icon to switch Ruby, Green, Blue, or White-on-Black overlays.",
            "3. Use the master Amount slider (0–200) to scale all local adjustments at once."
        )
    ),
    ContextualHelpTopic(
        id = "hdr",
        title = "HDR & Tone Curve",
        subtitle = "10-bit Wide-Gamut / Soft-Shoulder Tone Mapping",
        steps = listOf(
            "1. Tap 'HDR' in Light to edit in wide-range HDR (+1.00 to +4.00 EV).",
            "2. Enable 'Visualize HDR' to see false-color EV stops above SDR white.",
            "3. Tap 'Curve' to drag RGB, Red, Green, or Blue spline knots directly over the photo."
        )
    ),
    ContextualHelpTopic(
        id = "grading",
        title = "Color Grading Wheels",
        subtitle = "Shadows, Midtones, Highlights & Global",
        steps = listOf(
            "1. Switch targets using the top circular icons or tap the peeking right wheel.",
            "2. Drag inside the wheel for Hue & Saturation; tap the dot toggle for fine precision.",
            "3. Adjust Luminance directly below or expand '•••' for Blending & Balance."
        )
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextualToolHelpSheet(
    initialTopicId: String = "remove",
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTopic by remember(initialTopicId) {
        mutableStateOf(DEFAULT_HELP_TOPICS.firstOrNull { it.id == initialTopicId } ?: DEFAULT_HELP_TOPICS.first())
    }
    val pulse by rememberInfiniteTransition(label = "helpPulse").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "helpPulseVal"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SpectrumSurface,
        contentColor = SpectrumTextPrimary,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = { SpectrumSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Contextual Tool Guide", color = SpectrumTextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(painter = painterResource(R.drawable.ic_lr_close), contentDescription = "Close", tint = SpectrumTextSecondary, modifier = Modifier.size(16.dp))
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 8.dp)
            ) {
                items(DEFAULT_HELP_TOPICS) { topic ->
                    val isSel = topic.id == selectedTopic.id
                    Surface(
                        color = if (isSel) spectrum_400_blue else SpectrumElevated,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, if (isSel) SpectrumBlue else SpectrumBorder),
                        modifier = Modifier.clickable { selectedTopic = topic }
                    ) {
                        Text(
                            text = topic.title,
                            color = SpectrumTextPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Animated visual preview box matching main darkroom surface tokens
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(116.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SpectrumElevated),
                contentAlignment = Alignment.Center
            ) {
                val accentActive = SpectrumBlue
                val accentPrimary = spectrum_400_blue
                Canvas(modifier = Modifier.matchParentSize()) {
                    val c = Offset(size.width * 0.5f, size.height * 0.5f)
                    drawCircle(
                        color = accentActive.copy(alpha = 0.25f + 0.35f * pulse),
                        radius = 34.dp.toPx() * (0.85f + 0.2f * pulse),
                        center = c,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = accentPrimary.copy(alpha = 0.35f),
                        radius = 18.dp.toPx(),
                        center = c
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(selectedTopic.title, color = SpectrumTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(selectedTopic.subtitle, color = SpectrumTextSecondary, fontSize = 12.sp)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                selectedTopic.steps.forEach { step ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(SpectrumBlue)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(step, color = SpectrumTextPrimary.copy(alpha = 0.88f), fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
