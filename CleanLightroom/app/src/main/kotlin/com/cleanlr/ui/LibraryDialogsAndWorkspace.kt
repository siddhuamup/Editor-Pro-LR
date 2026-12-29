package com.cleanlr.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleanlr.R
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.preset.Preset
import com.cleanlr.preset.PresetManager
import com.cleanlr.storage.LibraryAlbum
import com.cleanlr.storage.LibraryFolder
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Composable
fun LibraryDrawerDetailDialog(
    topic: String,
    photoCount: Int,
    onOpenSamplePhoto: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    val store = remember { LocalDocumentStore(context) }

    var diskCacheBytes by remember(topic) { mutableLongStateOf(store.getDiskCacheSizeBytes()) }
    var autoToneOnImport by remember { mutableStateOf(prefs.getBoolean("auto_tone_import", false)) }
    var hapticsEnabled by remember { mutableStateOf(prefs.getBoolean("haptics_enabled", true)) }
    var preferP3Preview by remember { mutableStateOf(prefs.getBoolean("prefer_p3_preview", true)) }
    var autoAddCamera by remember { mutableStateOf(prefs.getBoolean("auto_add_camera", true)) }
    var autoAddScreenshots by remember { mutableStateOf(prefs.getBoolean("auto_add_screenshots", false)) }
    var autoImportPreset by remember { mutableStateOf(prefs.getString("auto_import_preset", "None") ?: "None") }
    var doubleTapZoomMode by remember { mutableStateOf(prefs.getString("double_tap_zoom_mode", "100%") ?: "100%") }
    var maxCacheLimitGb by remember { mutableIntStateOf(prefs.getInt("max_cache_limit_gb", 4)) }
    var showImportPresetMenu by remember { mutableStateOf(false) }
    var highResAiMasks by remember { mutableStateOf(prefs.getBoolean("early_highres_masks", true)) }
    var liveFocusPeaking by remember { mutableStateOf(prefs.getBoolean("early_focus_peaking", true)) }
    var userRating by remember { mutableIntStateOf(prefs.getInt("user_app_rating", 5)) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    SpectrumModalDialog(
        title = topic,
        onDismiss = onDismiss,
        dismissLabel = null,
        secondaryActionLabel = if (topic == "Help & Support") "Open Editor" else null,
        onSecondaryAction = if (topic == "Help & Support") {
            {
                onDismiss()
                onOpenSamplePhoto()
            }
        } else null,
        confirmLabel = "Done",
        onConfirm = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (topic) {
                    "Account" -> {
                        val cloudClient = remember { com.cleanlr.storage.CloudSyncClient(context) }
                        var session by remember { mutableStateOf(cloudClient.loadSession()) }
                        var serverUrlInput by remember { mutableStateOf(session.serverBaseUrl) }
                        var emailInput by remember { mutableStateOf(session.email) }
                        var passwordInput by remember { mutableStateOf("") }
                        val pendingOpsCount = remember(statusNote) { store.getPendingSyncOperations().size }
                        val coroutineScope = rememberCoroutineScope()

                        Text(
                            text = if (session.isSignedIn) "Signed in: ${session.email} (${session.planTier.uppercase()} • ${session.aiCredits} credits)" else "Local Studio Account (Offline-First SQLite)",
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                        Text("Indexed Assets: $photoCount • Pending Sync Ops: $pendingOpsCount", fontSize = 12.sp, color = Color(0xFFB0B0B6))
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = { serverUrlInput = it },
                            label = { Text("Sync Server URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!session.isSignedIn) {
                            OutlinedTextField(
                                value = emailInput,
                                onValueChange = { emailInput = it },
                                label = { Text("Email") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text("Password (8+ chars)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    coroutineScope.launch {
                                        val res = cloudClient.login(serverUrlInput, emailInput, passwordInput)
                                        res.fold(
                                            onSuccess = {
                                                session = it
                                                statusNote = "Signed in cleanly"
                                            },
                                            onFailure = { statusNote = "Login error: ${it.message}" }
                                        )
                                    }
                                }) { Text("Sign In", fontSize = 12.sp) }
                                OutlinedButton(onClick = {
                                    coroutineScope.launch {
                                        val res = cloudClient.register(serverUrlInput, emailInput, passwordInput)
                                        res.fold(
                                            onSuccess = {
                                                session = it
                                                statusNote = "Account created"
                                            },
                                            onFailure = { statusNote = "Register error: ${it.message}" }
                                        )
                                    }
                                }) { Text("Create Account", fontSize = 12.sp) }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    coroutineScope.launch {
                                        val res = cloudClient.pushPendingOutbox(store)
                                        statusNote = res.fold(
                                            onSuccess = { n -> "Synced $n delta operation(s)" },
                                            onFailure = { e -> "Sync error: ${e.message}" }
                                        )
                                    }
                                }) { Text("Sync Now", fontSize = 12.sp) }
                                OutlinedButton(onClick = {
                                    cloudClient.signOut()
                                    session = cloudClient.loadSession()
                                    statusNote = "Signed out (local catalog preserved)"
                                }) { Text("Sign Out", fontSize = 12.sp) }
                            }
                        }
                    }
                    "Premium Features" -> {
                        var selectedPlan by remember { mutableStateOf("annual") }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                color = spectrum_400_blue.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, SpectrumBlue.copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("PRO STUDIO PLAN", color = SpectrumBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text("Unlock Full RAW, AI & Cloud Tools", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text("Includes BiRefNet-Lite, LDC/TEED Edge AI, Depth Blur, Remove, Presets & USB PTP.", color = Color(0xFFC0C0C6), fontSize = 11.5.sp, lineHeight = 15.sp)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    Triple("annual", "Annual • Save 33%", "₹1,999 / yr"),
                                    Triple("monthly", "Monthly", "₹249 / mo")
                                ).forEach { (id, title, price) ->
                                    val isSel = selectedPlan == id
                                    Surface(
                                        color = if (isSel) spectrum_400_blue.copy(alpha = 0.24f) else Color(0xFF232327),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(if (isSel) 1.5.dp else 1.dp, if (isSel) SpectrumBlue else SpectrumBorder),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { selectedPlan = id }
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(title, color = if (isSel) SpectrumBlue else Color(0xFFB5B5BC), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                            Text(price, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            val features = listOf(
                                "AI Subject, Sky & People Masking" to "BiRefNet-Lite FP16",
                                "16-bit Depth Lens Blur & Refine" to "DepthAnythingV2",
                                "Generative Remove & Wire Detection" to "LaMa + LDC-B4",
                                "Raw DNG, Display P3 & 100% Export" to "Camera2 + GLES 3.0",
                                "Cloud Sync, Presets & Reels 9:16" to "FastAPI Sync"
                            )
                            features.forEach { (name, engine) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(name, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                        Text(engine, color = Color(0xFF9C9CA4), fontSize = 10.5.sp)
                                    }
                                    Text("✓", color = SpectrumBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Button(
                                onClick = {
                                    statusNote = if (selectedPlan == "annual") {
                                        "Pro Annual selected (demo offline billing • connect Stripe in server/.env)"
                                    } else {
                                        "Pro Monthly selected (demo offline billing • connect Stripe in server/.env)"
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (selectedPlan == "annual") "Buy Now — ₹1,999 / yr" else "Buy Now — ₹249 / mo",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (!statusNote.isNullOrBlank()) {
                                Text(statusNote!!, color = Color(0xFF7FD1AE), fontSize = 11.sp)
                            }
                        }
                    }
                    "Early access" -> {
                        PreferenceToggleRow("512px/1024px High-Res AI Masks", highResAiMasks) {
                            highResAiMasks = it
                            prefs.edit().putBoolean("early_highres_masks", it).apply()
                        }
                        PreferenceToggleRow("Live Sobel Camera Focus Peaking", liveFocusPeaking) {
                            liveFocusPeaking = it
                            prefs.edit().putBoolean("early_focus_peaking", it).apply()
                        }
                    }
                    "Preferences" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("UI Theme", fontSize = 13.sp, color = Color(0xFFE5E5EA), modifier = Modifier.weight(0.45f))
                            SpectrumSegmentedControl(
                                options = listOf("teal" to "Teal", "blue" to "Blue"),
                                selectedKey = AppThemeState.current.key,
                                onSelect = { key ->
                                    val chosen = AppAccentTheme.fromKey(key)
                                    AppThemeState.select(context, chosen)
                                    statusNote = "Theme switched to ${chosen.label}"
                                },
                                modifier = Modifier.weight(0.55f)
                            )
                        }

                        // Optional Google Drive Personal Sync (User Choice + Dedicated Storage Cap + OAuth Consent)
                        val driveClient = remember { com.cleanlr.storage.GoogleDriveSyncClient(context) }
                        var driveCfg by remember { mutableStateOf(driveClient.loadConfig()) }
                        var driveAuthBusy by remember { mutableStateOf(false) }
                        val driveScope = rememberCoroutineScope()

                        val driveConsentLauncher = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.StartIntentSenderForResult()
                        ) { activityResult ->
                            driveScope.launch {
                                driveAuthBusy = true
                                when (val auth = com.cleanlr.storage.GoogleDriveAuthHelper.handleConsentResult(
                                    context = context,
                                    resultCode = activityResult.resultCode,
                                    data = activityResult.data
                                )) {
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.Authorized -> {
                                        val enabledCfg = driveClient.loadConfig().copy(
                                            syncEnabled = true,
                                            accountEmail = auth.accountEmail,
                                            lastStatus = "Connected: ${auth.accountEmail}"
                                        )
                                        driveClient.saveConfig(enabledCfg)
                                        driveCfg = enabledCfg
                                        com.cleanlr.storage.DriveSyncWorker.scheduleOrCancel(context, enabledCfg)
                                        statusNote = "Google Drive connected (${auth.accountEmail})"
                                        val syncRes = driveClient.syncRecipesDelta(store)
                                        driveCfg = driveClient.loadConfig()
                                        if (syncRes is com.cleanlr.storage.DriveSyncOutcome.Success) {
                                            statusNote = "Connected & synced (↑${syncRes.pushedCount} ↓${syncRes.pulledCount})"
                                        }
                                    }
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.Failed -> {
                                        driveCfg = driveClient.loadConfig()
                                        statusNote = auth.message
                                    }
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.NeedsConsent -> {
                                        statusNote = "Additional Google consent required."
                                    }
                                }
                                driveAuthBusy = false
                            }
                        }

                        fun launchGoogleDriveConnect() {
                            driveScope.launch {
                                driveAuthBusy = true
                                when (val auth = com.cleanlr.storage.GoogleDriveAuthHelper.requestAuthorization(context)) {
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.NeedsConsent -> {
                                        driveAuthBusy = false
                                        driveConsentLauncher.launch(
                                            IntentSenderRequest.Builder(auth.intentSender).build()
                                        )
                                    }
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.Authorized -> {
                                        val enabledCfg = driveClient.loadConfig().copy(
                                            syncEnabled = true,
                                            accountEmail = auth.accountEmail,
                                            lastStatus = "Connected: ${auth.accountEmail}"
                                        )
                                        driveClient.saveConfig(enabledCfg)
                                        driveCfg = enabledCfg
                                        com.cleanlr.storage.DriveSyncWorker.scheduleOrCancel(context, enabledCfg)
                                        statusNote = "Google Drive connected (${auth.accountEmail})"
                                        driveAuthBusy = false
                                    }
                                    is com.cleanlr.storage.GoogleDriveAuthHelper.DriveAuthState.Failed -> {
                                        statusNote = auth.message
                                        driveAuthBusy = false
                                    }
                                }
                            }
                        }

                        // Authentic Lightroom Darkroom Flat Settings Section: Import & Cloud Sync
                        var autoImportEnabled by remember { mutableStateOf(prefs.getBoolean("auto_import_photos", false)) }
                        HorizontalDivider(color = Color(0xFF26262A), thickness = 0.5.dp, modifier = Modifier.padding(vertical = 6.dp))
                        Text(
                            text = "IMPORT & CLOUD SYNC",
                            color = Color(0xFF8E8E93),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.0.sp
                        )
                        PreferenceToggleRow("Auto-Import New Camera Photos", autoImportEnabled) { enabled ->
                            autoImportEnabled = enabled
                            prefs.edit().putBoolean("auto_import_photos", enabled).apply()
                            statusNote = if (enabled) "Auto-Import enabled for new photos" else "Auto-Import turned off"
                        }
                        Text(
                            text = "Automatically adds newly captured device photos into StudioRAW Library.",
                            color = Color(0xFF8E8E93),
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                        HorizontalDivider(color = Color(0xFF26262A), thickness = 0.5.dp, modifier = Modifier.padding(vertical = 4.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Google Drive Backup (Optional)",
                                    color = SpectrumTextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Syncs only imported StudioRAW photos & non-destructive JSON edits via private appDataFolder.",
                                    color = Color(0xFF8E8E93),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                )
                                PreferenceToggleRow("Enable Google Drive Sync", driveCfg.syncEnabled) { enabled ->
                                    val updated = driveCfg.copy(syncEnabled = enabled)
                                    driveCfg = updated
                                    driveClient.saveConfig(updated)
                                    com.cleanlr.storage.DriveSyncWorker.scheduleOrCancel(context, updated)
                                    if (enabled && !updated.isConnected) {
                                        launchGoogleDriveConnect()
                                    } else {
                                        statusNote = if (enabled) {
                                            "Google Drive Sync enabled (Cap: ${updated.storageCap.label})"
                                        } else {
                                            "Google Drive Sync turned off (100% local offline)"
                                        }
                                    }
                                }
                                if (driveCfg.syncEnabled) {
                                    PreferenceToggleRow("Sync Only Imported Photos", driveCfg.syncOnlyImportedPhotos) { onlyImp ->
                                        val updated = driveCfg.copy(syncOnlyImportedPhotos = onlyImp)
                                        driveCfg = updated
                                        driveClient.saveConfig(updated)
                                        statusNote = if (onlyImp) "Only imported photos will sync to Drive" else "All edited photos will sync to Drive"
                                    }
                                }
                                if (driveCfg.syncEnabled) {
                                    Text(
                                        text = if (driveCfg.isConnected) "Account: ${driveCfg.accountEmail}" else "Not signed in — tap Connect to authorize Google Drive",
                                        color = if (driveCfg.isConnected) SpectrumBlue else SpectrumTextSecondary,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (driveCfg.isConnected) FontWeight.Medium else FontWeight.Normal
                                    )
                                    Text(
                                        text = "Dedicated Drive Storage Limit",
                                        color = SpectrumTextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        com.cleanlr.storage.DriveStorageCap.entries.forEach { cap ->
                                            val sel = driveCfg.storageCap == cap
                                            Surface(
                                                color = if (sel) SpectrumAccentContainer else SpectrumSurface,
                                                shape = RoundedCornerShape(8.dp),
                                                border = BorderStroke(
                                                    width = if (sel) 1.2.dp else 0.8.dp,
                                                    color = if (sel) SpectrumBlue else SpectrumBorder
                                                ),
                                                modifier = Modifier.clickable {
                                                    val updated = driveCfg.copy(storageCap = cap)
                                                    driveCfg = updated
                                                    driveClient.saveConfig(updated)
                                                    statusNote = "Dedicated Drive storage set to ${cap.label}"
                                                }
                                            ) {
                                                Text(
                                                    text = cap.label,
                                                    color = if (sel) SpectrumBlue else SpectrumTextPrimary,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                    val usedLabel = driveClient.formatBytes(driveCfg.usedBytes)
                                    val capLabel = driveCfg.storageCap.label
                                    val barColor = if (driveCfg.usageFraction >= 0.9f) Color(0xFFFF6E6E) else SpectrumBlue
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("Dedicated Usage", color = SpectrumTextSecondary, fontSize = 11.sp)
                                            Text("$usedLabel / $capLabel", color = SpectrumTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                        }
                                        LinearProgressIndicator(
                                            progress = { driveCfg.usageFraction },
                                            color = barColor,
                                            trackColor = SpectrumBorder,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(5.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                        )
                                    }
                                    PreferenceToggleRow("Sync Original Photos (RAW/JPEG)", driveCfg.syncOriginalPhotos) { orig ->
                                        val updated = driveCfg.copy(syncOriginalPhotos = orig)
                                        driveCfg = updated
                                        driveClient.saveConfig(updated)
                                    }
                                    PreferenceToggleRow("Wi-Fi Only for Photos & RAW", driveCfg.wifiOnlyForPhotos) { wifi ->
                                        val updated = driveCfg.copy(wifiOnlyForPhotos = wifi)
                                        driveCfg = updated
                                        driveClient.saveConfig(updated)
                                        com.cleanlr.storage.DriveSyncWorker.scheduleOrCancel(context, updated)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (!driveCfg.isConnected) {
                                            Button(
                                                onClick = { launchGoogleDriveConnect() },
                                                enabled = !driveAuthBusy,
                                                colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                                            ) {
                                                Text(if (driveAuthBusy) "Connecting..." else "Connect Google Drive", color = Color.White, fontSize = 11.5.sp)
                                            }
                                        } else {
                                            Button(
                                                onClick = {
                                                    driveScope.launch {
                                                        when (val out = driveClient.syncRecipesDelta(store)) {
                                                            is com.cleanlr.storage.DriveSyncOutcome.Success -> {
                                                                driveCfg = driveClient.loadConfig()
                                                                statusNote = "Drive synced (↑${out.pushedCount} ↓${out.pulledCount})"
                                                            }
                                                            is com.cleanlr.storage.DriveSyncOutcome.DedicatedCapReached -> {
                                                                driveCfg = driveClient.loadConfig()
                                                                statusNote = "Dedicated ${out.cap.label} Drive cap reached — raise limit to continue"
                                                            }
                                                            is com.cleanlr.storage.DriveSyncOutcome.GoogleQuotaExceeded -> {
                                                                driveCfg = driveClient.loadConfig()
                                                                statusNote = "Google Drive storage full (storageQuotaExceeded)"
                                                            }
                                                            is com.cleanlr.storage.DriveSyncOutcome.AuthRequired -> {
                                                                statusNote = out.reason
                                                                launchGoogleDriveConnect()
                                                            }
                                                            is com.cleanlr.storage.DriveSyncOutcome.Failure -> {
                                                                statusNote = "Drive sync error: ${out.message}"
                                                            }
                                                        }
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                                            ) {
                                                Text("Sync Now", color = Color.White, fontSize = 11.5.sp)
                                            }
                                            OutlinedButton(onClick = {
                                                driveClient.disconnectAccount()
                                                driveCfg = driveClient.loadConfig()
                                                com.cleanlr.storage.DriveSyncWorker.scheduleOrCancel(context, driveCfg)
                                                statusNote = "Google Drive disconnected"
                                            }) {
                                                Text("Disconnect", fontSize = 11.5.sp)
                                            }
                                        }
                                    }
                                    if (driveCfg.lastStatus.isNotBlank()) {
                                        Text(driveCfg.lastStatus, color = SpectrumTextSecondary, fontSize = 10.5.sp)
                                    }
                                }
                            }
                        }

                        PreferenceToggleRow("Auto-Tone on Import", autoToneOnImport) {
                            autoToneOnImport = it
                            prefs.edit().putBoolean("auto_tone_import", it).apply()
                        }
                        PreferenceToggleRow("Auto-Add from Device: Camera", autoAddCamera) {
                            autoAddCamera = it
                            prefs.edit().putBoolean("auto_add_camera", it).apply()
                        }
                        PreferenceToggleRow("Auto-Add from Device: Screenshots", autoAddScreenshots) {
                            autoAddScreenshots = it
                            prefs.edit().putBoolean("auto_add_screenshots", it).apply()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Import Preset", fontSize = 13.5.sp, color = Color(0xFFE5E5EA))
                            Box {
                                OutlinedButton(
                                    onClick = { showImportPresetMenu = true },
                                    border = BorderStroke(1.dp, Color(0xFF424248)),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(autoImportPreset, color = SpectrumBlue, fontSize = 12.sp)
                                }
                                DropdownMenu(
                                    expanded = showImportPresetMenu,
                                    onDismissRequest = { showImportPresetMenu = false },
                                    modifier = Modifier.spectrumMenuSurface()
                                ) {
                                    val presetChoices = remember {
                                        listOf("None", "Auto") + com.cleanlr.preset.PresetManager.STARTER_PACK.take(6).map { it.name }
                                    }
                                    presetChoices.forEach { presetName ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = presetName,
                                                    color = if (presetName == autoImportPreset) SpectrumBlue else Color.White,
                                                    fontSize = 13.sp
                                                )
                                            },
                                            onClick = {
                                                autoImportPreset = presetName
                                                prefs.edit().putString("auto_import_preset", presetName).apply()
                                                showImportPresetMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Double-Tap Zoom", fontSize = 13.sp, color = Color(0xFFE5E5EA), modifier = Modifier.weight(0.55f))
                            SpectrumSegmentedControl(
                                options = listOf("100%" to "100%", "Fit" to "Fit"),
                                selectedKey = doubleTapZoomMode,
                                onSelect = { mode ->
                                    doubleTapZoomMode = mode
                                    prefs.edit().putString("double_tap_zoom_mode", mode).apply()
                                },
                                modifier = Modifier.weight(0.45f)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Max Cache Limit: ${if (maxCacheLimitGb > 0) "$maxCacheLimitGb GB" else "Unlimited"}",
                                fontSize = 13.sp,
                                color = Color(0xFFE5E5EA)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1 to "1 GB", 2 to "2 GB", 4 to "4 GB", 8 to "8 GB", -1 to "Max").forEach { (gb, label) ->
                                    val selected = maxCacheLimitGb == gb
                                    Surface(
                                        color = if (selected) spectrum_400_blue else Color(0xFF2C2C30),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.clickable {
                                            maxCacheLimitGb = gb
                                            prefs.edit().putInt("max_cache_limit_gb", gb).apply()
                                            val cap = if (gb > 0) gb.toLong() * 1024L * 1024L * 1024L else -1L
                                            diskCacheBytes = store.enforceCacheLimitBytes(cap)
                                            statusNote = "Cache limit set to $label"
                                        }
                                    ) {
                                        Text(
                                            text = label,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                        PreferenceToggleRow("Display P3 Wide Gamut Engine", preferP3Preview) {
                            preferP3Preview = it
                            prefs.edit().putBoolean("prefer_p3_preview", it).apply()
                        }
                        PreferenceToggleRow("Tactile Dial Haptics", hapticsEnabled) {
                            hapticsEnabled = it
                            prefs.edit().putBoolean("haptics_enabled", it).apply()
                        }
                    }
                    "What's New" -> {
                        val highlights = listOf(
                            "• 3D Point Color Mixer with Eyedropper & Range Visualization",
                            "• True Multi-Layer Mask Local Render Pipeline",
                            "• Physical 16-bit Depth Focal Range Slab + Depth Refine Brush",
                            "• Real Camera2 RAW/DNG Viewfinder with Sensor Spirit Level",
                            "• TIFF, Adobe RGB & Display P3 Export + MP4 Edit Replay"
                        )
                        highlights.forEach { Text(it, fontSize = 12.5.sp, color = Color(0xFFDCDCE0)) }
                    }
                    "About StudioRAW" -> {
                        Text("StudioRAW Engine v1.0", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("16-bit RGBA16F Linear ProPhoto GPU Pipeline (OpenGL ES 3.0)", fontSize = 12.sp, color = Color(0xFFAAAAB0))
                        Text("ONNX Runtime AI Vision Pipeline • Non-Destructive Recipe Engine", fontSize = 12.sp, color = Color(0xFF8E8E94))
                    }
                    "Local storage" -> {
                        val mb = diskCacheBytes / (1024f * 1024f)
                        val limitLabel = if (maxCacheLimitGb > 0) "$maxCacheLimitGb GB limit" else "Unlimited"
                        Text(
                            text = String.format(java.util.Locale.US, "Catalog, Versions & Retouch Cache: %.2f MB (%s)", mb, limitLabel),
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text("Includes saved non-destructive recipes, version snapshots, and Generative Remove plates.", fontSize = 12.sp, color = Color(0xFF9C9CA2))
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                store.clearDiskCaches()
                                diskCacheBytes = store.getDiskCacheSizeBytes()
                                statusNote = "Retouch & temp caches cleared"
                            },
                            border = BorderStroke(1.dp, SpectrumBlue)
                        ) {
                            Text("Clear Cache", color = SpectrumBlue)
                        }
                    }
                    "Help & Support" -> {
                        val tips = listOf(
                            "• Hold canvas: Temporary Before / After comparison",
                            "• Two-finger tap: Undo last edit",
                            "• Three-finger tap: Redo edit",
                            "• Pinch in Library Grid: Scale 2 to 5 columns",
                            "• Detail > 2-finger touch: Real-time Sharpen Masking edges"
                        )
                        tips.forEach { Text(it, fontSize = 12.5.sp, color = Color(0xFFDCDCE0)) }
                    }
                    "Rate StudioRAW" -> {
                        Text("Enjoying StudioRAW?", color = Color.White, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (star in 1..5) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                    contentDescription = "$star stars",
                                    tint = if (star <= userRating) Color(0xFFFFB300) else Color(0xFF4A4A4E),
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clickable {
                                            userRating = star
                                            prefs.edit().putInt("user_app_rating", star).apply()
                                            statusNote = "Thank you for rating $star/5 stars!"
                                        }
                                )
                            }
                        }
                    }
                    else -> {
                        Text("No unread alerts. Camera, Catalog & AI engines ready.", fontSize = 13.sp)
                    }
                }
                statusNote?.let {
                    Text(it, color = Color(0xFF4CD964), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
}

@Composable
private fun PreferenceToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 10.dp))
        SpectrumSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun CreateFolderDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    SpectrumModalDialog(
        title = "Create Folder",
        onDismiss = onDismiss,
        confirmLabel = "Create",
        confirmEnabled = folderName.isNotBlank(),
        onConfirm = {
            if (folderName.isNotBlank()) {
                onConfirm(folderName.trim())
                onDismiss()
            }
        }
    ) {
        OutlinedTextField(
            value = folderName,
            onValueChange = { folderName = it },
            label = { Text("Folder Name", fontSize = 12.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = spectrumTextFieldColors()
        )
    }
}

@Composable
fun CreateAlbumDialog(
    folders: List<LibraryFolder>,
    onConfirm: (name: String, folderId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var albumName by remember { mutableStateOf("") }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }

    SpectrumModalDialog(
        title = "Create Album",
        onDismiss = onDismiss,
        confirmLabel = "Create",
        confirmEnabled = albumName.isNotBlank(),
        onConfirm = {
            if (albumName.isNotBlank()) {
                onConfirm(albumName.trim(), selectedFolderId)
                onDismiss()
            }
        }
    ) {
        OutlinedTextField(
            value = albumName,
            onValueChange = { albumName = it },
            label = { Text("Album Name", fontSize = 12.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = spectrumTextFieldColors()
        )
        if (folders.isNotEmpty()) {
            SpectrumSectionHeader(text = "Place in Folder (optional)")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    color = if (selectedFolderId == null) SpectrumBlue else LrRecessedBg,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.8.dp, if (selectedFolderId == null) SpectrumBlue else LrDividerColor),
                    modifier = Modifier.clickable { selectedFolderId = null }
                ) {
                    Text("Top Level", color = Color.White, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
                folders.forEach { folder ->
                    val sel = selectedFolderId == folder.id
                    Surface(
                        color = if (sel) SpectrumBlue else LrRecessedBg,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.8.dp, if (sel) SpectrumBlue else LrDividerColor),
                        modifier = Modifier.clickable { selectedFolderId = folder.id }
                    ) {
                        Text(folder.name, color = Color.White, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun MoveToAlbumDialog(
    albums: List<LibraryAlbum>,
    folders: List<LibraryFolder>,
    selectedCount: Int,
    onMoveToAlbum: (String) -> Unit,
    onCreateAndMove: (name: String, folderId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var newAlbumName by remember { mutableStateOf("") }
    var showCreateInline by remember { mutableStateOf(albums.isEmpty()) }
    var chosenFolderId by remember { mutableStateOf<String?>(null) }

    SpectrumModalDialog(
        title = "Move $selectedCount ${if (selectedCount == 1) "Photo" else "Photos"} to Album",
        onDismiss = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (albums.isNotEmpty()) {
                albums.forEach { album ->
                    val folderName = album.folderId?.let { fid -> folders.firstOrNull { it.id == fid }?.name }
                    Surface(
                        color = LrRecessedBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.8.dp, LrDividerColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onMoveToAlbum(album.id)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_move_to_album),
                                    contentDescription = null,
                                    tint = SpectrumBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(album.name, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                    if (folderName != null) {
                                        Text("in $folderName", color = Color(0xFF9C9CA4), fontSize = 11.sp)
                                    }
                                }
                            }
                            Text("${album.photoUriStrings.size}", color = Color(0xFF9C9CA4), fontSize = 12.sp)
                        }
                    }
                }
            }

            if (!showCreateInline) {
                TextButton(onClick = { showCreateInline = true }) {
                    Text("+ Create New Album", color = SpectrumBlue, fontSize = 13.sp)
                }
            } else {
                HorizontalDivider(color = LrDividerColor)
                OutlinedTextField(
                    value = newAlbumName,
                    onValueChange = { newAlbumName = it },
                    label = { Text("New Album Name", fontSize = 11.5.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = spectrumTextFieldColors()
                )
                if (folders.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        folders.forEach { folder ->
                            val sel = chosenFolderId == folder.id
                            Surface(
                                color = if (sel) SpectrumBlue else LrRecessedBg,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(0.8.dp, if (sel) SpectrumBlue else LrDividerColor),
                                modifier = Modifier.clickable {
                                    chosenFolderId = if (sel) null else folder.id
                                }
                            ) {
                                Text(folder.name, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        if (newAlbumName.isNotBlank()) {
                            onCreateAndMove(newAlbumName.trim(), chosenFolderId)
                            onDismiss()
                        }
                    },
                    enabled = newAlbumName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = SpectrumBlue),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Create Album & Move", color = Color.White)
                }
            }
        }
    }
}

@Composable
fun ConfirmPermanentDeleteDialog(
    devicePhotoCount: Int,
    virtualCopyCount: Int,
    inTrashView: Boolean = false,
    onMoveToTrash: (() -> Unit)? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val canSoftDelete = !inTrashView && onMoveToTrash != null
    val msg = buildString {
        if (canSoftDelete) {
            append("Move ${devicePhotoCount + virtualCopyCount} selected ")
            append(if (devicePhotoCount + virtualCopyCount == 1) "item" else "items")
            append(" to Recently Deleted (Trash)? Items stay recoverable for 60 days before permanent removal.")
            if (devicePhotoCount > 0) {
                append("\n\nYou can also permanently delete from device storage immediately.")
            }
        } else {
            if (devicePhotoCount > 0) {
                append("Permanently delete $devicePhotoCount ")
                append(if (devicePhotoCount == 1) "photo" else "photos")
                append(" from your device? This action cannot be undone.")
            }
            if (virtualCopyCount > 0) {
                if (isNotEmpty()) append("\n\n")
                append("Permanently remove $virtualCopyCount virtual ")
                append(if (virtualCopyCount == 1) "copy" else "copies")
                append(" (original device photos for virtual-copy-only selections remain untouched).")
            }
        }
    }

    SpectrumModalDialog(
        title = when {
            canSoftDelete -> "Move to Recently Deleted?"
            devicePhotoCount > 0 -> "Permanent Delete from Device"
            else -> "Delete Virtual Copy"
        },
        onDismiss = onDismiss,
        confirmLabel = if (canSoftDelete) "Move to Trash (60d)" else "Delete",
        isDestructive = !canSoftDelete,
        onConfirm = {
            if (canSoftDelete) {
                onMoveToTrash?.invoke()
            } else {
                onConfirm()
            }
            onDismiss()
        },
        secondaryActionLabel = if (canSoftDelete) "Permanent Delete" else null,
        secondaryActionDestructive = canSoftDelete,
        onSecondaryAction = if (canSoftDelete) {
            {
                onConfirm()
                onDismiss()
            }
        } else null
    ) {
        Text(text = msg, color = Color(0xFFD0D0D6), fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
fun LibrarySlideshowDialog(
    photos: List<MediaAsset>,
    onClose: () -> Unit
) {
    if (photos.isEmpty()) return
    val context = LocalContext.current
    var currentIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }

    LaunchedEffect(isPlaying, photos.size) {
        if (!isPlaying) return@LaunchedEffect
        while (isActive) {
            delay(3200L)
            currentIndex = (currentIndex + 1) % photos.size
        }
    }

    val currentAsset = photos[currentIndex.coerceIn(0, photos.lastIndex)]
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = currentAsset.uriString) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(currentAsset.uri, Size(1440, 1440), null)
                } else {
                    context.contentResolver.openInputStream(currentAsset.uri)?.use { BitmapFactory.decodeStream(it) }
                }
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = currentAsset.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = Color(0x88000000), shape = RoundedCornerShape(16.dp)) {
                    Text(
                        text = "${currentIndex + 1} / ${photos.size} • ${currentAsset.fileName}",
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(painter = painterResource(R.drawable.ic_lr_close), contentDescription = "Close Slideshow", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            Surface(
                color = Color(0xBB161618),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    IconButton(onClick = {
                        currentIndex = (currentIndex - 1 + photos.size) % photos.size
                    }) {
                        Icon(painter = painterResource(R.drawable.ic_lr_variation_prev), contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Surface(
                        color = SpectrumBlue,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.clickable { isPlaying = !isPlaying }
                    ) {
                        Text(
                            text = if (isPlaying) "Pause" else "Play",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp)
                        )
                    }
                    IconButton(onClick = {
                        currentIndex = (currentIndex + 1) % photos.size
                    }) {
                        Icon(painter = painterResource(R.drawable.ic_lr_variation_next), contentDescription = "Next", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

@Serializable
data class PublishedCommunityPost(
    val id: String,
    val title: String,
    val author: String = "@you",
    val category: String = "Cinematic",
    val gear: String = "StudioRAW Darkroom",
    val recipe: com.cleanlr.model.EditRecipe
)

private data class CommunityShowcasePost(
    val id: String,
    val title: String,
    val author: String,
    val category: String,
    val gear: String,
    val preset: Preset,
    val defaultFollowed: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InteractiveCommunityWorkspace(
    photos: List<MediaAsset>,
    onOpenWithPreset: (MediaAsset, Preset) -> Unit,
    onPickPhoto: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_community_prefs", Context.MODE_PRIVATE) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFeedTab by remember { mutableStateOf("For you") }
    var selectedCategory by remember { mutableStateOf("All") }
    var showAllInspirationSheet by remember { mutableStateOf(false) }
    var remixedStatus by remember { mutableStateOf<String?>(null) }
    var likedIds by remember { mutableStateOf(setOf<String>()) }
    var followedAuthors by remember {
        val saved = prefs.getStringSet("followed_authors", setOf("@arjun_raw", "@siddhu_lens", "@you")) ?: setOf("@arjun_raw", "@siddhu_lens", "@you")
        mutableStateOf(saved.toSet())
    }
    val feedTabs = listOf("For you", "Featured", "New", "Following", "Remixes")
    val popularCategories = listOf("All", "Landscape", "Travel", "People", "Cinematic", "Vintage")

    val allPresets = remember { PresetManager.ALL_PRESETS }
    val userPublishedJson = remember { prefs.getString("user_published_posts", null) }
    val posts = remember(allPresets, userPublishedJson) {
        val communityJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val userPosts = runCatching {
            if (userPublishedJson.isNullOrBlank()) emptyList()
            else communityJson.decodeFromString<List<PublishedCommunityPost>>(userPublishedJson).map { p ->
                CommunityShowcasePost(
                    id = p.id,
                    title = p.title,
                    author = p.author,
                    category = p.category,
                    gear = p.gear,
                    preset = Preset(
                        id = "preset_${p.id}",
                        name = p.title,
                        group = p.category,
                        recipe = p.recipe,
                        description = "Shared from StudioRAW (${p.category})",
                        isCustom = true
                    ),
                    defaultFollowed = true
                )
            }
        }.getOrDefault(emptyList())

        val find: (String) -> Preset = { key ->
            allPresets.firstOrNull { it.name.contains(key, ignoreCase = true) } ?: allPresets.first()
        }
        userPosts + listOf(
            CommunityShowcasePost(
                id = "c1",
                title = "Golden Hour Anamorphic Glow",
                author = "@arjun_raw",
                category = "Cinematic",
                gear = "35mm f/1.4 • ISO 100 • 1/1000s",
                preset = find("Teal"),
                defaultFollowed = true
            ),
            CommunityShowcasePost(
                id = "c2",
                title = "Editorial Skin & Soft Highlights",
                author = "@meera.frames",
                category = "People",
                gear = "85mm f/1.2 • ISO 160 • 1/400s",
                preset = find("Portrait")
            ),
            CommunityShowcasePost(
                id = "c3",
                title = "Alpine Contrast & Deep Sky",
                author = "@siddhu_lens",
                category = "Landscape",
                gear = "24mm f/4 • ISO 64 • 1/250s",
                preset = find("Landscape"),
                defaultFollowed = true
            ),
            CommunityShowcasePost(
                id = "c4",
                title = "Kyoto Torii & Lantern Film",
                author = "@filmgrain.lab",
                category = "Travel",
                gear = "50mm f/1.8 • ISO 400 • 1/500s",
                preset = find("Vintage")
            ),
            CommunityShowcasePost(
                id = "c5",
                title = "Velvia Twilight Ridge",
                author = "@siddhu_lens",
                category = "Landscape",
                gear = "16-35mm f/2.8 • ISO 100 • 1/125s",
                preset = find("Velvia"),
                defaultFollowed = true
            ),
            CommunityShowcasePost(
                id = "c6",
                title = "Studio Silver Monochrome",
                author = "@noir_atelier",
                category = "People",
                gear = "50mm f/1.2 • ISO 200 • 1/320s",
                preset = find("B&W")
            ),
            CommunityShowcasePost(
                id = "c7",
                title = "Monsoon Dusk Overpasses",
                author = "@arjun_raw",
                category = "Travel",
                gear = "28mm f/1.4 • ISO 800 • 1/120s",
                preset = find("Cyberpunk"),
                defaultFollowed = true
            )
        )
    }

    val filteredPosts = remember(selectedCategory, activeFeedTab, searchQuery, followedAuthors, posts) {
        posts.filter { post ->
            val feedOk = when (activeFeedTab) {
                "Following" -> post.author in followedAuthors
                "Remixes" -> true
                else -> true
            }
            val catOk = selectedCategory == "All" || post.category.equals(selectedCategory, ignoreCase = true)
            val q = searchQuery.trim()
            val queryOk = q.isEmpty() ||
                post.title.contains(q, ignoreCase = true) ||
                post.author.contains(q, ignoreCase = true) ||
                post.category.contains(q, ignoreCase = true) ||
                post.gear.contains(q, ignoreCase = true) ||
                post.preset.name.contains(q, ignoreCase = true)
            feedOk && catOk && queryOk
        }
    }

    if (showAllInspirationSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAllInspirationSheet = false },
            containerColor = Color(0xFF141416),
            contentColor = Color.White
        ) {
            Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f)) {
                OfflineLearnWorkspace(
                    photos = photos,
                    onTryRecipeOnPhoto = { asset, preset ->
                        showAllInspirationSheet = false
                        onOpenWithPreset(asset, preset)
                    },
                    onPickPhoto = {
                        showAllInspirationSheet = false
                        onPickPhoto()
                    }
                )
            }
        }
    }

    var liveRemotePosts by remember { mutableStateOf<List<com.cleanlr.storage.CloudSyncClient.RemoteCommunityPost>>(emptyList()) }
    var isLiveServerConnected by remember { mutableStateOf(false) }
    var isLiveLoading by remember { mutableStateOf(false) }
    var liveRefreshCounter by remember { mutableIntStateOf(0) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(liveRefreshCounter) {
        while (true) {
            isLiveLoading = true
            val res = com.cleanlr.storage.CloudSyncClient(context).fetchCommunityPosts()
            isLiveLoading = false
            res.onSuccess { fetched ->
                liveRemotePosts = fetched
                isLiveServerConnected = true
            }.onFailure {
                isLiveServerConnected = false
            }
            kotlinx.coroutines.delay(60_000L)
        }
    }

    val liveMappedPosts = remember(liveRemotePosts) {
        liveRemotePosts.map { remote ->
            val r = remote.recipeJson
            val bObj = r["basic"] as? kotlinx.serialization.json.JsonObject
            val pObj = r["presence"] as? kotlinx.serialization.json.JsonObject
            fun jFloat(obj: kotlinx.serialization.json.JsonObject?, key: String, def: Float): Float {
                val prim = obj?.get(key) as? kotlinx.serialization.json.JsonPrimitive ?: return def
                return prim.content.toFloatOrNull() ?: def
            }
            fun jBool(obj: kotlinx.serialization.json.JsonObject?, key: String, def: Boolean): Boolean {
                val prim = obj?.get(key) as? kotlinx.serialization.json.JsonPrimitive ?: return def
                return prim.content.toBooleanStrictOrNull() ?: def
            }
            val parsedRecipe = com.cleanlr.model.EditRecipe(
                profile = (r["profile"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Adobe Color",
                isBlackAndWhite = jBool(r, "isBlackAndWhite", false),
                basic = com.cleanlr.model.BasicAdjustments(
                    exposure = jFloat(bObj, "exposure", 0f),
                    contrast = jFloat(bObj, "contrast", 0f),
                    highlights = jFloat(bObj, "highlights", 0f),
                    shadows = jFloat(bObj, "shadows", 0f),
                    whites = jFloat(bObj, "whites", 0f),
                    blacks = jFloat(bObj, "blacks", 0f),
                    temperature = jFloat(bObj, "temperature", 5500f),
                    tint = jFloat(bObj, "tint", 0f)
                ),
                presence = com.cleanlr.model.PresenceAdjustments(
                    texture = jFloat(pObj, "texture", 0f),
                    clarity = jFloat(pObj, "clarity", 0f),
                    dehaze = jFloat(pObj, "dehaze", 0f),
                    vibrance = jFloat(pObj, "vibrance", 0f),
                    saturation = jFloat(pObj, "saturation", 0f)
                )
            ).syncLegacyFields()
            CommunityShowcasePost(
                id = remote.id,
                title = remote.title,
                author = remote.authorName,
                category = remote.category,
                gear = "${remote.remixesCount} remixes • ${remote.likesCount} likes",
                preset = Preset(
                    id = "live_${remote.id}",
                    name = remote.title,
                    group = remote.category,
                    recipe = parsedRecipe,
                    description = "Live Community Look by ${remote.authorName}"
                )
            )
        }
    }

    val liveOrOfflineFeed = remember(liveMappedPosts, filteredPosts, selectedCategory, activeFeedTab) {
        if (liveMappedPosts.isEmpty()) {
            filteredPosts
        } else {
            val baseLive = when (activeFeedTab) {
                "Following" -> liveMappedPosts.filter { it.author in followedAuthors || it.author == "@you" }
                "Featured" -> liveMappedPosts.filter { selectedCategory == "All" || it.category.equals(selectedCategory, ignoreCase = true) }
                else -> liveMappedPosts
            }
            val merged = (baseLive + filteredPosts.filter { off -> baseLive.none { it.title.equals(off.title, ignoreCase = true) } })
            merged.ifEmpty { liveMappedPosts }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0B))
    ) {
        // Live Backend Status Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF121215))
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (isLiveServerConnected) Color(0xFF4CD964) else Color(0xFF8A8A94))
                )
                Text(
                    text = when {
                        isLiveLoading -> "Syncing live Community feed..."
                        isLiveServerConnected -> "Live Community • ${liveRemotePosts.size} server presets"
                        else -> "StudioRAW Discover Feed • Auto-updating"
                    },
                    color = if (isLiveServerConnected) Color(0xFF9AE8B0) else Color(0xFFA0A0A8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                text = "Refresh",
                color = SpectrumBlue,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { liveRefreshCounter++ }
            )
        }
        // 1. Authentic Horizontal Underline Tab Strip: For you | Featured | New | Following | Remixes (Screenshot 201235)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            feedTabs.forEach { tab ->
                val isTabActive = activeFeedTab == tab
                Column(
                    modifier = Modifier
                        .clickable { activeFeedTab = tab }
                        .padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = tab,
                        color = if (isTabActive) Color.White else Color(0xFFA0A0A6),
                        fontSize = 15.sp,
                        fontWeight = if (isTabActive) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .height(2.dp)
                            .background(if (isTabActive) Color.White else Color.Transparent)
                    )
                }
            }
        }

        HorizontalDivider(color = Color(0xFF1E1E22), thickness = 0.7.dp)

        remixedStatus?.let { msg ->
            Surface(
                color = Color(0xFF1B2E45),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(msg, color = Color(0xFF7CC0FF), fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            if (activeFeedTab == "For you") {
                item(key = "featured_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_star_filled),
                                contentDescription = null,
                                tint = SpectrumBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Featured",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "View all",
                            color = Color(0xFFB8B8BE),
                            fontSize = 13.5.sp,
                            modifier = Modifier.clickable { activeFeedTab = "Featured" }
                        )
                    }
                }

                item(key = "featured_carousel") {
                    val featuredFeed = remember(liveMappedPosts, posts) {
                        if (liveMappedPosts.isNotEmpty()) (liveMappedPosts + posts).distinctBy { it.id } else posts
                    }
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(featuredFeed.take(6), key = { _, p -> "feat_${p.id}" }) { idx, post ->
                            val cardWidth = if (idx % 2 == 0) 174.dp else 258.dp
                            val samplePhoto = if (photos.isNotEmpty()) photos[idx % photos.size] else null
                            val sampleBitmap by produceState<Bitmap?>(
                                initialValue = null,
                                key1 = samplePhoto?.uriString,
                                key2 = "feat_${post.id}"
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    loadCommunityThumbnail(
                                        context = context,
                                        uri = samplePhoto?.uri,
                                        postIndex = idx,
                                        category = post.category
                                    )
                                }
                            }
                            val isLiked = post.id in likedIds
                            Column(modifier = Modifier.width(cardWidth)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(242.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF222225))
                                        .clickable {
                                            val firstPhoto = photos.firstOrNull()
                                            if (firstPhoto != null) {
                                                onOpenWithPreset(firstPhoto, post.preset)
                                            } else {
                                                remixedStatus = "Loaded '${post.preset.name}' — import a photo to apply"
                                                onPickPhoto()
                                            }
                                        }
                                ) {
                                    sampleBitmap?.let { bmp ->
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = post.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.BottomStart)
                                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB000000))))
                                            .padding(10.dp)
                                    ) {
                                        Text(
                                            text = post.title,
                                            color = Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 4.dp),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.clickable {
                                            val firstPhoto = photos.firstOrNull()
                                            if (firstPhoto != null) onOpenWithPreset(firstPhoto, post.preset) else onPickPhoto()
                                        }
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_community_remix_arrows),
                                            contentDescription = "Remixes",
                                            tint = Color(0xFFC8C8CE),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text("${10 + idx * 4}", color = Color(0xFFC8C8CE), fontSize = 12.sp)
                                    }
                                    Spacer(Modifier.width(18.dp))
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_star_filled),
                                        contentDescription = "Favorite",
                                        tint = if (isLiked) Color(0xFFFF4D6D) else Color(0xFFC8C8CE),
                                        modifier = Modifier
                                            .size(17.dp)
                                            .clickable {
                                                val delta = if (isLiked) -1 else 1
                                                likedIds = if (isLiked) likedIds - post.id else likedIds + post.id
                                                if (isLiveServerConnected) {
                                                    coroutineScope.launch {
                                                        com.cleanlr.storage.CloudSyncClient(context).likeCommunityPost(post.id, delta)
                                                    }
                                                }
                                            }
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "get_inspired_block") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 22.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Get inspired",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "View all",
                                color = Color(0xFFB8B8BE),
                                fontSize = 13.5.sp,
                                modifier = Modifier.clickable { showAllInspirationSheet = true }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Explore what else is out there",
                            color = Color(0xFFB4B4BA),
                            fontSize = 13.5.sp
                        )
                        Spacer(Modifier.height(22.dp))
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            OutlinedButton(
                                onClick = { showAllInspirationSheet = true },
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.5.dp, Color.White),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "All inspiration",
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                item(key = "popular_categories") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 14.dp)
                    ) {
                        Text(
                            text = "Popular categories",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                        androidx.compose.foundation.lazy.LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(popularCategories, key = { _, c -> "pop_$c" }) { catIdx, cat ->
                                val isSel = selectedCategory == cat
                                val catThumb by produceState<Bitmap?>(initialValue = null, key1 = cat) {
                                    value = withContext(Dispatchers.IO) {
                                        renderCommunitySampleBitmap(category = cat, variantIndex = catIdx)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .width(114.dp)
                                        .height(66.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(
                                            width = if (isSel) 1.5.dp else 0.5.dp,
                                            color = if (isSel) SpectrumBlue else Color(0xFF2E2E32),
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable {
                                            selectedCategory = cat
                                            activeFeedTab = "Featured"
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    catThumb?.let { bmp ->
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = cat,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color(0x78000000)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = cat,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "category_chips_sub") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        popularCategories.forEach { cat ->
                            val sel = cat == selectedCategory
                            Surface(
                                color = if (sel) SpectrumBlue else Color(0xFF222226),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.clickable { selectedCategory = cat }
                            ) {
                                Text(
                                    text = cat,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                itemsIndexed(liveOrOfflineFeed, key = { _, p -> p.id }) { idx, post ->
                    var showAfterPreview by remember { mutableStateOf(true) }
                    val samplePhoto = if (photos.isNotEmpty()) photos[idx % photos.size] else null
                    val sampleBitmap by produceState<Bitmap?>(
                        initialValue = null,
                        key1 = samplePhoto?.uriString,
                        key2 = post.id
                    ) {
                        value = withContext(Dispatchers.IO) {
                            loadCommunityThumbnail(
                                context = context,
                                uri = samplePhoto?.uri,
                                postIndex = idx,
                                category = post.category
                            )
                        }
                    }
                    val presetMatrixFilter = remember(post.preset.recipe) {
                        val b = post.preset.recipe.basic
                        val p = post.preset.recipe.presence
                        val contrastScale = 1f + (b.contrast / 220f)
                        val expGain = Math.pow(2.0, b.exposure.toDouble()).toFloat().coerceIn(0.55f, 1.85f)
                        val totalScale = contrastScale * expGain
                        val contrastTranslate = 128f * (1f - contrastScale) + (b.blacks * 0.25f)
                        val sat = (1f + (p.saturation + p.vibrance * 0.5f) / 100f).coerceIn(0.0f, 1.8f)
                        val tempWarm = ((b.temperature - 5500f) / 4500f).coerceIn(-0.25f, 0.25f)
                        val satMat = android.graphics.ColorMatrix().apply { setSaturation(sat) }
                        val toneMat = android.graphics.ColorMatrix(
                            floatArrayOf(
                                totalScale * (1f + tempWarm * 0.35f), 0f, 0f, 0f, contrastTranslate,
                                0f, totalScale, 0f, 0f, contrastTranslate,
                                0f, 0f, totalScale * (1f - tempWarm * 0.35f), 0f, contrastTranslate,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                        satMat.postConcat(toneMat)
                        androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                            androidx.compose.ui.graphics.ColorMatrix(satMat.array)
                        )
                    }
                    val isAuthorFollowed = post.author in followedAuthors

                    Surface(
                        color = Color(0xFF1B1B1E),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, Color(0xFF2E2E34)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .background(Color(0xFF141418))
                                    .clickable { showAfterPreview = !showAfterPreview }
                            ) {
                                sampleBitmap?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = post.title,
                                        contentScale = ContentScale.Crop,
                                        colorFilter = if (showAfterPreview) presetMatrixFilter else null,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(Color.Transparent, Color(0x28000000), Color(0xCC000000))
                                                )
                                            )
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.TopStart)
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = Color(0xAA000000),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(
                                            text = if (showAfterPreview) "AFTER • Tap for Before" else "ORIGINAL • Tap for After",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                    Surface(
                                        color = if (isAuthorFollowed) spectrum_400_blue else Color(0xAA000000),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, if (isAuthorFollowed) SpectrumBlue else Color(0x66FFFFFF)),
                                        modifier = Modifier.clickable {
                                            val updated = if (isAuthorFollowed) followedAuthors - post.author else followedAuthors + post.author
                                            followedAuthors = updated
                                            prefs.edit().putStringSet("followed_authors", updated).apply()
                                        }
                                    ) {
                                        Text(
                                            text = if (isAuthorFollowed) "Following" else "+ Follow",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(14.dp)
                                ) {
                                    Text(post.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text("${post.author} • ${post.gear}", color = Color(0xFFD6D6DC), fontSize = 11.sp)
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Preset: ${post.preset.name}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(post.preset.description, color = Color(0xFF8E8E94), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Surface(
                                    color = SpectrumBlue,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.clickable {
                                        if (isLiveServerConnected) {
                                            coroutineScope.launch {
                                                com.cleanlr.storage.CloudSyncClient(context).remixCommunityPost(post.id)
                                            }
                                        }
                                        val firstPhoto = photos.firstOrNull()
                                        if (firstPhoto != null) {
                                            onOpenWithPreset(firstPhoto, post.preset)
                                        } else {
                                            remixedStatus = "Loaded preset '${post.preset.name}' — import a photo to apply"
                                            onPickPhoto()
                                        }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_lr_community_remix_arrows),
                                            contentDescription = "Remix",
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text("Remix Edit", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

private suspend fun loadCommunityThumbnail(
    context: Context,
    uri: Uri?,
    postIndex: Int = 0,
    category: String = "Featured"
): Bitmap {
    if (uri != null) {
        val loaded = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(480, 480), null)
            } else {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
        }.getOrNull()
        if (loaded != null) return loaded
    }
    return renderCommunitySampleBitmap(category = category, variantIndex = postIndex)
}

/**
 * Generates an authentic, detailed procedural photographic scene bitmap fallback
 * when device gallery has no photos, ensuring Community thumbnails always render rich scenes.
 */
private fun renderCommunitySampleBitmap(category: String, variantIndex: Int): Bitmap {
    val w = 640
    val h = 420
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    when (category) {
        "Portraits" -> {
            // Warm studio backdrop with soft directional key light & bokeh orbs
            paint.shader = RadialGradient(
                w * 0.52f, h * 0.36f, w * 0.65f,
                intArrayOf(0xFFE5B392.toInt(), 0xFF7B4E3C.toInt(), 0xFF1F1614.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null

            // Soft bokeh light circles
            val bokehColors = intArrayOf(0x44FFD4A3, 0x33FF9E6D, 0x38FFF1DC)
            for (i in 0 until 12) {
                paint.color = bokehColors[i % bokehColors.size]
                val bx = ((i * 137 + variantIndex * 53) % (w - 80)) + 40f
                val by = ((i * 89 + 29) % (h - 80)) + 40f
                val br = 18f + (i % 4) * 14f
                canvas.drawCircle(bx, by, br, paint)
            }

            // Stylized portrait silhouette with warm rim highlight
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xAAFFE2C2.toInt()
            }
            val silPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    w * 0.35f, h * 0.2f, w * 0.65f, h.toFloat(),
                    0xFF4A3128.toInt(), 0xFF1A1210.toInt(), Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(w * 0.506f, h * 0.37f, 64f, rimPaint)
            canvas.drawCircle(w * 0.50f, h * 0.37f, 62f, silPaint)
            val shoulders = Path().apply {
                moveTo(w * 0.24f, h.toFloat())
                quadTo(w * 0.33f, h * 0.56f, w * 0.50f, h * 0.55f)
                quadTo(w * 0.67f, h * 0.56f, w * 0.76f, h.toFloat())
                close()
            }
            canvas.drawPath(shoulders, silPaint)
        }
        "Landscapes" -> {
            // Alpine mountain sunset sky
            paint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.62f,
                intArrayOf(0xFF183A63.toInt(), 0xFF487EB0.toInt(), 0xFFF3B37A.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w.toFloat(), h * 0.62f, paint)
            paint.shader = null

            // Sun glow & clouds
            paint.shader = RadialGradient(
                w * 0.68f, h * 0.42f, 110f,
                intArrayOf(0xFFFFF4D2.toInt(), 0x88F5B461.toInt(), 0x00F5B461),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w * 0.68f, h * 0.42f, 110f, paint)
            paint.shader = null

            // Far snowy ridge
            val farRidge = Path().apply {
                moveTo(0f, h * 0.62f)
                lineTo(w * 0.14f, h * 0.41f)
                lineTo(w * 0.29f, h * 0.50f)
                lineTo(w * 0.46f, h * 0.31f)
                lineTo(w * 0.62f, h * 0.48f)
                lineTo(w * 0.80f, h * 0.34f)
                lineTo(w.toFloat(), h * 0.54f)
                lineTo(w.toFloat(), h * 0.68f)
                lineTo(0f, h * 0.68f)
                close()
            }
            paint.color = 0xFF3E5673.toInt()
            canvas.drawPath(farRidge, paint)

            // Mid ridge & snow caps
            val midRidge = Path().apply {
                moveTo(0f, h * 0.68f)
                lineTo(w * 0.22f, h * 0.48f)
                lineTo(w * 0.42f, h * 0.59f)
                lineTo(w * 0.66f, h * 0.44f)
                lineTo(w.toFloat(), h * 0.63f)
                lineTo(w.toFloat(), h * 0.70f)
                lineTo(0f, h * 0.70f)
                close()
            }
            paint.color = 0xFF23374D.toInt()
            canvas.drawPath(midRidge, paint)

            // Reflective alpine lake
            paint.shader = LinearGradient(
                0f, h * 0.66f, 0f, h.toFloat(),
                0xFF2C4D6E.toInt(), 0xFF101D2B.toInt(), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, h * 0.66f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            paint.color = 0x55FFD699
            for (r in 0 until 9) {
                val ry = h * 0.70f + r * 12f
                val halfW = (70f - r * 5f).coerceAtLeast(14f)
                canvas.drawLine(w * 0.68f - halfW, ry, w * 0.68f + halfW, ry, paint)
            }

            // Foreground pine trees
            paint.color = 0xFF0E1821.toInt()
            for (t in 0 until 7) {
                val tx = 28f + t * 28f
                val th = 55f + (t % 3) * 22f
                val tree = Path().apply {
                    moveTo(tx, h.toFloat() - th)
                    lineTo(tx - 16f, h.toFloat())
                    lineTo(tx + 16f, h.toFloat())
                    close()
                }
                canvas.drawPath(tree, paint)
            }
        }
        "Vintage" -> {
            // Retro streetlamp dusk alley scene with analog tone
            paint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0xFF232533.toInt(), 0xFF6B5344.toInt(), 0xFF211C18.toInt()),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null

            // Perspective buildings
            paint.color = 0xFF1C1917.toInt()
            canvas.drawRect(0f, h * 0.14f, w * 0.28f, h * 0.85f, paint)
            canvas.drawRect(w * 0.72f, h * 0.18f, w.toFloat(), h * 0.85f, paint)

            // Warm lit windows
            paint.color = 0xCCF5BD75.toInt()
            for (wy in 0 until 4) {
                canvas.drawRect(36f, 84f + wy * 56f, 72f, 114f + wy * 56f, paint)
                canvas.drawRect(102f, 84f + wy * 56f, 138f, 114f + wy * 56f, paint)
                canvas.drawRect(w - 130f, 100f + wy * 56f, w - 94f, 130f + wy * 56f, paint)
            }

            // Street surface & warm lamp glow
            val road = Path().apply {
                moveTo(w * 0.28f, h * 0.62f)
                lineTo(w * 0.72f, h * 0.62f)
                lineTo(w.toFloat(), h.toFloat())
                lineTo(0f, h.toFloat())
                close()
            }
            paint.color = 0xFF2A2622.toInt()
            canvas.drawPath(road, paint)

            paint.shader = RadialGradient(
                w * 0.42f, h * 0.42f, 95f,
                intArrayOf(0xFFFFE4A8.toInt(), 0x77E89E52.toInt(), 0x00E89E52),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w * 0.42f, h * 0.42f, 95f, paint)
            paint.shader = null
        }
        else -> {
            // Cinematic Sunset Horizon & Coastal Silhouette
            paint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.65f,
                intArrayOf(0xFF0E2439.toInt(), 0xFF2E6171.toInt(), 0xFFE58A4E.toInt()),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w.toFloat(), h * 0.65f, paint)
            paint.shader = null

            // Sun disc & glow
            paint.shader = RadialGradient(
                w * 0.50f, h * 0.52f, 130f,
                intArrayOf(0xFFFFF7DC.toInt(), 0xAAFFAE5C.toInt(), 0x00FFAE5C),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w * 0.50f, h * 0.52f, 130f, paint)
            paint.shader = null
            paint.color = 0xFFFFF2C6.toInt()
            canvas.drawCircle(w * 0.50f, h * 0.52f, 28f, paint)

            // Clouds
            paint.color = 0x44FFFFFF
            canvas.drawOval(w * 0.14f, h * 0.22f, w * 0.42f, h * 0.30f, paint)
            canvas.drawOval(w * 0.58f, h * 0.18f, w * 0.86f, h * 0.26f, paint)

            // Ocean + shimmering sun path
            paint.shader = LinearGradient(
                0f, h * 0.63f, 0f, h.toFloat(),
                0xFF1E3B4D.toInt(), 0xFF0B151E.toInt(), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, h * 0.63f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            paint.color = 0x66FFCE82
            for (i in 0 until 10) {
                val y = h * 0.66f + i * 13f
                val span = 88f - i * 6f
                canvas.drawLine(w * 0.5f - span, y, w * 0.5f + span, y, paint)
            }

            // Headland cliff silhouette
            val headland = Path().apply {
                moveTo(0f, h * 0.55f)
                lineTo(w * 0.26f, h * 0.60f)
                lineTo(w * 0.38f, h * 0.66f)
                lineTo(0f, h * 0.69f)
                close()
            }
            paint.color = 0xFF111820.toInt()
            canvas.drawPath(headland, paint)
        }
    }
    return bmp
}

private data class OfflineLearnStep(
    val toolName: String,
    val instruction: String,
    val exposureDelta: Float = 0f,
    val contrastDelta: Float = 0f,
    val warmthDelta: Float = 0f,
    val saturationFactor: Float = 1f
)

private data class OfflineLearnTutorial(
    val id: String,
    val title: String,
    val category: String,
    val durationLabel: String,
    val summary: String,
    val presetCategory: String,
    val sceneTheme: String,
    val steps: List<OfflineLearnStep>
)

private fun buildLearnStepPreview(base: Bitmap, steps: List<OfflineLearnStep>, upToStep: Int): Bitmap {
    val w = base.width
    val h = base.height
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    var exp = 0f
    var con = 0f
    var warm = 0f
    var sat = 1f
    val activeCount = (upToStep + 1).coerceIn(0, steps.size)
    for (i in 0 until activeCount) {
        exp += steps[i].exposureDelta
        con += steps[i].contrastDelta
        warm += steps[i].warmthDelta
        sat *= steps[i].saturationFactor
    }
    val pixels = IntArray(w * h)
    base.getPixels(pixels, 0, w, 0, 0, w, h)
    val gain = Math.pow(2.0, exp.toDouble()).toFloat()
    val conScale = 1f + con * 0.5f
    for (i in pixels.indices) {
        val c = pixels[i]
        var r = ((c shr 16) and 0xFF) / 255f * gain
        var g = ((c shr 8) and 0xFF) / 255f * gain
        var b = (c and 0xFF) / 255f * gain
        r = ((r - 0.5f) * conScale + 0.5f) + warm * 0.14f
        g = ((g - 0.5f) * conScale + 0.5f) + warm * 0.03f
        b = ((b - 0.5f) * conScale + 0.5f) - warm * 0.14f
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        r = luma + (r - luma) * sat
        g = luma + (g - luma) * sat
        b = luma + (b - luma) * sat
        val ri = (r.coerceIn(0f, 1f) * 255f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f).toInt()
        pixels[i] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
    out.setPixels(pixels, 0, w, 0, 0, w, h)
    return out
}

@Composable
fun OfflineLearnWorkspace(
    photos: List<MediaAsset>,
    onTryRecipeOnPhoto: (MediaAsset, Preset) -> Unit,
    onPickPhoto: () -> Unit
) {
    val tutorials = remember {
        listOf(
            OfflineLearnTutorial(
                id = "learn_portrait_glow",
                title = "Portrait Glow & Eye Pop",
                category = "Portrait",
                durationLabel = "3 Steps • Offline",
                summary = "Lift skin shadows smoothly, isolate Subject eyes via Select People, and soften highlights.",
                presetCategory = "Portrait",
                sceneTheme = "Portraits",
                steps = listOf(
                    OfflineLearnStep("Light", "Increase Exposure +0.28 and lift Shadows +26 for balanced skin midtones.", exposureDelta = 0.25f),
                    OfflineLearnStep("Color", "Warm Temp slightly and enhance Vibrance +15 without over-saturating skin.", warmthDelta = 0.30f, saturationFactor = 1.12f),
                    OfflineLearnStep("Masking", "Add Select People -> Iris & Pupil (+0.30 Clarity, +12 Exposure) & smooth Face Skin.", contrastDelta = 0.22f)
                )
            ),
            OfflineLearnTutorial(
                id = "learn_golden_sky",
                title = "Golden Hour Sky & Cliff Contrast",
                category = "Landscape",
                durationLabel = "3 Steps • Offline",
                summary = "Recover sunlit highlights and shape dramatic foreground silhouettes with Select Sky + Linear Mask.",
                presetCategory = "Landscape",
                sceneTheme = "Landscapes",
                steps = listOf(
                    OfflineLearnStep("Light", "Recover Highlights -45 and open Shadows +20 for cliff texture.", exposureDelta = 0.12f, contrastDelta = 0.18f),
                    OfflineLearnStep("Color", "Push Warmth +0.45 and Vibrance +20 for sunset amber glow.", warmthDelta = 0.45f, saturationFactor = 1.24f),
                    OfflineLearnStep("Masking", "Use Select Sky with Dehaze +18 to deepen upper sky gradient contrast.", contrastDelta = 0.20f)
                )
            ),
            OfflineLearnTutorial(
                id = "learn_teal_orange",
                title = "Cinema Teal & Orange Grading",
                category = "Color Grading",
                durationLabel = "3 Steps • Offline",
                summary = "Balance cool azure shadows with crisp warm highlights using 3-Way Color Grading wheels.",
                presetCategory = "Cinematic",
                sceneTheme = "Cinematic",
                steps = listOf(
                    OfflineLearnStep("Tone Curve", "Lift black point slightly (+8%) for soft cinema shadow rolloff.", exposureDelta = 0.10f),
                    OfflineLearnStep("Color Grading", "Push Shadows toward 205° Teal and Highlights toward 38° Amber.", warmthDelta = -0.15f, saturationFactor = 1.15f),
                    OfflineLearnStep("Effects", "Add subtle Texture +12 and negative Vignette -14 to frame the subject.", contrastDelta = 0.28f, warmthDelta = 0.28f)
                )
            ),
            OfflineLearnTutorial(
                id = "learn_matte_vintage",
                title = "Matte Analog Film Look",
                category = "Color Grading",
                durationLabel = "3 Steps • Offline",
                summary = "Emulate classic silver-halide prints with lifted matte blacks and subtle film grain.",
                presetCategory = "Vintage",
                sceneTheme = "Vintage",
                steps = listOf(
                    OfflineLearnStep("Curves", "Raise bottom-left tone curve anchor for creamy faded blacks.", exposureDelta = 0.18f, contrastDelta = -0.18f),
                    OfflineLearnStep("Color Mix", "Reduce Greens saturation -22 and warm Reds +8 for nostalgic palette.", warmthDelta = 0.35f, saturationFactor = 0.85f),
                    OfflineLearnStep("Grain", "Enable Effects -> Grain Amount 24, Size 28 for organic texture.", contrastDelta = 0.15f)
                )
            ),
            OfflineLearnTutorial(
                id = "learn_mask_stack",
                title = "Precision Intersect Masking",
                category = "Masking",
                durationLabel = "3 Steps • Offline",
                summary = "Combine AI Subject with Linear or Color Range intersects for studio lighting control.",
                presetCategory = "B&W",
                sceneTheme = "Portraits",
                steps = listOf(
                    OfflineLearnStep("AI Mask", "Tap + Mask -> Select Subject to isolate foreground silhouette.", contrastDelta = 0.15f),
                    OfflineLearnStep("Intersect", "Open floating mask menu -> Intersect with Linear Gradient for key light.", exposureDelta = 0.20f),
                    OfflineLearnStep("Refine", "Tune Overlay Opacity & Invert duplicate mask to subtly darken backdrop.", contrastDelta = 0.25f)
                )
            )
        )
    }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember { listOf("All", "Portrait", "Landscape", "Color Grading", "Masking") }
    var expandedId by remember { mutableStateOf(tutorials.first().id) }
    var activeStepByTutorial by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var showOriginalByTutorial by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    val visibleTutorials = remember(selectedCategory) {
        if (selectedCategory == "All") tutorials else tutorials.filter { it.category == selectedCategory }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { cat ->
                val selected = selectedCategory == cat
                Surface(
                    color = if (selected) SpectrumBlue else Color(0xFF1F1F23),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.clickable { selectedCategory = cat }
                ) {
                    Text(
                        text = cat,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(visibleTutorials) { idx, tut ->
                val isExpanded = expandedId == tut.id
                val activeStep = activeStepByTutorial[tut.id] ?: tut.steps.lastIndex
                val showOrig = showOriginalByTutorial[tut.id] == true
                val baseBmp = remember(tut.sceneTheme, idx) {
                    renderCommunitySampleBitmap(tut.sceneTheme, variantIndex = idx)
                }
                val stepPreviewBmp = remember(tut.id, activeStep, showOrig) {
                    if (showOrig) baseBmp else buildLearnStepPreview(baseBmp, tut.steps, activeStep)
                }
                val matchingPreset = remember(tut.presetCategory) {
                    PresetManager.ALL_PRESETS.firstOrNull {
                        it.group.contains(tut.presetCategory, ignoreCase = true) ||
                            it.name.contains(tut.presetCategory, ignoreCase = true) ||
                            it.description.contains(tut.presetCategory, ignoreCase = true)
                    } ?: PresetManager.ALL_PRESETS.first()
                }

                Surface(
                    color = Color(0xFF161619),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, if (isExpanded) Color(0xFF2B6EC8) else Color(0xFF28282E))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                                .clickable { expandedId = tut.id }
                        ) {
                            Image(
                                bitmap = stepPreviewBmp.asImageBitmap(),
                                contentDescription = tut.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                color = Color(0xAA000000),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "${tut.category} • ${tut.durationLabel}",
                                    color = Color(0xFF8CC8FF),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                color = if (showOrig) Color(0xCC3A3A42) else spectrum_400_blue.copy(alpha = 0.80f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .clickable {
                                        showOriginalByTutorial = showOriginalByTutorial + (tut.id to !showOrig)
                                    }
                            ) {
                                Text(
                                    text = if (showOrig) "Before (Original)" else "After • Step ${activeStep + 1}",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expandedId = if (isExpanded) "" else tut.id },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tut.title, color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(2.dp))
                                    Text(tut.summary, color = Color(0xFF9C9CA4), fontSize = 12.sp, lineHeight = 16.sp)
                                }
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    painter = painterResource(if (isExpanded) R.drawable.ic_lr_chevron_down else R.drawable.ic_lr_chevron_right),
                                    contentDescription = null,
                                    tint = Color(0xFFB8B8C0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            if (isExpanded) {
                                HorizontalDivider(color = Color(0xFF28282E))
                                tut.steps.forEachIndexed { stepIdx, step ->
                                    val reached = stepIdx <= activeStep && !showOrig
                                    val isCurrent = stepIdx == activeStep && !showOrig
                                    Surface(
                                        color = if (isCurrent) Color(0xFF1D2939) else Color(0xFF1D1D22),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(0.8.dp, if (isCurrent) SpectrumBlue else Color(0xFF2D2D34)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showOriginalByTutorial = showOriginalByTutorial + (tut.id to false)
                                                activeStepByTutorial = activeStepByTutorial + (tut.id to stepIdx)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                color = if (reached) SpectrumBlue else Color(0xFF33333A),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "${stepIdx + 1}",
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(step.toolName, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text(step.instruction, color = Color(0xFFB6B6BE), fontSize = 11.5.sp, lineHeight = 16.sp)
                                            }
                                        }
                                    }
                                }

                                Button(
                                    onClick = {
                                        val targetPhoto = photos.getOrNull(idx % photos.size.coerceAtLeast(1))
                                        if (targetPhoto != null) {
                                            onTryRecipeOnPhoto(targetPhoto, matchingPreset)
                                        } else {
                                            onPickPhoto()
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (photos.isNotEmpty()) "Try Edit on Your Photo" else "Pick a Photo & Apply Tutorial",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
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
