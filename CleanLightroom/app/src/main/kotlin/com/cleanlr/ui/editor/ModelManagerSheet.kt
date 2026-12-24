package com.cleanlr.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.ai.DiscoveredLanServer
import com.cleanlr.ai.DownloadProgressState
import com.cleanlr.ai.ModelRuntimeState
import com.cleanlr.ai.ModelStatus
import com.cleanlr.ai.OnnxSessionManager
import com.cleanlr.ai.StorageSummary
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.SpectrumBlue

/**
 * Floating compact darkroom HUD pill showing reactive AI model download & SHA-256 verification status.
 */
@Composable
fun OnDemandModelProgressOverlay(
    viewModel: EditorViewModel,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val progress by viewModel.modelDownloadProgress.collectAsState()
    when (val state = progress) {
        DownloadProgressState.Idle,
        is DownloadProgressState.Ready -> Unit
        is DownloadProgressState.Downloading -> {
            Surface(
                color = LrModalBg.copy(alpha = 0.95f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.8.dp, SpectrumBlue),
                modifier = modifier
                    .fillMaxWidth(0.92f)
                    .padding(horizontal = 12.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Downloading ${state.displayName} (${state.progressPercent}%)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Cancel",
                            color = Color(0xFFFF6B6B),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { viewModel.pauseByomModelDownload(state.modelId) }
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                        color = SpectrumBlue,
                        trackColor = Color(0xFF2D2D34),
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                }
            }
        }
        is DownloadProgressState.Verifying -> {
            Surface(
                color = LrModalBg.copy(alpha = 0.95f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.8.dp, SpectrumBlue),
                modifier = modifier
                    .fillMaxWidth(0.92f)
                    .padding(horizontal = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = SpectrumBlue, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Verifying SHA-256 for ${state.displayName}…",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        is DownloadProgressState.Error -> {
            Surface(
                color = LrModalBg.copy(alpha = 0.96f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.8.dp, Color(0xFFD93838)),
                modifier = modifier
                    .fillMaxWidth(0.92f)
                    .padding(horizontal = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${state.displayName}: ${state.message}",
                        color = Color(0xFFFFB4B4),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = "Manage",
                        color = SpectrumBlue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            viewModel.clearDownloadProgressBanner()
                            viewModel.openModelManagerSheet()
                        }
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Dismiss",
                        color = Color(0xFF9A9AA2),
                        fontSize = 11.sp,
                        modifier = Modifier.clickable { viewModel.clearDownloadProgressBanner() }
                    )
                }
            }
        }
    }
}

/**
 * On-Demand AI Model Manager & Optional Desktop LAN Bridge (`_cleanlr-ai._tcp.`) Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelManagerBottomSheet(
    modelStates: Map<String, ModelRuntimeState>,
    storageSummary: StorageSummary,
    discoveredLanServers: List<DiscoveredLanServer>,
    isLanScanning: Boolean,
    onDismiss: () -> Unit,
    onDownloadModel: (String) -> Unit,
    onPauseDownload: (String) -> Unit,
    onImportLocalModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onStartLanScan: () -> Unit,
    onConnectLanServer: (DiscoveredLanServer) -> Unit,
    onOpenCustomEndpointDialog: () -> Unit,
    initialCustomBaseUrl: String = "",
    hasRemoteUrlConfigured: Boolean = false,
    onSaveCustomBaseUrl: (String) -> Unit = {},
    onCopySideloadCommand: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var baseUrlDraft by remember(initialCustomBaseUrl) { mutableStateOf(initialCustomBaseUrl) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = LrSheetBg,
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = { SpectrumSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI Engine & Offline Models",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Core Models Fixed in APK • AI Expand Download-On-Demand",
                        color = Color(0xFF4CD964),
                        fontSize = 11.sp
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", color = SpectrumBlue, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Runtime & Storage Card (Core AI suite is fixed offline inside APK; AI Expand pack is downloadable)
            Surface(
                color = Color(0xFF222226),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF2F6F4E)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(painter = painterResource(R.drawable.ic_lr_ai_edit_status), contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(16.dp))
                            val cachedMb = storageSummary.installedModelsBytes / (1024 * 1024)
                            val fixedCount = modelStates.values.count { it.spec.id in com.cleanlr.ai.ModelRegistry.FIXED_BUNDLED_IDS && it.isReady }
                            Text(
                                text = "Built-in Core Models: $fixedCount/5 Ready • Cache: ${cachedMb} MB",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Surface(
                            color = Color(0xFF1A2A24),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "FIXED SUITE",
                                color = Color(0xFF4CD964),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = "Engine: ONNX Runtime ${OnnxSessionManager.ORT_VERSION} • ${OnnxSessionManager.lastLoadMode}",
                        color = Color(0xFFB5B5BE),
                        fontSize = 11.sp
                    )
                    Text(
                        text = "Delegate Chain: QNN → NNAPI → GPU → XNNPACK • Active: ${OnnxSessionManager.lastActiveDelegate.providerName}",
                        color = Color(0xFF9A9AA2),
                        fontSize = 10.sp
                    )
                    Text(
                        text = "Memory Mutex Peak: ${OnnxSessionManager.peakConcurrentModels.coerceAtMost(1)}/1 session • Last Inference: ${OnnxSessionManager.lastInferenceMs} ms",
                        color = Color(0xFF7FD1AE),
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            val visibleModels = remember(modelStates) {
                val allowedIds = com.cleanlr.ai.ModelRegistry.FIXED_BUNDLED_IDS +
                    com.cleanlr.ai.ModelRegistry.EXPAND_DOWNLOAD_IDS +
                    com.cleanlr.ai.ModelRegistry.ID_BIREFNET_LITE
                modelStates.values
                    .filter { it.spec.id in allowedIds }
                    .sortedWith(
                        compareByDescending<ModelRuntimeState> {
                            it.spec.id in com.cleanlr.ai.ModelRegistry.FIXED_BUNDLED_IDS
                        }.thenBy { it.spec.approxSizeMb }
                    )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(visibleModels, key = { it.spec.id }) { item ->
                    val spec = item.spec
                    val actualMb = if (item.totalBytes > 0L) (item.totalBytes / (1024 * 1024)).toInt() else spec.approxSizeMb
                    Surface(
                        color = Color(0xFF222226),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            when (item.status) {
                                ModelStatus.READY, ModelStatus.BUNDLED_READY, ModelStatus.INSTALLED -> Color(0xFF2F6F4E)
                                ModelStatus.ERROR, ModelStatus.FAILED -> Color(0xFF8B3030)
                                else -> Color(0xFF323238)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = spec.displayName,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Surface(color = Color(0xFF2E2E35), shape = RoundedCornerShape(4.dp)) {
                                            Text(
                                                text = "${spec.quantization} • ${actualMb}MB",
                                                color = Color(0xFFCCCCCC),
                                                fontSize = 9.sp,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${spec.category.label} — ${spec.description}",
                                        color = Color(0xFF9A9AA2),
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                            }

                            if (item.verifiedSha256 != null && item.isReady) {
                                Text(
                                    text = "SHA-256: ${item.verifiedSha256.take(20)}… • ${if (item.isZeroCopyAsset) "Dev Asset (0-Copy)" else "Cached in filesDir/ai_models"}",
                                    color = Color(0xFF4CD964),
                                    fontSize = 10.sp
                                )
                            }

                            if (item.status == ModelStatus.DOWNLOADING) {
                                LinearProgressIndicator(
                                    progress = { item.progress },
                                    color = SpectrumBlue,
                                    trackColor = Color(0xFF323238),
                                    modifier = Modifier.fillMaxWidth().height(4.dp)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val isFixedBuiltIn = spec.id in com.cleanlr.ai.ModelRegistry.FIXED_BUNDLED_IDS
                                when {
                                    isFixedBuiltIn && item.isReady -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(16.dp))
                                            Text("Built-in Offline (Fixed)", color = Color(0xFF4CD964), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Text("Locked", color = Color(0xFF8A8A94), fontSize = 10.sp)
                                    }
                                    item.status == ModelStatus.READY || item.status == ModelStatus.INSTALLED -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(16.dp))
                                            Text("Ready (100% Offline)", color = Color(0xFF4CD964), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        TextButton(onClick = { onDeleteModel(spec.id) }) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_mask_delete), contentDescription = null, tint = Color(0xFFFF6B6B), modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Remove", color = Color(0xFFFF6B6B), fontSize = 10.sp)
                                        }
                                    }
                                    item.status == ModelStatus.BUNDLED_READY -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(16.dp))
                                            Text("Built-in Offline (Fixed)", color = Color(0xFF4CD964), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Text("Locked", color = Color(0xFF8A8A94), fontSize = 10.sp)
                                    }
                                    item.status == ModelStatus.DOWNLOADING -> {
                                        Text("Downloading ${item.progressPercent}%…", color = SpectrumBlue, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        TextButton(onClick = { onPauseDownload(spec.id) }) {
                                            Text("Pause", color = Color(0xFFFFB74D), fontSize = 11.sp)
                                        }
                                    }
                                    item.status == ModelStatus.VERIFYING -> {
                                        Text("Verifying SHA-256…", color = SpectrumBlue, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    item.status == ModelStatus.ERROR || item.status == ModelStatus.FAILED -> {
                                        Text(
                                            text = item.errorMessage ?: "Download error",
                                            color = Color(0xFFFF7B7B),
                                            fontSize = 10.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
                                        if (spec.runsOnMobile) {
                                            TextButton(onClick = { onDownloadModel(spec.id) }) {
                                                Text("Retry", color = SpectrumBlue, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                    else -> {
                                        Text(
                                            text = if (spec.id in com.cleanlr.ai.ModelRegistry.EXPAND_DOWNLOAD_IDS) {
                                                "AI Expand Download (${spec.approxSizeMb} MB)"
                                            } else {
                                                "On-Demand Add-on (${spec.approxSizeMb} MB)"
                                            },
                                            color = Color(0xFF8A8A94),
                                            fontSize = 10.sp
                                        )
                                        if (spec.runsOnMobile) {
                                            Surface(
                                                color = SpectrumBlue,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.clickable { onDownloadModel(spec.id) }
                                            ) {
                                                Text(
                                                    text = "Download",
                                                    color = Color.White,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
