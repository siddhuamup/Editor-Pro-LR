package com.cleanlr.ui.editor

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.engine.OpticsProfileDatabase
import com.cleanlr.model.OpticsAdjustments
import com.cleanlr.ui.components.RampedSlider
import com.cleanlr.ui.components.spectrumMenuSurface
import com.cleanlr.ui.theme.*

/**
 * Shared AI Denoise card for Detail -> Noise in both portrait and landscape panels.
 * Uses a Lightroom-style Toggle Button (ON/OFF) to enable/restore AI Denoise directly.
 */
@Composable
internal fun AiDenoiseControlCard(
    isProcessing: Boolean,
    canRestore: Boolean,
    onApplyDenoise: (Float) -> Unit,
    onRestoreOriginal: () -> Unit,
    onTouchStart: () -> Unit,
    onTouchEnd: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var aiAmount by remember { mutableFloatStateOf(50f) }
    var isDenoiseEnabled by remember(canRestore) { mutableStateOf(canRestore) }

    Surface(
        color = Color(0xFF1B1B1E),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(0.9.dp, if (isDenoiseEnabled) SpectrumBlue.copy(alpha = 0.72f) else com.cleanlr.ui.components.LrHairlineBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .darkroomTopRim()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isProcessing) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (isDenoiseEnabled) {
                            isDenoiseEnabled = false
                            onRestoreOriginal()
                        } else {
                            isDenoiseEnabled = true
                            onApplyDenoise(aiAmount)
                        }
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        color = SpectrumBlue.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "AI",
                            color = SpectrumBlue,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (isProcessing) "Denoising..." else "Denoise",
                            color = SpectrumTextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isDenoiseEnabled) "Applied • Tap toggle to turn off" else "Edge-preserving luminance & chroma noise removal",
                            color = SpectrumTextSecondary,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                com.cleanlr.ui.components.SpectrumSwitch(
                    checked = isDenoiseEnabled,
                    onCheckedChange = { checked ->
                        if (isProcessing) return@SpectrumSwitch
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        isDenoiseEnabled = checked
                        if (checked) {
                            onApplyDenoise(aiAmount)
                        } else {
                            onRestoreOriginal()
                        }
                    }
                )
            }

            if (isDenoiseEnabled || isProcessing) {
                RampedSlider(
                    label = "Amount",
                    value = aiAmount,
                    minVal = 0f,
                    maxVal = 100f,
                    defaultValue = 50f,
                    isBipolar = false,
                    onValueChangeStart = onTouchStart,
                    onValueChange = { aiAmount = it },
                    onValueChangeEnd = {
                        onTouchEnd("AI Denoise Amount")
                        if (isDenoiseEnabled && !isProcessing) {
                            onApplyDenoise(aiAmount)
                        }
                    }
                )
            }
        }
    }
}

/**
 * Shared Optics Defringe (0..20), Purple/Green Hue Range bounds, and Manual Lens Profile picker.
 */
@Composable
internal fun OpticsLensProfilePickerRow(
    lensMake: String,
    lensModel: String,
    matchedDisplayName: String,
    onSelectProfile: (make: String, model: String) -> Unit
) {
    val view = LocalView.current
    var expanded by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .darkroomCardSurface(shape = RoundedCornerShape(8.dp), isSelected = expanded)
                .clickable {
                    SpectrumHaptics.tap(view)
                    expanded = true
                }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Lens Profile", color = SpectrumTextSecondary, fontSize = 10.5.sp)
                Text(
                    text = if (lensModel == "Default Lens Profile") "Auto ($matchedDisplayName)" else lensModel,
                    color = SpectrumBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_lr_chevron_down),
                contentDescription = "Choose lens profile",
                tint = SpectrumTextSecondary,
                modifier = Modifier.size(14.dp)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .spectrumMenuSurface()
                .heightIn(max = 300.dp)
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Auto (Match EXIF)",
                        color = if (lensModel == "Default Lens Profile") SpectrumBlue else Color.White,
                        fontSize = 13.sp
                    )
                },
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    expanded = false
                    onSelectProfile("Auto", "Default Lens Profile")
                }
            )
            HorizontalDivider(color = SpectrumInnerBorder)
            OpticsProfileDatabase.BUILTIN_PROFILES.forEach { profile ->
                val isSelected = lensModel.equals(profile.displayName, ignoreCase = true) ||
                    lensModel.equals(profile.modelPattern, ignoreCase = true)
                DropdownMenuItem(
                    text = {
                        Text(
                            text = profile.displayName,
                            color = if (isSelected) SpectrumBlue else Color.White,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        expanded = false
                        onSelectProfile(profile.make, profile.displayName)
                    }
                )
            }
        }
    }
}

/**
 * Shared Purple & Green Defringe controls with Lightroom 0..20 range and hue selectivity bounds.
 */
@Composable
internal fun OpticsDefringeSection(
    optics: OpticsAdjustments,
    onDefringePurpleChange: (Float) -> Unit,
    onPurpleHueMinChange: (Float) -> Unit,
    onPurpleHueMaxChange: (Float) -> Unit,
    onDefringeGreenChange: (Float) -> Unit,
    onGreenHueMinChange: (Float) -> Unit,
    onGreenHueMaxChange: (Float) -> Unit,
    onTouchStart: () -> Unit,
    onTouchEnd: (String) -> Unit
) {
    var showHueRanges by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RampedSlider(
            label = "Defringe Purple",
            value = optics.defringePurpleAmount.coerceIn(0f, 20f),
            minVal = 0f,
            maxVal = 20f,
            defaultValue = 0f,
            isBipolar = false,
            onValueChangeStart = onTouchStart,
            onValueChange = onDefringePurpleChange,
            onValueChangeEnd = { onTouchEnd("Defringe Purple") }
        )

        RampedSlider(
            label = "Defringe Green",
            value = optics.defringeGreenAmount.coerceIn(0f, 20f),
            minVal = 0f,
            maxVal = 20f,
            defaultValue = 0f,
            isBipolar = false,
            onValueChangeStart = onTouchStart,
            onValueChange = onDefringeGreenChange,
            onValueChangeEnd = { onTouchEnd("Defringe Green") }
        )

        val autoExpandHue = optics.defringePurpleAmount > 0.05f || optics.defringeGreenAmount > 0.05f
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable { showHueRanges = !showHueRanges }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Purple & Green Hue Ranges", color = SpectrumTextSecondary, fontSize = 11.5.sp)
            Text(
                text = if (showHueRanges || autoExpandHue) "Hide" else "Show",
                color = SpectrumBlue,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        if (showHueRanges || autoExpandHue) {
            RampedSlider(
                label = "Purple Hue Low",
                value = optics.purpleHueMin,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 20f,
                isBipolar = false,
                onValueChangeStart = onTouchStart,
                onValueChange = onPurpleHueMinChange,
                onValueChangeEnd = { onTouchEnd("Purple Hue Min") }
            )
            RampedSlider(
                label = "Purple Hue High",
                value = optics.purpleHueMax,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 70f,
                isBipolar = false,
                onValueChangeStart = onTouchStart,
                onValueChange = onPurpleHueMaxChange,
                onValueChangeEnd = { onTouchEnd("Purple Hue Max") }
            )
            RampedSlider(
                label = "Green Hue Low",
                value = optics.greenHueMin,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 20f,
                isBipolar = false,
                onValueChangeStart = onTouchStart,
                onValueChange = onGreenHueMinChange,
                onValueChangeEnd = { onTouchEnd("Green Hue Min") }
            )
            RampedSlider(
                label = "Green Hue High",
                value = optics.greenHueMax,
                minVal = 0f,
                maxVal = 100f,
                defaultValue = 70f,
                isBipolar = false,
                onValueChangeStart = onTouchStart,
                onValueChange = onGreenHueMaxChange,
                onValueChangeEnd = { onTouchEnd("Green Hue Max") }
            )
        }
    }
}
