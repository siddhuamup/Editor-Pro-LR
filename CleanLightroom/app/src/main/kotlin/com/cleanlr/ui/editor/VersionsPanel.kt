package com.cleanlr.ui.editor

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import com.cleanlr.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import com.cleanlr.version.NamedVersion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Adobe Lightroom Mobile Signature Named Versions Panel (WFCatVersions.lua compliant)
 */
@Composable
fun VersionsPanel(
    versions: List<NamedVersion>,
    onCreateVersion: (String) -> Unit,
    onApplyVersion: (String) -> Unit,
    onDeleteVersion: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var newVersionName by remember { mutableStateOf("") }
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        // Header Row: Count & Create Version Action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_versions),
                    contentDescription = null,
                    tint = SpectrumTextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "VERSIONS (${versions.size})",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Create Version Button
            Surface(
                color = SpectrumBlue,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        SpectrumHaptics.tap(view)
                        newVersionName = "Version ${versions.size}"
                        showCreateDialog = true
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_create_preset),
                        contentDescription = "New Version",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Create",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Horizontal Carousel of Versions
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(versions) { version ->
                Surface(
                    color = Color(0xFF1D1D20),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.85.dp, LrHairlineBorder),
                    modifier = Modifier
                        .width(154.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .darkroomTopRim()
                        .clickable {
                            SpectrumHaptics.tap(view)
                            onApplyVersion(version.id)
                        }
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Surface(
                                color = if (version.isBase) SpectrumSurface else SpectrumBlue.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = if (version.isBase) "ORIGINAL" else "SAVED",
                                    color = if (version.isBase) SpectrumTextSecondary else SpectrumBlue,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }

                            if (!version.isBase) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_close),
                                    contentDescription = "Delete Version",
                                    tint = SpectrumTextSecondary.copy(alpha = 0.6f),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            onDeleteVersion(version.id)
                                        }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = version.name,
                            color = SpectrumTextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = dateFormat.format(Date(version.createdAt)),
                            color = SpectrumTextSecondary,
                            fontSize = 9.5.sp,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
        }
    }

    // Create Version Modal Dialog
    if (showCreateDialog) {
        SpectrumModalDialog(
            title = "Name This Version",
            onDismiss = { showCreateDialog = false },
            confirmLabel = "Save",
            confirmEnabled = newVersionName.isNotBlank(),
            onConfirm = {
                if (newVersionName.isNotBlank()) {
                    onCreateVersion(newVersionName.trim())
                    showCreateDialog = false
                }
            }
        ) {
            OutlinedTextField(
                value = newVersionName,
                onValueChange = { newVersionName = it },
                singleLine = true,
                placeholder = { Text("e.g. Warm Sunset, Moody B&W", color = SpectrumTextSecondary) },
                colors = spectrumTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
