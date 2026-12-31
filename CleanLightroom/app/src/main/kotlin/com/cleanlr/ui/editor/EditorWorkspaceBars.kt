package com.cleanlr.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.export.BatchExportItem
import com.cleanlr.export.ExportConfig
import com.cleanlr.model.EditRecipe
import com.cleanlr.storage.LibraryAlbum
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.ui.components.*
import com.cleanlr.ui.loadPhotoThumbnail
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Interactive drag/tap grabber bar to snap the active editor tool panel between
 * COLLAPSED, COMPACT, and EXPANDED heights.
 */
@Composable
internal fun EditorPanelDragHandle(
    panelSnapState: PanelSnapState,
    onCycleSnap: () -> Unit,
    onSetSnap: (PanelSnapState) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var dragAccumY by remember { mutableFloatStateOf(0f) }

    val handleWidth by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (panelSnapState == PanelSnapState.EXPANDED) 44.dp else 36.dp,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 700f),
        label = "panelHandleWidth"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .background(SpectrumSurface)
            .darkroomTopRim()
            .clickable {
                SpectrumHaptics.tap(view)
                onCycleSnap()
            }
            .pointerInput(panelSnapState) {
                detectDragGestures(
                    onDragStart = { dragAccumY = 0f },
                    onDrag = { _, dragAmount ->
                        dragAccumY += dragAmount.y
                        if (dragAccumY < -44f) {
                            val next = when (panelSnapState) {
                                PanelSnapState.COLLAPSED -> PanelSnapState.COMPACT
                                PanelSnapState.COMPACT -> PanelSnapState.EXPANDED
                                PanelSnapState.EXPANDED -> PanelSnapState.EXPANDED
                            }
                            if (next != panelSnapState) {
                                SpectrumHaptics.tick(view)
                                onSetSnap(next)
                            }
                            dragAccumY = 0f
                        } else if (dragAccumY > 44f) {
                            val next = when (panelSnapState) {
                                PanelSnapState.EXPANDED -> PanelSnapState.COMPACT
                                PanelSnapState.COMPACT -> PanelSnapState.COLLAPSED
                                PanelSnapState.COLLAPSED -> PanelSnapState.COLLAPSED
                            }
                            if (next != panelSnapState) {
                                SpectrumHaptics.tick(view)
                                onSetSnap(next)
                            }
                            dragAccumY = 0f
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(handleWidth)
                .height(3.5.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (panelSnapState == PanelSnapState.COLLAPSED) SpectrumBlue else Color(0xFF585860))
        )
    }
}

/**
 * Compact darkroom Rate & Review toolbar providing instant Pick/Reject flagging,
 * tap/swipe 5-star rating, color labels, and filmstrip toggle inside the editor.
 */
@Composable
internal fun EditorRatingReviewBar(
    starRating: Int,
    flagState: FlagState,
    colorLabel: ColorLabel,
    showFilmstrip: Boolean,
    onStarRatingChange: (Int) -> Unit,
    onFlagChange: (FlagState) -> Unit,
    onColorLabelSelect: (ColorLabel) -> Unit,
    onToggleFilmstrip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var showColorMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(Color(0xFF141416))
            .darkroomTopRim()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Pick / Unflag / Reject group
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ReviewFlagPill(
                label = "P",
                active = flagState == FlagState.PICK,
                activeColor = Color(0xFF4CAF50),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onFlagChange(if (flagState == FlagState.PICK) FlagState.NONE else FlagState.PICK)
                }
            )
            ReviewFlagPill(
                label = "X",
                active = flagState == FlagState.REJECT,
                activeColor = Color(0xFFE53935),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onFlagChange(if (flagState == FlagState.REJECT) FlagState.NONE else FlagState.REJECT)
                }
            )
        }

        // Interactive 5-Star row supporting tap toggle and horizontal swipe
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF1E1E22))
                .border(0.75.dp, if (starRating > 0) Color(0x55FFD54F) else LrHairlineBorder, RoundedCornerShape(999.dp))
                .pointerInput(starRating) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val swipedStars = if (fraction < 0.08f) 0 else ((fraction * 5f).toInt() + 1).coerceIn(1, 5)
                        if (swipedStars != starRating) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onStarRatingChange(swipedStars)
                        }
                    }
                }
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (star in 1..5) {
                val filled = star <= starRating
                Icon(
                    painter = painterResource(R.drawable.ic_lr_star_filled),
                    contentDescription = "$star stars",
                    tint = if (filled) Color(0xFFFFD54F) else Color(0xFF52525A),
                    modifier = Modifier
                        .size(15.dp)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onStarRatingChange(if (star == starRating) 0 else star)
                        }
                )
            }
        }

        // Color Label dropdown + Filmstrip toggle
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF1E1E22))
                        .border(0.75.dp, if (colorLabel != ColorLabel.NONE) Color(colorLabel.argbHex).copy(alpha = 0.65f) else LrHairlineBorder, RoundedCornerShape(999.dp))
                        .clickable {
                            SpectrumHaptics.tap(view)
                            showColorMenu = true
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(Color(colorLabel.argbHex))
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (colorLabel == ColorLabel.NONE) "Label" else colorLabel.displayName,
                        color = SpectrumTextSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                DropdownMenu(
                    expanded = showColorMenu,
                    onDismissRequest = { showColorMenu = false },
                    modifier = Modifier.spectrumMenuSurface()
                ) {
                    ColorLabel.values().forEach { label ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(label.argbHex))
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = label.displayName,
                                        color = if (label == colorLabel) SpectrumBlue else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = if (label == colorLabel) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            },
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showColorMenu = false
                                onColorLabelSelect(label)
                            }
                        )
                    }
                }
            }

            Surface(
                color = if (showFilmstrip) SpectrumBlue.copy(alpha = 0.22f) else Color(0xFF1E1E22),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(0.7.dp, if (showFilmstrip) SpectrumBlue else LrDividerColor),
                modifier = Modifier.clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onToggleFilmstrip()
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_device_tab),
                    contentDescription = "Toggle Filmstrip",
                    tint = if (showFilmstrip) SpectrumBlue else SpectrumTextSecondary,
                    modifier = Modifier
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun ReviewFlagPill(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) activeColor.copy(alpha = 0.22f) else Color(0xFF1E1E22))
            .border(0.8.dp, if (active) activeColor else LrDividerColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (active) activeColor else SpectrumTextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Collapsible thumbnail filmstrip strip above the active edit panel for instant
 * photo-to-photo switching without returning to the Library grid.
 */
@Composable
internal fun EditorFilmstripBar(
    assets: List<MediaAsset>,
    activeUri: Uri?,
    isLoading: Boolean,
    onSelectAsset: (MediaAsset) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeUriStr = activeUri?.toString()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(Color(0xFF111113))
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        when {
            isLoading && assets.isEmpty() -> {
                Text(
                    text = "Loading catalog filmstrip...",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            assets.isEmpty() -> {
                Text(
                    text = "Grant media access in Library to browse photos in filmstrip",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(assets, key = { it.uriString }) { asset ->
                        FilmstripThumbnailTile(
                            asset = asset,
                            isSelected = asset.uriString == activeUriStr,
                            onClick = { onSelectAsset(asset) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilmstripThumbnailTile(
    asset: MediaAsset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = asset.uriString) {
        value = withContext(Dispatchers.IO) {
            runCatching { loadPhotoThumbnail(context, asset.uri, sizePx = 180) }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF232327))
            .border(
                width = if (isSelected) 2.dp else 0.7.dp,
                color = if (isSelected) SpectrumBlue else LrDividerColor,
                shape = RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
    ) {
        thumb?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = asset.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (asset.isRaw) {
            Text(
                text = "RAW",
                color = Color.White,
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 3.dp, vertical = 1.dp)
            )
        }
    }
}

/**
 * Renders workspace modal dialogs (Add to Album and live Your Profile catalog stats).
 */
@Composable
internal fun EditorWorkspaceDialogsHost(
    viewModel: EditorViewModel,
    showAddToAlbumDialog: Boolean,
    onDismissAddToAlbum: () -> Unit,
    showYourProfileDialog: Boolean,
    onDismissYourProfile: () -> Unit,
    showPublishCommunityDialog: Boolean = false,
    onDismissPublishCommunity: () -> Unit = {},
    photoExif: PhotoExifInfo?
) {
    if (showAddToAlbumDialog) {
        val albums = remember(showAddToAlbumDialog) { viewModel.loadAvailableAlbums() }
        EditorAddToAlbumDialog(
            albums = albums,
            onDismiss = onDismissAddToAlbum,
            onSelectAlbum = { album ->
                viewModel.addCurrentPhotoToAlbum(album.id)
                onDismissAddToAlbum()
            },
            onCreateAlbumAndAdd = { name ->
                viewModel.createAlbumAndAddCurrentPhoto(name)
                onDismissAddToAlbum()
            }
        )
    }

    if (showYourProfileDialog) {
        val stats = remember(showYourProfileDialog) { viewModel.getCatalogStatsSummary() }
        EditorProfileStatsDialog(
            stats = stats,
            photoExif = photoExif,
            onDismiss = onDismissYourProfile
        )
    }

    if (showPublishCommunityDialog) {
        EditorPublishCommunityDialog(
            onDismiss = onDismissPublishCommunity,
            onPublish = { title, category ->
                viewModel.publishCurrentEditToCommunity(title, category)
                onDismissPublishCommunity()
            }
        )
    }
}

@Composable
private fun EditorAddToAlbumDialog(
    albums: List<LibraryAlbum>,
    onDismiss: () -> Unit,
    onSelectAlbum: (LibraryAlbum) -> Unit,
    onCreateAlbumAndAdd: (String) -> Unit
) {
    var newAlbumName by remember { mutableStateOf("") }

    SpectrumModalDialog(
        title = "Add Photo to Album",
        subtitle = "Organize this photo inside your StudioRAW catalog albums",
        onDismiss = onDismiss,
        confirmLabel = if (newAlbumName.isNotBlank()) "Create & Add" else null,
        confirmEnabled = newAlbumName.isNotBlank(),
        onConfirm = {
            if (newAlbumName.isNotBlank()) {
                onCreateAlbumAndAdd(newAlbumName.trim())
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (albums.isEmpty()) {
                Text(
                    text = "No albums yet. Create one below to file this photo.",
                    color = SpectrumTextSecondary,
                    fontSize = 12.5.sp
                )
            } else {
                albums.forEach { album ->
                    Surface(
                        color = LrRecessedBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.8.dp, LrDividerColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectAlbum(album) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = album.name,
                                color = SpectrumTextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${album.photoUriStrings.size} photos",
                                color = SpectrumTextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
            }

            SpectrumSectionHeader("New Album")
            OutlinedTextField(
                value = newAlbumName,
                onValueChange = { newAlbumName = it },
                placeholder = { Text("Enter album name", color = SpectrumTextSecondary) },
                singleLine = true,
                colors = spectrumTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun EditorProfileStatsDialog(
    stats: LocalDocumentStore.CatalogStatsSummary,
    photoExif: PhotoExifInfo?,
    onDismiss: () -> Unit
) {
    val cacheMb = String.format(Locale.US, "%.1f MB", stats.diskCacheBytes / (1024.0 * 1024.0))

    SpectrumModalDialog(
        title = "Your Darkroom Profile",
        subtitle = "On-device StudioRAW Workspace & Catalog Summary",
        onDismiss = onDismiss,
        dismissLabel = null,
        confirmLabel = "Done",
        onConfirm = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileStatRow("Edited Recipes", "${stats.recipeCount}")
            ProfileStatRow("Rated Photos", "${stats.ratedCount}")
            ProfileStatRow("Picked / Rejected", "${stats.pickedCount} / ${stats.rejectedCount}")
            ProfileStatRow("Color Labeled", "${stats.colorLabeledCount}")
            ProfileStatRow("Virtual Copies", "${stats.virtualCopyCount}")
            ProfileStatRow("Albums Created", "${stats.albumCount}")
            ProfileStatRow("Disk Cache & Plates", cacheMb)
            HorizontalDivider(color = LrDividerColor, thickness = 0.8.dp)
            ProfileStatRow("Active Photo", photoExif?.fileName ?: "Photo")
            ProfileStatRow(
                "Dimensions",
                if ((photoExif?.width ?: 0) > 0) "${photoExif?.width} × ${photoExif?.height}" else "Demo Sample"
            )
        }
    }
}

@Composable
private fun ProfileStatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = SpectrumTextSecondary, fontSize = 12.5.sp)
        Text(
            text = value,
            color = SpectrumTextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EditorPublishCommunityDialog(
    onDismiss: () -> Unit,
    onPublish: (title: String, category: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Cinematic") }
    val categories = listOf("Cinematic", "Portraits", "Landscapes", "Vintage")

    SpectrumModalDialog(
        title = "Post to Community",
        subtitle = "Publish your look and recipe to the Discover Community feed",
        onDismiss = onDismiss,
        confirmLabel = "Publish",
        confirmEnabled = title.isNotBlank(),
        onConfirm = {
            if (title.isNotBlank()) {
                onPublish(title.trim(), category)
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = { Text("Edit title (e.g. Golden Hour Glow)", color = SpectrumTextSecondary) },
                singleLine = true,
                colors = spectrumTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            SpectrumSectionHeader("Category")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    val selected = category == cat
                    Surface(
                        color = if (selected) SpectrumBlue.copy(alpha = 0.22f) else LrRecessedBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.8.dp, if (selected) SpectrumBlue else LrDividerColor),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { category = cat }
                    ) {
                        Text(
                            text = cat,
                            color = if (selected) Color.White else SpectrumTextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun isOngoingToastStatus(status: String): Boolean {
    return status.trimEnd().endsWith("...") ||
        status.contains("Downloading", ignoreCase = true) ||
        status.contains("Preparing", ignoreCase = true) ||
        status.contains("scheduled", ignoreCase = true)
}

private fun isErrorToastMessage(message: String): Boolean {
    return message.contains("failed", ignoreCase = true) ||
        message.contains("error", ignoreCase = true) ||
        message.contains("blocked", ignoreCase = true) ||
        message.contains("no valid", ignoreCase = true) ||
        message.contains("invalid ", ignoreCase = true) ||
        message.contains("maximum", ignoreCase = true) ||
        message.contains("insufficient", ignoreCase = true)
}

/**
 * Shared floating status & toast banner across Portrait and Landscape editors:
 * auto-dismisses non-progress messages after 2.8s, styles errors with red alert frame,
 * and shows quick Share button on export completion.
 */
@Composable
internal fun EditorToastBanner(
    viewModel: EditorViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val exportStatus by viewModel.exportStatus.collectAsState()
    val transientToast by viewModel.transientToast.collectAsState()
    val lastExportedUri by viewModel.lastExportedUri.collectAsState()

    LaunchedEffect(exportStatus) {
        val status = exportStatus ?: return@LaunchedEffect
        if (!isOngoingToastStatus(status)) {
            delay(2800)
            viewModel.clearExportStatus()
        }
    }

    val activeToast = transientToast ?: exportStatus
    AnimatedVisibility(
        visible = activeToast != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val status = activeToast ?: return@AnimatedVisibility
        val isError = isErrorToastMessage(status)
        Surface(
            color = if (isError) Color(0xF52C1416) else SpectrumToastSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, if (isError) Color(0xFFFF5252) else SpectrumToastBorder)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable {
                        viewModel.clearTransientToast()
                        viewModel.clearExportStatus()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                if (isError) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_alert),
                        contentDescription = "Error",
                        tint = Color(0xFFFF6B6B),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = status,
                    color = if (isError) Color(0xFFFFD6D6) else SpectrumTextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (lastExportedUri != null && status.contains("Exported")) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(SpectrumBlue)
                            .clickable { viewModel.shareLastExport(context) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_share_export),
                            contentDescription = "Share",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Share",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared empty-state placeholder rendered if Editor opens before a photo is picked.
 */
@Composable
internal fun EditorEmptyPhotoPlaceholder(
    hasSourceUri: Boolean,
    onOpenLibrary: () -> Unit,
    onLoadDemoSample: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (hasSourceUri) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    color = SpectrumBlue,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    text = "Loading photo...",
                    color = SpectrumTextSecondary,
                    fontSize = 13.sp
                )
            }
        } else {
            Surface(
                color = LrModalBg,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, LrDividerColor),
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .padding(horizontal = 24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_lightroom_cloud_tab),
                        contentDescription = null,
                        tint = SpectrumBlue,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = "No Photo Loaded",
                        color = SpectrumTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Select a photo from your Library to begin non-destructive RAW editing, or load the practice demo image.",
                        color = SpectrumTextSecondary,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onOpenLibrary,
                        colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Choose Photo from Library", color = Color.White, fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = onLoadDemoSample,
                        border = BorderStroke(1.dp, LrDividerColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Load Demo Photo", color = SpectrumTextPrimary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/**
 * Shared Adobe Lightroom Mobile Share & Export bottom sheet used identically in Portrait & Landscape.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorShareBottomSheet(
    viewModel: EditorViewModel,
    bitmap: Bitmap?,
    recipe: EditRecipe,
    sourceUri: Uri?,
    filmstripAssets: List<MediaAsset>,
    onDismiss: () -> Unit,
    onOpenExportConfig: (defaultIncludeC2pa: Boolean) -> Unit,
    onOpenPublishCommunity: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val shareSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(Unit) {
        viewModel.refreshFilmstrip()
    }
    val carouselUris = remember(sourceUri, filmstripAssets) {
        buildList {
            if (sourceUri != null) add(sourceUri)
            filmstripAssets.forEach { asset ->
                if (asset.uri != sourceUri) add(asset.uri)
            }
        }
    }
    var selectedUris by remember(sourceUri) {
        mutableStateOf(setOfNotNull(sourceUri))
    }
    val effectiveSelectedUris = remember(selectedUris, carouselUris, sourceUri) {
        val valid = carouselUris.filter { it in selectedUris }
        if (valid.isNotEmpty()) valid else listOfNotNull(sourceUri)
    }
    val allSelected = carouselUris.isNotEmpty() && carouselUris.all { it in selectedUris }
    var includeContentCredentials by remember(sourceUri) {
        val defaultC2pa = context
            .getSharedPreferences("cleanlr_library_prefs", android.content.Context.MODE_PRIVATE)
            .getBoolean("c2pa_default_enabled", false)
        mutableStateOf(defaultC2pa)
    }
    val selectedCount = effectiveSelectedUris.size.coerceAtLeast(1)
    val thumbCache = remember { mutableStateMapOf<String, Bitmap?>() }

    fun buildBatchItems(cfg: ExportConfig): List<BatchExportItem> {
        val docStore = LocalDocumentStore(context)
        return effectiveSelectedUris.mapIndexed { idx, uri ->
            val key = LocalDocumentStore.recipeKeyForUri(uri.toString())
            val itemRecipe = if (uri == sourceUri) {
                recipe
            } else {
                docStore.loadRecipe(key) ?: EditRecipe()
            }
            BatchExportItem(
                id = "share_batch_${System.currentTimeMillis()}_$idx",
                sourceUriString = uri.toString(),
                recipe = itemRecipe,
                config = cfg
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = shareSheetState,
        containerColor = LrSheetBg,
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = { SpectrumSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_back_chevron),
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Share $selectedCount Photo${if (selectedCount == 1) "" else "s"}",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = if (allSelected) SpectrumBlue else Color(0xFF2C2C2E),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, if (allSelected) SpectrumBlue else Color(0xFF444444)),
                    modifier = Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (carouselUris.isEmpty()) {
                            viewModel.showTransientToast("No additional catalog photos found")
                        } else {
                            selectedUris = if (allSelected) setOfNotNull(sourceUri) else carouselUris.toSet()
                        }
                    }
                ) {
                    Text(
                        text = if (allSelected) "Deselect All" else "Select All",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                    )
                }
            }

            if (carouselUris.size <= 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .aspectRatio(16f / 10f)
                            .clip(RoundedCornerShape(4.dp))
                            .border(2.5.dp, spectrum_400_blue, RoundedCornerShape(4.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "Selected photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = spectrum_400_blue,
                        shape = RoundedCornerShape(2.dp),
                        modifier = Modifier.size(18.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_select_checkmark),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.padding(2.dp)
                        )
                    }
                }
            } else {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(carouselUris, key = { it.toString() }) { uri ->
                        val uriStr = uri.toString()
                        val isChecked = uri in selectedUris
                        val thumbBmp = if (uri == sourceUri) bitmap else thumbCache[uriStr]
                        if (uri != sourceUri && !thumbCache.containsKey(uriStr)) {
                            LaunchedEffect(uriStr) {
                                val loaded = withContext(Dispatchers.IO) {
                                    runCatching { loadPhotoThumbnail(context, uri, 360) }.getOrNull()
                                }
                                thumbCache[uriStr] = loaded
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(136.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    selectedUris = if (isChecked && selectedUris.size > 1) {
                                        selectedUris - uri
                                    } else {
                                        selectedUris + uri
                                    }
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(4f / 3f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .border(
                                        width = if (isChecked) 2.5.dp else 1.dp,
                                        color = if (isChecked) spectrum_400_blue else Color(0xFF3A3A3C),
                                        shape = RoundedCornerShape(4.dp)
                                    )
                                    .background(Color(0xFF121214)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (thumbBmp != null) {
                                    Image(
                                        bitmap = thumbBmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFF666666)
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isChecked) spectrum_400_blue else Color.Transparent)
                                    .border(
                                        width = 1.5.dp,
                                        color = if (isChecked) spectrum_400_blue else Color(0xFF777777),
                                        shape = RoundedCornerShape(3.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isChecked) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = Color(0xFF282828), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable {
                            onDismiss()
                            if (effectiveSelectedUris.size > 1) {
                                viewModel.shareSelectedPhotos(context, effectiveSelectedUris)
                            } else {
                                viewModel.shareLastExport(context)
                            }
                        }
                        .padding(horizontal = 32.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF262628))
                            .border(0.5.dp, Color(0xFF242424), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_share_export), contentDescription = "Share", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Share", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Normal)
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable {
                            onDismiss()
                            if (effectiveSelectedUris.size > 1) {
                                viewModel.startBatchExport(
                                    buildBatchItems(ExportConfig(includeContentCredentials = includeContentCredentials))
                                )
                            } else {
                                onOpenExportConfig(includeContentCredentials)
                            }
                        }
                        .padding(horizontal = 32.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF262628))
                            .border(0.5.dp, Color(0xFF242424), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_share_export), contentDescription = "Export as...", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Export as...", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Normal)
                }
            }

            HorizontalDivider(color = Color(0xFF282828), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { includeContentCredentials = !includeContentCredentials }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_content_credentials), contentDescription = null, tint = if (includeContentCredentials) SpectrumBlue else Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Content Credentials (C2PA)", color = Color.White, fontSize = 14.5.sp)
                        Text("Embed non-destructive edit provenance XMP", color = Color(0xFF8E8E93), fontSize = 11.5.sp)
                    }
                    SpectrumSwitch(
                        checked = includeContentCredentials,
                        onCheckedChange = { includeContentCredentials = it }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            val cfg = ExportConfig(includeContentCredentials = includeContentCredentials)
                            if (effectiveSelectedUris.size > 1) {
                                viewModel.startBatchExport(buildBatchItems(cfg))
                            } else {
                                viewModel.exportImage(cfg)
                            }
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_save_to_device), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(18.dp))
                    Text("Save copy to device", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            onDismiss()
                            onOpenExportConfig(includeContentCredentials)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_more_options), contentDescription = "Export settings", tint = Color(0xFF888888), modifier = Modifier.size(20.dp))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            viewModel.sharePackageLink(context)
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_aspect_ratio), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Get shareable link", color = Color.White, fontSize = 15.sp)
                        Text("Create and share customized albums", color = Color(0xFF8E8E93), fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            viewModel.createEditReplayVideo(context)
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_edit_replay_video), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Create edit replay", color = Color.White, fontSize = 15.sp)
                        Text("Save and share a video of your edits", color = Color(0xFF8E8E93), fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onOpenPublishCommunity()
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_community_tab), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Post to Community", color = Color.White, fontSize = 15.sp)
                        Text("Share your edits and get remixes", color = Color(0xFF8E8E93), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
