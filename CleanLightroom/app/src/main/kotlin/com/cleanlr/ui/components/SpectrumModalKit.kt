package com.cleanlr.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleanlr.R
import com.cleanlr.ui.theme.SpectrumBlue
import com.cleanlr.ui.theme.SpectrumTextPrimary
import com.cleanlr.ui.theme.SpectrumTextSecondary
import com.cleanlr.ui.theme.darkroomTopRim

// Adobe Lightroom Mobile v11.8.15 Darkroom Modal & Popover Tokens
val LrSheetBg = Color(0xFF161618)
val LrModalBg = Color(0xFF1A1A1C)
val LrMenuBg = Color(0xFF1E1E21)
val LrRecessedBg = Color(0xFF111113)
val LrControlBg = Color(0xFF252528)
val LrDividerColor = Color(0xFF2B2B2F)
val LrHairlineBorder = Color(0xFF343439)

/**
 * Applies Adobe Lightroom Mobile darkroom popover styling to Compose DropdownMenu surfaces.
 */
fun Modifier.spectrumMenuSurface(): Modifier = this
    .background(LrMenuBg, RoundedCornerShape(10.dp))
    .border(0.8.dp, LrHairlineBorder, RoundedCornerShape(10.dp))

/**
 * Crisp Adobe Spectrum pill drag indicator used on interactive bottom sheets.
 */
@Composable
fun SpectrumSheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 32.dp, height = 3.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF48484E))
        )
    }
}

/**
 * Uppercase Adobe Lightroom Mobile section label for bottom sheets and modals.
 */
@Composable
fun SpectrumSectionHeader(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text.uppercase(),
        color = Color(0xFF8E8E95),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = modifier
    )
}

/**
 * Compact Adobe Spectrum pill toggle replacing oversized Material 3 Switches inside darkroom panels.
 */
@Composable
fun SpectrumSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val view = LocalView.current
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color(0xFF26262A)
            checked -> SpectrumBlue
            else -> Color(0xFF343438)
        },
        animationSpec = tween(140),
        label = "spectrumSwitchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 16.dp else 0.dp,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 760f),
        label = "spectrumSwitchThumb"
    )
    val borderColor = if (checked && enabled) SpectrumBlue else Color(0xFF4A4A52)

    Box(
        modifier = modifier
            .size(width = 38.dp, height = 22.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.8.dp, borderColor, CircleShape)
            .clickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Switch
            ) {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onCheckedChange(!checked)
            }
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (enabled) Color.White else Color(0xFF7D7D84))
        )
    }
}

/**
 * Adobe Lightroom Mobile segmented selector pill bar inside recessed dark containers.
 */
@Composable
fun SpectrumSegmentedControl(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(LrRecessedBg)
            .border(0.8.dp, LrDividerColor, RoundedCornerShape(8.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (key, label) ->
            val selected = key == selectedKey
            val pillColor by animateColorAsState(
                targetValue = if (selected) SpectrumBlue else Color.Transparent,
                animationSpec = tween(140),
                label = "segmentedPillBg"
            )
            Surface(
                color = pillColor,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = androidx.compose.ui.semantics.Role.Tab) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onSelect(key)
                    }
            ) {
                Text(
                    text = label,
                    color = if (selected) Color.White else Color(0xFFB4B4BC),
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

/**
 * Standard Adobe Lightroom darkroom colors for OutlinedTextField inputs inside modals.
 */
@Composable
fun spectrumTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = SpectrumTextPrimary,
    unfocusedTextColor = SpectrumTextPrimary,
    focusedContainerColor = LrRecessedBg,
    unfocusedContainerColor = LrRecessedBg,
    focusedBorderColor = SpectrumBlue,
    unfocusedBorderColor = LrHairlineBorder,
    focusedLabelColor = SpectrumBlue,
    unfocusedLabelColor = Color(0xFF8E8E95),
    cursorColor = SpectrumBlue
)

/**
 * Adobe Lightroom Mobile signature darkroom modal dialog replacing Material 3 AlertDialog.
 */
@Composable
fun SpectrumModalDialog(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    confirmLabel: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    isDestructive: Boolean = false,
    dismissLabel: String? = "Cancel",
    secondaryActionLabel: String? = null,
    secondaryActionDestructive: Boolean = false,
    onSecondaryAction: (() -> Unit)? = null,
    maxWidthFraction: Float = 0.90f,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = LrModalBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(0.85.dp, LrHairlineBorder),
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth(maxWidthFraction)
                .widthIn(max = 430.dp)
                .darkroomTopRim()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header: crisp title + close ×
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 12.dp, top = 13.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = title,
                            color = SpectrumTextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                color = SpectrumTextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_close),
                            contentDescription = "Close",
                            tint = Color(0xFF9A9AA2),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)

                // Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )

                // Footer Action Bar
                if (confirmLabel != null || dismissLabel != null || secondaryActionLabel != null) {
                    HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (dismissLabel != null) {
                            TextButton(
                                onClick = onDismiss,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = dismissLabel,
                                    color = SpectrumTextSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        if (secondaryActionLabel != null && onSecondaryAction != null) {
                            Spacer(Modifier.width(4.dp))
                            TextButton(
                                onClick = onSecondaryAction,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = secondaryActionLabel,
                                    color = if (secondaryActionDestructive) Color(0xFFFF6B6B) else SpectrumBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (confirmLabel != null && onConfirm != null) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = when {
                                    !confirmEnabled -> Color(0xFF2D2D32)
                                    isDestructive -> Color(0xFFD93838)
                                    else -> SpectrumBlue
                                },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.clickable(enabled = confirmEnabled) { onConfirm() }
                            ) {
                                Text(
                                    text = confirmLabel,
                                    color = if (confirmEnabled) Color.White else Color(0xFF7D7D85),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
