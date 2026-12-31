package com.cleanlr.ui.editor

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.preset.Preset
import com.cleanlr.preset.PresetPreviewEngine
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Adobe Lightroom Mobile Signature Presets Panel
 * 1:1 Parity with Reference Screenshots 083251, 083253, 083256, 200546, 200549, 200557, 200600:
 * - Sticky Sub-Tabs: "Recommended" | "Premium" | "Yours" with subtle dark active highlight + white bar
 * - "Recommended": Photo-analyzed live color-science recommendations with All | Subtle | Strong | B&W filters
 * - "Premium": All 30 authentic collections with original `.webp` thumbnails mined from Lightroom APK
 * - "Yours": User Presets (+ Save / Import XMP) + all classic Adobe preset collections with exact live counts
 * - Opened Collection: Live photo-preview 2-column grid with white active border, slider overlay toggle,
 *   and full 0%-200% Color Science Amount slider
 */
@Composable
fun PresetsPanel(
    groups: List<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    presets: List<Preset>,
    activePreset: Preset?,
    presetAmount: Float,
    onSelectPreset: (Preset) -> Unit,
    onAmountChange: (Float) -> Unit,
    onAmountChangeEnd: () -> Unit,
    onResetToOriginal: () -> Unit = {},
    onSaveCurrentAsPreset: () -> Unit = {},
    onImportXmpPreset: () -> Unit = {},
    previewBitmap: Bitmap? = null,
    modifier: Modifier = Modifier,
    hiddenGroups: Set<String> = emptySet(),
    userGroups: List<String> = emptyList(),
    onCreatePresetGroup: (String) -> Unit = {},
    onRenamePresetGroup: (String, String) -> Unit = { _, _ -> },
    onDeletePresetGroup: (String) -> Unit = {},
    onTogglePackVisibility: (String) -> Unit = {},
    onImportArchiveOrFile: () -> Unit = onImportXmpPreset,
    onSavePresetToGroup: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current

    var activeSubTab by remember { mutableStateOf("Premium") }
    var openedCollection by remember { mutableStateOf<String?>(null) }
    var recommendedFilter by remember { mutableStateOf("All") }
    var showAmountSlider by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var showManagePacksDialog by remember { mutableStateOf(false) }
    var renamingGroup by remember { mutableStateOf<String?>(null) }
    var userGroupMenuTarget by remember { mutableStateOf<String?>(null) }

    // Reusable 112x112 base thumbnail of the active photo for ultra-fast color-science preset cards
    var baseThumb by remember { mutableStateOf<Bitmap?>(null) }
    val bitmapKey = remember(previewBitmap) { System.identityHashCode(previewBitmap) }
    LaunchedEffect(previewBitmap) {
        baseThumb = if (previewBitmap != null) {
            withContext(Dispatchers.Default) {
                PresetPreviewEngine.createPreviewBase(previewBitmap, 112)
            }
        } else null
    }

    val visiblePresets = remember(presets, hiddenGroups) {
        if (hiddenGroups.isEmpty()) presets
        else presets.filter { p -> hiddenGroups.none { it.equals(p.group, ignoreCase = true) } }
    }

    // Photo-aware Recommended presets & scene insight computed asynchronously on Dispatchers.Default
    var recommendedPresets by remember { mutableStateOf<List<Preset>>(emptyList()) }
    var photoScene by remember { mutableStateOf<PresetPreviewEngine.PhotoSceneProfile?>(null) }
    var isAnalyzingPhoto by remember { mutableStateOf(true) }
    LaunchedEffect(previewBitmap, visiblePresets, recommendedFilter) {
        isAnalyzingPhoto = recommendedPresets.isEmpty()
        val (scene, recs) = withContext(Dispatchers.Default) {
            val detected = PresetPreviewEngine.analyzePhotoScene(previewBitmap)
            val ranked = PresetPreviewEngine.recommendPresets(previewBitmap, visiblePresets, recommendedFilter)
            detected to ranked
        }
        photoScene = scene
        recommendedPresets = recs
        isAnalyzingPhoto = false
    }

    // All 30 authentic Premium collections paired with original mined `.webp` thumbnail assets
    val allPremiumCollections = remember(presets) {
        PresetPreviewEngine.PREMIUM_COLLECTION_THUMBS.map { (title, thumbAsset) ->
            val count = presets.count { it.group.equals(title, ignoreCase = true) }
            Triple(title, count, thumbAsset)
        }.filter { it.second > 0 }
    }

    val premiumCollections = remember(allPremiumCollections, hiddenGroups) {
        allPremiumCollections.filter { (title, _, _) ->
            hiddenGroups.none { it.equals(title, ignoreCase = true) }
        }
    }

    val premiumGroupSet = remember {
        PresetPreviewEngine.PREMIUM_COLLECTION_THUMBS.map { it.first.lowercase() }.toSet()
    }

    // Yours collections: User Presets first, user-created groups next, then non-premium Adobe collections
    val allYoursCollectionNames = remember(presets, userGroups) {
        val preferredOrder = listOf(
            "Color", "Creative", "B&W", "Portraits", "Portrait", "Landscape", "Vintage",
            "Curve", "Grain", "Sharpening", "Vignetting", "Optics", "Defaults",
            "Artistic", "Modern", "Scene Balance", "Samsung",
            "Legacy: Color", "Legacy: Creative", "Legacy: B&W", "Legacy: Detail", "Adaptive"
        )
        val nonPremiumGroups = presets
            .map { it.group }
            .distinct()
            .filter { g ->
                val low = g.lowercase()
                low !in premiumGroupSet && low != "user" && low != "user presets" && low != "profiles" &&
                    userGroups.none { it.equals(g, ignoreCase = true) }
            }
        val ordered = preferredOrder.filter { p -> nonPremiumGroups.any { it.equals(p, ignoreCase = true) } } +
            nonPremiumGroups.filter { g -> preferredOrder.none { it.equals(g, ignoreCase = true) } }.sorted()

        val cleanedUserGroups = userGroups.filter { ug ->
            !ug.equals("User", ignoreCase = true) && !ug.equals("User Presets", ignoreCase = true)
        }
        listOf("User Presets") + cleanedUserGroups + ordered
    }

    val yoursCollections = remember(presets, allYoursCollectionNames, hiddenGroups, userGroups) {
        allYoursCollectionNames.mapNotNull { title ->
            if (title != "User Presets" && hiddenGroups.any { it.equals(title, ignoreCase = true) }) {
                return@mapNotNull null
            }
            val count = if (title.equals("User Presets", ignoreCase = true)) {
                presets.count {
                    (it.isCustom && userGroups.none { ug -> ug.equals(it.group, ignoreCase = true) }) ||
                        it.group.equals("User", ignoreCase = true) ||
                        it.group.equals("User Presets", ignoreCase = true)
                }
            } else {
                presets.count { it.group.equals(title, ignoreCase = true) }
            }
            val isUserGroup = userGroups.any { it.equals(title, ignoreCase = true) }
            if (title == "User Presets" || isUserGroup || count > 0) title to count else null
        }
    }

    val allManageablePacks = remember(allPremiumCollections, allYoursCollectionNames) {
        (allPremiumCollections.map { it.first } + allYoursCollectionNames.filter { it != "User Presets" }).distinct()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF19191B))
    ) {
        // ═════════════════════════════════════════════════════════════════
        // 1. HEADER BAR: Sub-Tabs OR Opened Collection Back Header
        // ═════════════════════════════════════════════════════════════════
        if (openedCollection == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E20))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Recommended", "Premium", "Yours").forEach { tabName ->
                    val isSelected = activeSubTab == tabName
                    Box(
                        modifier = Modifier
                            .background(if (isSelected) Color(0xFF28282B) else Color.Transparent)
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                activeSubTab = tabName
                            }
                            .padding(horizontal = 14.dp)
                            .height(44.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tabName,
                            color = if (isSelected) Color.White else Color(0xFFB0B0B6),
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(if (tabName == "Recommended") 92.dp else if (tabName == "Premium") 58.dp else 40.dp)
                                    .height(2.dp)
                                    .background(Color.White)
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                if (activeSubTab == "Yours") {
                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSaveCurrentAsPreset()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_plus),
                            contentDescription = "Create Preset",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onImportArchiveOrFile()
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_import_add),
                        contentDescription = "Import Pack (.zip / .dng / .xmp)",
                        tint = Color(0xFFB0B0B6),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Box {
                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            showOverflowMenu = true
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_more_vert),
                            contentDescription = "Manage Presets",
                            tint = Color(0xFFB0B0B6),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        modifier = Modifier.spectrumMenuSurface()
                    ) {
                        DropdownMenuItem(
                            text = { Text("Create Preset Group", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(painter = painterResource(R.drawable.ic_lr_plus), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                showOverflowMenu = false
                                showCreateGroupDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Manage Presets", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(painter = painterResource(R.drawable.ic_lr_edit_sliders), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                showOverflowMenu = false
                                showManagePacksDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Import .ZIP / .DNG / .XMP", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(painter = painterResource(R.drawable.ic_lr_import_add), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                showOverflowMenu = false
                                onImportArchiveOrFile()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Save Current Edit as Preset", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(painter = painterResource(R.drawable.ic_lr_create_preset), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                showOverflowMenu = false
                                onSaveCurrentAsPreset()
                            }
                        )
                    }
                }
            }
            HorizontalDivider(color = Color(0xFF2E2E32), thickness = 1.dp)
        } else {
            // Opened Collection Navigation Header (Matching Screenshot 200546)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E20))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        openedCollection = null
                        showAmountSlider = false
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_back_chevron),
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = openedCollection ?: "",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (openedCollection?.startsWith("Adaptive:", ignoreCase = true) == true) {
                    Spacer(Modifier.width(8.dp))
                    AdaptivePresetBadge()
                }
                Spacer(Modifier.weight(1f))

                if (activePreset != null) {
                    Surface(
                        color = if (showAmountSlider) SpectrumBlue else Color(0xFF2A2A2E),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showAmountSlider = !showAmountSlider
                            }
                            .padding(end = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_edit_sliders),
                                contentDescription = "Preset Amount",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${presetAmount.toInt()}%",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Text(
                        text = "Original",
                        color = Color(0xFF9A9AA2),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                showAmountSlider = false
                                onResetToOriginal()
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            HorizontalDivider(color = Color(0xFF2E2E32), thickness = 1.dp)
        }

        // ═════════════════════════════════════════════════════════════════
        // 2. COLLAPSIBLE AMOUNT SLIDER (0%–200%) WHEN ACTIVE PRESET SELECTED
        // ═════════════════════════════════════════════════════════════════
        AnimatedVisibility(
            visible = activePreset != null && showAmountSlider,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            if (activePreset != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF222225))
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    RampedSlider(
                        label = "Amount (${activePreset.name})",
                        value = presetAmount,
                        minVal = 0.0f,
                        maxVal = 200.0f,
                        defaultValue = 100.0f,
                        isBipolar = false,
                        formatPattern = "%.0f",
                        unitSuffix = "%",
                        onValueChange = onAmountChange,
                        onValueChangeEnd = onAmountChangeEnd
                    )
                }
            }
        }

        // ═════════════════════════════════════════════════════════════════
        // 3. PANEL BODY (Full remaining height, zero nested scroll conflict!)
        // ═════════════════════════════════════════════════════════════════
        if (openedCollection != null) {
            val collectionPresets = remember(openedCollection, presets, userGroups) {
                val grp = openedCollection ?: ""
                if (grp.equals("User Presets", ignoreCase = true)) {
                    presets.filter {
                        (it.isCustom && userGroups.none { ug -> ug.equals(it.group, ignoreCase = true) }) ||
                            it.group.equals("User", ignoreCase = true) ||
                            it.group.equals("User Presets", ignoreCase = true)
                    }
                } else {
                    presets.filter { it.group.equals(grp, ignoreCase = true) }
                }
            }
            val subtitle = PresetPreviewEngine.COLLECTION_SUBTITLES[openedCollection]

            if (collectionPresets.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (openedCollection == "User Presets") "No user presets saved yet" else "No presets in \"$openedCollection\" yet",
                            color = Color(0xFF9A9AA2),
                            fontSize = 13.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    val grp = openedCollection ?: "User Presets"
                                    if (onSavePresetToGroup != null) onSavePresetToGroup(grp) else onSaveCurrentAsPreset()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue)
                            ) {
                                Text("Save Current Edit", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = onImportArchiveOrFile) {
                                Text("Import .ZIP/.DNG/.XMP", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            color = Color(0xFFB8B8BE),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }

                    // 3-Column Live Color-Science Photo Preview Grid (Matching Screenshot 200546)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(collectionPresets, key = { it.id }) { preset ->
                            val isSelected = preset.id == activePreset?.id
                            LivePresetPreviewCard(
                                preset = preset,
                                baseThumb = baseThumb,
                                bitmapKey = bitmapKey,
                                isSelected = isSelected,
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    if (isSelected) {
                                        showAmountSlider = !showAmountSlider
                                    } else {
                                        onSelectPreset(preset)
                                        showAmountSlider = true
                                    }
                                }
                            )
                        }
                    }
                }
            }
        } else {
            when (activeSubTab) {
                // ─────────────────────────────────────────────────────────
                // RECOMMENDED TAB (Matching Screenshot 200557)
                // ─────────────────────────────────────────────────────────
                "Recommended" -> {
                    Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        // Filter chips: All | Subtle | Strong | B&W
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("All", "Subtle", "Strong", "B&W").forEach { chip ->
                                val selected = recommendedFilter == chip
                                Surface(
                                    color = if (selected) Color(0xFF3A3A3F) else Color(0xFF222225),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (selected) Color(0xFF6E6E74) else Color(0xFF343438)
                                    ),
                                    modifier = Modifier.clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        recommendedFilter = chip
                                    }
                                ) {
                                    Text(
                                        text = chip,
                                        color = if (selected) Color.White else Color(0xFFB8B8BE),
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                }
                            }
                            if (activePreset != null) {
                                Spacer(Modifier.width(4.dp))
                                Surface(
                                    color = Color(0xFF26262A),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable {
                                        showAmountSlider = false
                                        onResetToOriginal()
                                    }
                                ) {
                                    Text(
                                        text = "Reset",
                                        color = SpectrumBlue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        // Smart Scene Analysis Insight Row (matches Lightroom photo-analyzed recommendations)
                        photoScene?.let { scene ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    color = Color(0xFF1E1E22),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(0.8.dp, SpectrumBlue.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "✦ ${scene.sceneLabel}",
                                        color = Color(0xFFE6E6EA),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = "${recommendedPresets.size} matched",
                                    color = Color(0xFF8E8E93),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                        }

                        if (isAnalyzingPhoto) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(
                                        color = Color(0xFF8E8E93),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text("Analyzing your photo...", color = Color(0xFF8E8E93), fontSize = 13.sp)
                                }
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(recommendedPresets, key = { it.id }) { preset ->
                                    val isSelected = preset.id == activePreset?.id
                                    LivePresetPreviewCard(
                                        preset = preset,
                                        baseThumb = baseThumb,
                                        bitmapKey = bitmapKey,
                                        isSelected = isSelected,
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            if (isSelected) {
                                                showAmountSlider = !showAmountSlider
                                            } else {
                                                onSelectPreset(preset)
                                                showAmountSlider = true
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // ─────────────────────────────────────────────────────────
                // PREMIUM TAB: Authentic Mined Adobe `.webp` Thumbnails (Screenshots 083253 & 200549)
                // ─────────────────────────────────────────────────────────
                "Premium" -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        items(premiumCollections, key = { it.first }) { (title, count, thumbAsset) ->
                            val thumbBitmap = remember(thumbAsset) {
                                PresetPreviewEngine.loadPremiumThumb(context, thumbAsset)
                            }
                            val isAdaptive = title.startsWith("Adaptive:", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        openedCollection = title
                                        onSelectGroup(title)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Authentic Original Adobe Lightroom Photograph Thumbnail (48dp rounded square)
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF28282C)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (thumbBitmap != null) {
                                        Image(
                                            bitmap = thumbBitmap.asImageBitmap(),
                                            contentDescription = title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_presets),
                                            contentDescription = null,
                                            tint = Color(0xFF88888E),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Spacer(Modifier.width(14.dp))

                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = title,
                                        color = Color(0xFFDCDCE0),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isAdaptive) {
                                        AdaptivePresetBadge()
                                    }
                                }

                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_cloud_filled),
                                    contentDescription = "Cloud pack",
                                    tint = Color(0xFF9A9AA0),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    text = "$count",
                                    color = Color(0xFF9A9AA0),
                                    fontSize = 13.sp,
                                    modifier = Modifier.widthIn(min = 20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_chevron_right),
                                    contentDescription = null,
                                    tint = Color(0xFF9A9AA0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // ─────────────────────────────────────────────────────────
                // YOURS TAB (Matching Screenshots 083256 & 200600 + User Groups)
                // ─────────────────────────────────────────────────────────
                "Yours" -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        itemsIndexed(yoursCollections, key = { _, item -> item.first }) { index, (title, count) ->
                            val isUserGroup = userGroups.any { it.equals(title, ignoreCase = true) }
                            val isAdaptive = title.startsWith("Adaptive:", ignoreCase = true) || title.equals("Adaptive", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        openedCollection = title
                                        onSelectGroup(title)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = title,
                                        color = Color(0xFFE5E5EA),
                                        fontSize = 14.sp,
                                        fontWeight = if (isUserGroup) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isAdaptive) {
                                        AdaptivePresetBadge()
                                    }
                                }
                                if (isUserGroup) {
                                    Box {
                                        IconButton(
                                            onClick = { userGroupMenuTarget = title },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_more_vert),
                                                contentDescription = "Group options",
                                                tint = Color(0xFFB0B0B6),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = userGroupMenuTarget == title,
                                            onDismissRequest = { userGroupMenuTarget = null },
                                            modifier = Modifier.spectrumMenuSurface()
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Rename Group", color = Color.White, fontSize = 13.sp) },
                                                onClick = {
                                                    userGroupMenuTarget = null
                                                    renamingGroup = title
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete Group", color = Color(0xFFFF6B6B), fontSize = 13.sp) },
                                                leadingIcon = {
                                                    Icon(painter = painterResource(R.drawable.ic_lr_mask_delete), contentDescription = null, tint = Color(0xFFFF6B6B), modifier = Modifier.size(16.dp))
                                                },
                                                onClick = {
                                                    userGroupMenuTarget = null
                                                    if (openedCollection == title) openedCollection = null
                                                    onDeletePresetGroup(title)
                                                }
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "$count",
                                    color = Color(0xFF9A9AA0),
                                    fontSize = 13.sp
                                )
                                Spacer(Modifier.width(10.dp))
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_chevron_right),
                                    contentDescription = null,
                                    tint = Color(0xFF9A9AA0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (index == 0) {
                                HorizontalDivider(color = Color(0xFF2C2C30), thickness = 1.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateGroupDialog) {
        PresetGroupNameDialog(
            title = "Create Preset Group",
            initialName = "",
            confirmLabel = "Create",
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = { name ->
                onCreatePresetGroup(name)
                showCreateGroupDialog = false
                activeSubTab = "Yours"
            }
        )
    }

    renamingGroup?.let { oldName ->
        PresetGroupNameDialog(
            title = "Rename Preset Group",
            initialName = oldName,
            confirmLabel = "Rename",
            onDismiss = { renamingGroup = null },
            onConfirm = { newName ->
                onRenamePresetGroup(oldName, newName)
                if (openedCollection == oldName) openedCollection = newName
                renamingGroup = null
            }
        )
    }

    if (showManagePacksDialog) {
        ManagePresetPacksDialog(
            allPacks = allManageablePacks,
            hiddenGroups = hiddenGroups,
            onTogglePackVisibility = onTogglePackVisibility,
            onDismiss = { showManagePacksDialog = false }
        )
    }
}

@Composable
internal fun AdaptivePresetBadge() {
    Surface(
        color = SpectrumBlue.copy(alpha = 0.22f),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(0.8.dp, SpectrumBlue.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_auto),
                contentDescription = null,
                tint = SpectrumBlue,
                modifier = Modifier.size(9.dp)
            )
            Text(
                text = "ADAPTIVE",
                color = SpectrumBlue,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }
    }
}

@Composable
private fun PresetGroupNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    SpectrumModalDialog(
        title = title,
        onDismiss = onDismiss,
        confirmLabel = confirmLabel,
        confirmEnabled = name.isNotBlank(),
        onConfirm = { if (name.isNotBlank()) onConfirm(name.trim()) }
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            placeholder = { Text("Group name", color = Color(0xFF8E8E93)) },
            colors = spectrumTextFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ManagePresetPacksDialog(
    allPacks: List<String>,
    hiddenGroups: Set<String>,
    onTogglePackVisibility: (String) -> Unit,
    onDismiss: () -> Unit
) {
    SpectrumModalDialog(
        title = "Manage Preset Packs",
        onDismiss = onDismiss,
        dismissLabel = null,
        confirmLabel = "Done",
        onConfirm = onDismiss
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(allPacks, key = { it }) { packName ->
                val isVisible = hiddenGroups.none { it.equals(packName, ignoreCase = true) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onTogglePackVisibility(packName) }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = packName,
                            color = if (isVisible) Color.White else Color(0xFF7A7A80),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (packName.startsWith("Adaptive:", ignoreCase = true)) {
                            AdaptivePresetBadge()
                        }
                    }
                    Icon(
                        painter = painterResource(
                            if (isVisible) R.drawable.ic_lr_mask_eye_on else R.drawable.ic_lr_mask_eye_off
                        ),
                        contentDescription = if (isVisible) "Visible" else "Hidden",
                        tint = if (isVisible) SpectrumBlue else Color(0xFF6A6A70),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Live Photo-Preview Preset Card (Matching Reference Screenshots 200546 & 200557).
 * Renders the user's actual photo graded with the preset's color science, bottom scrim label,
 * white 2dp active border, and centered slider toggle icon when selected.
 */
@Composable
private fun LivePresetPreviewCard(
    preset: Preset,
    baseThumb: Bitmap?,
    bitmapKey: Int,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    var gradedBitmap by remember(preset.id, bitmapKey) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(preset.id, baseThumb, bitmapKey) {
        if (baseThumb != null) {
            gradedBitmap = withContext(Dispatchers.Default) {
                PresetPreviewEngine.renderPresetPreview(baseThumb, bitmapKey, preset)
            }
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF26262A))
            .border(
                width = if (isSelected) 2.dp else 0.5.dp,
                color = if (isSelected) Color.White else Color(0xFF343438),
                shape = RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
    ) {
        val bmp = gradedBitmap ?: baseThumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = preset.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Bottom readability scrim
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(32.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xCC000000))
                    )
                )
        )

        // Centered slider icon on active card (Exact Lightroom Screenshot 200546 signature!)
        if (isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color(0x88000000)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_tune),
                    contentDescription = "Adjust amount",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (preset.group.startsWith("Adaptive:", ignoreCase = true)) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
            ) {
                Surface(
                    color = Color(0xAA101824),
                    shape = RoundedCornerShape(4.dp),
                    border = BorderStroke(0.6.dp, SpectrumBlue.copy(alpha = 0.8f))
                ) {
                    Text(
                        text = "AI",
                        color = SpectrumBlue,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }

        Text(
            text = preset.name,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 6.dp, vertical = 4.dp)
        )
    }
}
