package com.cleanlr.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.ai.ModelManager
import com.cleanlr.ai.StorageSummary
import com.cleanlr.storage.*
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// =============================================================================
// Adobe Lightroom Mobile v11.8.15 Darkroom Drawer & Sub-Drawer Token Roles
// (Measured directly from reference screens + contrast-checked via contrast.py)
// =============================================================================
private object DrawerPalette {
    val Surface = Color(0xFF1D1D1D)
    val BlackGap = Color(0xFF000000)
    val AccountCanvas = Color(0xFF141414)
    val Hairline = Color(0xFF2B2B2B)
    val DrawerDivider = Color(0xFF333333)
    val CardBorder = Color(0xFF3A3A3A)
    val DropdownBorder = Color(0xFF6A6A6A)
    val OutlinePillBorder = Color(0xFFE0E0E0)
    val MutedPillBorder = Color(0xFF565656)
    val TextPrimary = Color(0xFFEBEBEB)
    val TextDrawer = Color(0xFFDCDCDC)
    val TextMuted = Color(0xFF9A9A9A)
    val TextSection = Color(0xFF9E9E9E)
    val ProgressTrack = Color(0xFF4B4B4B)
    val Danger = Color(0xFFEB5E5E)
    val GoldStar = Color(0xFFE9C700)
    val AvatarCyanTop = Color(0xFF00CFFF)
    val AvatarCyanBase = Color(0xFF00A1C7)

    fun linkColor(): Color =
        if (AppThemeState.current == AppAccentTheme.LIGHTROOM_BLUE) Color(0xFF5EAAF7)
        else AppThemeState.current.active
}

sealed class ProfileSubRoute(val title: String) {
    data object Account : ProfileSubRoute("Account")
    data object PremiumFeatures : ProfileSubRoute("Premium Features")
    data object EarlyAccess : ProfileSubRoute("Early access")
    data object Preferences : ProfileSubRoute("Preferences")
    data object PreferencesAutoAdd : ProfileSubRoute("Enable Auto Add")
    data object PreferencesPeopleView : ProfileSubRoute("People View")
    data object PreferencesImportOptions : ProfileSubRoute("Photo Import Options")
    data object PreferencesContentCredentials : ProfileSubRoute("Content Credentials")
    data object PreferencesAppearance : ProfileSubRoute("Appearance & Interface")
    data object PreferencesCloudSync : ProfileSubRoute("Cloud & Drive Sync")
    data object PreferencesUsageInfo : ProfileSubRoute("Send Usage Info")
    data object WhatsNew : ProfileSubRoute("What's New")
    data object About : ProfileSubRoute("About StudioRAW")
    data object LocalStorage : ProfileSubRoute("Local storage")
    data object HelpSupport : ProfileSubRoute("Help & Support")
    data object HelpShortcuts : ProfileSubRoute("Gesture & Keyboard Shortcuts")
    data object HelpFaqs : ProfileSubRoute("FAQs")
    data object Notifications : ProfileSubRoute("Notifications")

    companion object {
        fun fromDrawerTopic(topic: String): ProfileSubRoute? = when (topic.trim()) {
            "Account" -> Account
            "Premium Features" -> PremiumFeatures
            "Early access" -> EarlyAccess
            "Preferences" -> Preferences
            "What's New" -> WhatsNew
            "About StudioRAW", "About Lightroom" -> About
            "Local storage" -> LocalStorage
            "Help & Support" -> HelpSupport
            "Notifications" -> Notifications
            else -> null
        }
    }
}

// =============================================================================
// 1. PROFILE NAVIGATION DRAWER (Matches Screenshot_20261019-083004)
// =============================================================================
@Composable
fun ProfileNavigationDrawerContent(
    onCloseDrawer: () -> Unit,
    onSelectTopic: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val cloudClient = remember { CloudSyncClient(context) }
    val driveClient = remember { GoogleDriveSyncClient(context) }
    val cloudSession = remember { cloudClient.loadSession() }
    val driveConfig = remember { driveClient.loadConfig() }

    val primaryEmail = remember(cloudSession, driveConfig) {
        when {
            cloudSession.isSignedIn && cloudSession.email.isNotBlank() -> cloudSession.email
            driveConfig.isConnected -> driveConfig.accountEmail
            else -> "local.device@studioraw.app"
        }
    }
    val displayName = remember(primaryEmail, cloudSession, driveConfig) {
        val prefs = context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE)
        val savedName = prefs.getString("account_display_name", "").orEmpty().trim()
        when {
            savedName.isNotBlank() -> savedName
            cloudSession.isSignedIn && cloudSession.email.contains("@") ->
                cloudSession.email.substringBefore("@").replace('.', ' ')
                    .split(' ')
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            driveConfig.isConnected && driveConfig.accountEmail.contains("@") ->
                driveConfig.accountEmail.substringBefore("@").replace('.', ' ')
                    .split(' ')
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            else -> "StudioRAW Profile"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DrawerPalette.Surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
        // Profile Header Row (clean circular emblem + name + muted email, zero clutter)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onSelectTopic("Account")
                }
                .padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProfileEmblemAvatar(size = 58.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = primaryEmail,
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HorizontalDivider(
            color = DrawerPalette.DrawerDivider,
            thickness = 0.8.dp
        )

        Spacer(Modifier.height(6.dp))

        // 9 Menu Entries in exact Lightroom v11.8.15 order & spacing
        ProfileDrawerMenuRow(
            label = "Account",
            onClick = { onSelectTopic("Account") },
            iconContent = {
                SinglePersonVectorIcon(color = DrawerPalette.TextDrawer)
            }
        )
        ProfileDrawerMenuRow(
            label = "Premium Features",
            onClick = { onSelectTopic("Premium Features") },
            iconContent = {
                Box(
                    modifier = Modifier
                        .size(21.dp)
                        .border(1.5.dp, DrawerPalette.TextDrawer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_star_filled),
                        contentDescription = null,
                        tint = DrawerPalette.TextDrawer,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        )
        ProfileDrawerMenuRow(
            label = "Early access",
            onClick = { onSelectTopic("Early access") },
            iconContent = { FlaskVectorIcon(color = DrawerPalette.TextDrawer) }
        )
        ProfileDrawerMenuRow(
            label = "Preferences",
            onClick = { onSelectTopic("Preferences") },
            iconContent = { GearVectorIcon(color = DrawerPalette.TextDrawer) }
        )
        ProfileDrawerMenuRow(
            label = "What's New",
            onClick = { onSelectTopic("What's New") },
            iconContent = { MegaphoneVectorIcon(color = DrawerPalette.TextDrawer) }
        )
        ProfileDrawerMenuRow(
            label = "About StudioRAW",
            onClick = { onSelectTopic("About StudioRAW") },
            iconContent = { AppMonogramBadge(tint = DrawerPalette.TextDrawer) }
        )
        ProfileDrawerMenuRow(
            label = "Local storage",
            onClick = { onSelectTopic("Local storage") },
            iconContent = {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_device_tab),
                    contentDescription = null,
                    tint = DrawerPalette.TextDrawer,
                    modifier = Modifier.size(21.dp)
                )
            }
        )
        ProfileDrawerMenuRow(
            label = "Help & Support",
            onClick = { onSelectTopic("Help & Support") },
            iconContent = {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_context_help),
                    contentDescription = null,
                    tint = DrawerPalette.TextDrawer,
                    modifier = Modifier.size(21.dp)
                )
            }
        )
        ProfileDrawerMenuRow(
            label = "Rate StudioRAW",
            onClick = { onSelectTopic("Rate StudioRAW") },
            iconContent = {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_star_filled),
                    contentDescription = null,
                    tint = DrawerPalette.GoldStar,
                    modifier = Modifier.size(22.dp)
                )
            }
        )

        Spacer(Modifier.height(26.dp))

        // Clean 3-Icon Social Row matching 083004 (no clunky box card)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_social_facebook),
                contentDescription = "Community Updates",
                tint = DrawerPalette.TextDrawer,
                modifier = Modifier
                    .size(26.dp)
                    .clickable {
                        onCloseDrawer()
                        Toast.makeText(context, "StudioRAW Photography Community", Toast.LENGTH_SHORT).show()
                    }
            )
            Icon(
                painter = painterResource(R.drawable.ic_lr_social_instagram),
                contentDescription = "Showcase",
                tint = DrawerPalette.TextDrawer,
                modifier = Modifier
                    .size(26.dp)
                    .clickable {
                        onCloseDrawer()
                        Toast.makeText(context, "Share your StudioRAW presets & edits", Toast.LENGTH_SHORT).show()
                    }
            )
            Icon(
                painter = painterResource(R.drawable.ic_lr_social_x),
                contentDescription = "Updates",
                tint = DrawerPalette.TextDrawer,
                modifier = Modifier
                    .size(24.dp)
                    .clickable {
                        onCloseDrawer()
                        Toast.makeText(context, "StudioRAW Release Notes v1.5.0", Toast.LENGTH_SHORT).show()
                    }
            )
        }
    }
}

@Composable
private fun ProfileDrawerMenuRow(
    label: String,
    onClick: () -> Unit,
    iconContent: @Composable () -> Unit
) {
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clickable {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center
        ) {
            iconContent()
        }
        Spacer(Modifier.width(20.dp))
        Text(
            text = label,
            color = DrawerPalette.TextPrimary,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// =============================================================================
// 2. FULL-SCREEN PROFILE SUB-DRAWER HOST & NAVIGATION STACK
// =============================================================================
@Composable
fun ProfileSubDrawerHost(
    topic: String,
    photoCount: Int,
    onOpenSamplePhoto: () -> Unit,
    onDismiss: () -> Unit
) {
    if (topic == "Rate StudioRAW") {
        RateStudioRawDialog(onDismiss = onDismiss)
        return
    }

    val initialRoute = remember(topic) {
        ProfileSubRoute.fromDrawerTopic(topic) ?: ProfileSubRoute.Preferences
    }
    val backStack = remember(initialRoute) { mutableStateListOf(initialRoute) }
    val currentRoute = backStack.lastOrNull() ?: initialRoute

    fun pushRoute(route: ProfileSubRoute) {
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun popRoute() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        } else {
            onDismiss()
        }
    }

    BackHandler(enabled = true) { popRoute() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DrawerPalette.BlackGap)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        AnimatedContent(
            targetState = currentRoute,
            transitionSpec = {
                (slideInHorizontally(tween(210)) { width -> width / 4 } + fadeIn(tween(180)))
                    .togetherWith(slideOutHorizontally(tween(180)) { width -> -width / 6 } + fadeOut(tween(140)))
            },
            label = "profileSubDrawerNav"
        ) { route ->
            when (route) {
                ProfileSubRoute.Account -> AccountSubDrawerScreen(
                    onBack = ::popRoute,
                    onNavigate = ::pushRoute
                )
                ProfileSubRoute.PremiumFeatures -> PremiumFeaturesSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.EarlyAccess -> EarlyAccessSubDrawerScreen(
                    onBack = ::popRoute,
                    onOpenLocalStorage = { pushRoute(ProfileSubRoute.LocalStorage) }
                )
                ProfileSubRoute.Preferences -> PreferencesMainSubDrawerScreen(
                    onBack = ::popRoute,
                    onNavigate = ::pushRoute
                )
                ProfileSubRoute.PreferencesAutoAdd -> PreferencesAutoAddSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesPeopleView -> PreferencesPeopleViewSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesImportOptions -> PreferencesImportOptionsSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesContentCredentials -> PreferencesContentCredentialsSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesAppearance -> PreferencesAppearanceSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesCloudSync -> PreferencesCloudSyncSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.PreferencesUsageInfo -> PreferencesUsageInfoSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.WhatsNew -> WhatsNewSubDrawerScreen(
                    onBack = ::popRoute,
                    onOpenSamplePhoto = onOpenSamplePhoto
                )
                ProfileSubRoute.About -> AboutStudioRawSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.LocalStorage -> LocalStorageSubDrawerScreen(
                    photoCount = photoCount,
                    onBack = ::popRoute
                )
                ProfileSubRoute.HelpSupport -> HelpSupportSubDrawerScreen(
                    onBack = ::popRoute,
                    onNavigate = ::pushRoute
                )
                ProfileSubRoute.HelpShortcuts -> HelpShortcutsSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.HelpFaqs -> HelpFaqsSubDrawerScreen(
                    onBack = ::popRoute
                )
                ProfileSubRoute.Notifications -> NotificationsSubDrawerScreen(
                    onBack = ::popRoute,
                    onOpenStorage = { pushRoute(ProfileSubRoute.LocalStorage) },
                    onOpenCloudSync = { pushRoute(ProfileSubRoute.PreferencesCloudSync) }
                )
            }
        }
    }
}

// =============================================================================
// 3. SHARED SUB-DRAWER SCAFFOLD & SPECTRUM PRIMITIVES
// =============================================================================
@Composable
private fun ProfileSubDrawerScaffold(
    title: String,
    onBack: () -> Unit,
    containerColor: Color = DrawerPalette.BlackGap,
    trailingAction: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val view = LocalView.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(containerColor)
            .navigationBarsPadding()
    ) {
        // Authentic 56dp Top App Bar (#1D1D1D)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DrawerPalette.Surface)
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onBack()
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_back_chevron),
                    contentDescription = "Back",
                    tint = DrawerPalette.TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                color = DrawerPalette.TextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailingAction != null) {
                trailingAction()
            }
        }
        HorizontalDivider(color = Color(0xFF101010), thickness = 1.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            content = content
        )
    }
}

@Composable
private fun SubDrawerSurfaceBlock(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DrawerPalette.Surface)
            .then(modifier),
        content = content
    )
}

@Composable
private fun SubDrawerBlockGap() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(9.dp)
            .background(DrawerPalette.BlackGap)
    )
}

@Composable
private fun SubDrawerNavRow(
    title: String,
    valueText: String? = null,
    subtitle: String? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit
) {
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = DrawerPalette.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
        if (!valueText.isNullOrBlank()) {
            Text(
                text = valueText,
                color = DrawerPalette.TextMuted,
                fontSize = 15.sp,
                modifier = Modifier.padding(end = if (showChevron) 8.dp else 0.dp)
            )
        }
        if (showChevron) {
            Icon(
                painter = painterResource(R.drawable.ic_lr_chevron_right),
                contentDescription = null,
                tint = DrawerPalette.TextMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SubDrawerSwitchRow(
    title: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                color = DrawerPalette.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal,
                modifier = Modifier.weight(1f).padding(end = 16.dp)
            )
            SpectrumSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = DrawerPalette.TextMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun SubDrawerRadioRow(
    title: String,
    description: String? = null,
    selected: Boolean,
    onClick: () -> Unit
) {
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
                .border(
                    width = if (selected) 5.5.dp else 1.5.dp,
                    color = if (selected) SpectrumBlue else DrawerPalette.TextMuted,
                    shape = CircleShape
                )
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = DrawerPalette.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = description,
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@Composable
private fun SubDrawerUppercaseHeader(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text.uppercase(),
        color = DrawerPalette.TextSection,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.6.sp,
        modifier = modifier
    )
}

@Composable
private fun SubDrawerLinkText(
    label: String,
    urlDisplay: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Text(
            text = label.uppercase(),
            color = DrawerPalette.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = urlDisplay,
            color = DrawerPalette.linkColor(),
            fontSize = 14.5.sp
        )
    }
}

// =============================================================================
// 4. S06a — ACCOUNT SUB-DRAWER (Matches Screenshot_20261024-201248)
// =============================================================================
@Composable
private fun AccountSubDrawerScreen(
    onBack: () -> Unit,
    onNavigate: (ProfileSubRoute) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloudClient = remember { CloudSyncClient(context) }
    val driveClient = remember { GoogleDriveSyncClient(context) }
    val docStore = remember { LocalDocumentStore(context) }
    val libPrefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }

    var cloudSession by remember { mutableStateOf(cloudClient.loadSession()) }
    var driveConfig by remember { mutableStateOf(driveClient.loadConfig()) }
    var showCloudSignInForm by remember { mutableStateOf(false) }
    var showCreditsInfo by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var emailInput by remember { mutableStateOf(cloudSession.email) }
    var passwordInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf(libPrefs.getString("account_display_name", "").orEmpty()) }
    var serverUrlInput by remember { mutableStateOf(cloudSession.serverBaseUrl) }
    var isAuthBusy by remember { mutableStateOf(false) }

    val displayName = nameInput.ifBlank {
        when {
            cloudSession.isSignedIn && cloudSession.email.contains("@") -> cloudSession.email.substringBefore("@")
            driveConfig.isConnected && driveConfig.accountEmail.contains("@") -> driveConfig.accountEmail.substringBefore("@")
            else -> "StudioRAW Profile"
        }
    }
    val displayEmail = when {
        cloudSession.isSignedIn && cloudSession.email.isNotBlank() -> cloudSession.email
        driveConfig.isConnected -> driveConfig.accountEmail
        else -> "Local offline darkroom library"
    }
    val planSubtitle = when {
        cloudSession.isSignedIn -> "You're subscribed to StudioRAW ${cloudSession.planTier.replaceFirstChar { it.uppercase() }}"
        driveConfig.isConnected -> "Google Drive BYOS sync enabled (${driveConfig.storageCap.label})"
        else -> "On-Device Pro Engine active (0 telemetry)"
    }

    ProfileSubDrawerScaffold(
        title = "Account",
        onBack = onBack,
        containerColor = DrawerPalette.AccountCanvas
    ) {
        // Profile Header Block (#1D1D1D)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DrawerPalette.Surface)
                .padding(horizontal = 20.dp, vertical = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProfileEmblemAvatar(size = 66.dp)
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        color = DrawerPalette.TextPrimary,
                        fontSize = 17.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = displayEmail,
                        color = DrawerPalette.TextMuted,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = planSubtitle,
                        color = DrawerPalette.TextMuted,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Primary Auth Pill ("Sign Out" / "Sign In to Sync Server")
            Surface(
                color = Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.3.dp, DrawerPalette.OutlinePillBorder),
                modifier = Modifier.clickable {
                    if (cloudSession.isSignedIn || driveConfig.isConnected) {
                        if (cloudSession.isSignedIn) {
                            cloudClient.signOut()
                            cloudSession = cloudClient.loadSession()
                        }
                        if (driveConfig.isConnected) {
                            driveClient.disconnectAccount()
                            DriveSyncWorker.scheduleOrCancel(context, driveClient.loadConfig())
                            driveConfig = driveClient.loadConfig()
                        }
                        statusMessage = "Signed out. Switched back to 100% local offline storage."
                    } else {
                        showCloudSignInForm = !showCloudSignInForm
                    }
                }
            ) {
                Text(
                    text = if (cloudSession.isSignedIn || driveConfig.isConnected) "Sign Out" else "Sign In",
                    color = DrawerPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Secondary Outlined Pill ("Restore your purchase" / Refresh Sync Entitlements)
            Surface(
                color = Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.dp, DrawerPalette.MutedPillBorder),
                modifier = Modifier.clickable {
                    if (cloudSession.isSignedIn) {
                        scope.launch {
                            isAuthBusy = true
                            val res = cloudClient.refreshSession()
                            cloudSession = cloudClient.loadSession()
                            statusMessage = res.fold(
                                onSuccess = { "Subscription verified (${it.planTier})" },
                                onFailure = { "Offline mode: All local Pro engines verified." }
                            )
                            isAuthBusy = false
                        }
                    } else {
                        libPrefs.edit().putBoolean("pro_features_restored", true).apply()
                        statusMessage = "All StudioRAW Pro develop, AI masking & export engines restored."
                    }
                }
            ) {
                Text(
                    text = "Restore your purchase",
                    color = DrawerPalette.TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 9.dp)
                )
            }

            if (showCloudSignInForm) {
                Spacer(Modifier.height(16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(DrawerPalette.AccountCanvas)
                        .border(1.dp, DrawerPalette.CardBorder, RoundedCornerShape(8.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Sign in to Self-Hosted Cloud or Google Drive",
                        color = DrawerPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = {
                            nameInput = it
                            libPrefs.edit().putString("account_display_name", it).apply()
                        },
                        label = { Text("Display Name", fontSize = 12.sp) },
                        singleLine = true,
                        colors = spectrumTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        label = { Text("Email", fontSize = 12.sp) },
                        singleLine = true,
                        colors = spectrumTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password", fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        colors = spectrumTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = serverUrlInput,
                        onValueChange = { serverUrlInput = it },
                        label = { Text("Sync Server URL", fontSize = 12.sp) },
                        singleLine = true,
                        colors = spectrumTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isAuthBusy = true
                                    val res = cloudClient.login(serverUrlInput, emailInput.trim(), passwordInput)
                                    cloudSession = cloudClient.loadSession()
                                    isAuthBusy = false
                                    res.onSuccess {
                                        showCloudSignInForm = false
                                        statusMessage = "Signed in as ${it.email}"
                                    }.onFailure { err ->
                                        statusMessage = err.message ?: "Unable to connect to server"
                                    }
                                }
                            },
                            enabled = !isAuthBusy && emailInput.isNotBlank() && passwordInput.isNotBlank(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                        ) {
                            Text(if (isAuthBusy) "Signing in..." else "Sign In", color = Color.White, fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { onNavigate(ProfileSubRoute.PreferencesCloudSync) },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, DrawerPalette.CardBorder)
                        ) {
                            Text("Google Drive Sync", color = DrawerPalette.TextPrimary, fontSize = 13.sp)
                        }
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = statusMessage!!,
                    color = DrawerPalette.linkColor(),
                    fontSize = 12.5.sp
                )
            }
        }

        HorizontalDivider(color = DrawerPalette.Hairline, thickness = 1.dp)

        // Body Sections ("STUDIORAW" + "GENERATIVE CREDITS" cards matching 201248)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SubDrawerUppercaseHeader("STUDIORAW")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF101010))
                        .border(1.dp, DrawerPalette.CardBorder, RoundedCornerShape(6.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Explore Pro raw develop, AI healing, masking, lens blur, and C2PA provenance tools.",
                        color = DrawerPalette.TextPrimary,
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp
                    )
                    Surface(
                        color = spectrum_400_blue,
                        shape = CircleShape,
                        modifier = Modifier.clickable { onNavigate(ProfileSubRoute.PremiumFeatures) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(Color.White),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_star_filled),
                                    contentDescription = null,
                                    tint = spectrum_400_blue,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Text(
                                text = "Upgrade to Premium",
                                color = Color.White,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SubDrawerUppercaseHeader("GENERATIVE CREDITS")
                val totalCredits = 250
                val remainingCredits = if (cloudSession.isSignedIn) {
                    cloudSession.aiCredits.coerceIn(0, totalCredits)
                } else {
                    250
                }
                val fraction = (remainingCredits.toFloat() / totalCredits.toFloat()).coerceIn(0f, 1f)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF101010))
                        .border(1.dp, DrawerPalette.CardBorder, RoundedCornerShape(6.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Generative credits",
                        color = DrawerPalette.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal
                    )
                    Text(
                        text = if (cloudSession.isSignedIn) {
                            "$remainingCredits/$totalCredits monthly credits left"
                        } else {
                            "250/250 on-device ONNX quota ready"
                        },
                        color = DrawerPalette.TextMuted,
                        fontSize = 14.sp
                    )
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = spectrum_400_blue,
                        trackColor = DrawerPalette.ProgressTrack,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                    Text(
                        text = "On-device AI tools run locally at zero cloud credit cost.",
                        color = DrawerPalette.TextMuted,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.clickable { showCreditsInfo = true },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ExternalLinkVectorIcon(color = DrawerPalette.TextMuted)
                        Text(
                            text = "Learn more about generative credits",
                            color = DrawerPalette.TextMuted,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            // Optional Quick Backup & Sync Bridge Card
            Surface(
                color = DrawerPalette.Surface,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, DrawerPalette.Hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigate(ProfileSubRoute.PreferencesCloudSync) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Google Drive Backup & Sync",
                            color = DrawerPalette.TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (driveConfig.isConnected) {
                                "Connected: ${driveConfig.accountEmail} (${driveClient.formatBytes(driveConfig.usedBytes)})"
                            } else {
                                "Optional private appDataFolder backup"
                            },
                            color = DrawerPalette.TextMuted,
                            fontSize = 12.5.sp
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_right),
                        contentDescription = null,
                        tint = DrawerPalette.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Bottom Pinned Red Action matching 201248
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Delete StudioRAW Account",
                    color = DrawerPalette.Danger,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showDeleteConfirm = true }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }

    if (showCreditsInfo) {
        SpectrumModalDialog(
            title = "Generative & AI Credits",
            onDismiss = { showCreditsInfo = false },
            confirmLabel = "Got it",
            dismissLabel = null,
            onConfirm = { showCreditsInfo = false }
        ) {
            Text(
                text = "Subject Masking (BiRefNet), Sky Masking (SegFormer), People Retouch (BiSeNet), Depth Lens Blur (Depth Anything V2), and AI Remove (LaMa) run 100% locally on your device NPU/CPU without spending cloud credits.",
                color = DrawerPalette.TextPrimary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
            Text(
                text = "Optional desktop LAN bridge or self-hosted FastAPI endpoints use cloud quota only when explicitly enabled.",
                color = DrawerPalette.TextMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp
            )
        }
    }

    if (showDeleteConfirm) {
        SpectrumModalDialog(
            title = "Reset Local Account?",
            onDismiss = { showDeleteConfirm = false },
            confirmLabel = "Reset",
            isDestructive = true,
            onConfirm = {
                cloudClient.signOut()
                driveClient.disconnectAccount()
                DriveSyncWorker.scheduleOrCancel(context, driveClient.loadConfig())
                libPrefs.edit().remove("account_display_name").apply()
                cloudSession = cloudClient.loadSession()
                driveConfig = driveClient.loadConfig()
                nameInput = ""
                showDeleteConfirm = false
                statusMessage = "Local account profile cleared."
            }
        ) {
            Text(
                text = "This disconnects Cloud Server & Google Drive credentials and resets your display profile. Your photos and local develop edits remain safe on your device.",
                color = DrawerPalette.TextPrimary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
        }
    }
}

// =============================================================================
// 5. S06b — PREMIUM FEATURES / BUY NOW SUB-DRAWER
// =============================================================================
@Composable
private fun PremiumFeaturesSubDrawerScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val libPrefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var selectedPlan by remember { mutableStateOf(libPrefs.getString("selected_plan_tier", "yearly") ?: "yearly") }
    var proActivated by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }

    val comparisonRows = remember {
        listOf(
            Triple("Basic presets and editing tools", true, true),
            Triple("Easy save, export & share options", true, true),
            Triple("Pro-level RAW DNG & Camera2 HUD", false, true),
            Triple("Generative Remove & Distraction AI", false, true),
            Triple("Optical Lens Blur with 16-bit Depth", false, true),
            Triple("AI Masking (Subject, Sky, 11-Part People)", false, true),
            Triple("Color Grading, Point Color & Curves", false, true),
            Triple("Batch edits & 3D .cube LUT Export", false, true),
            Triple("C2PA ES256 Content Credentials", false, true),
            Triple("Google Drive Private Cloud Sync", false, true)
        )
    }

    ProfileSubDrawerScaffold(
        title = "Premium Features",
        onBack = onBack,
        containerColor = Color(0xFF0E0E10)
    ) {
        // Hero Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            spectrum_400_blue.copy(alpha = 0.28f),
                            DrawerPalette.Surface
                        )
                    )
                )
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(spectrum_400_blue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_star_filled),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = "STUDIORAW PRO",
                    color = DrawerPalette.linkColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
            Text(
                text = "Take your photos to the next level",
                color = Color.White,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 29.sp
            )
            Text(
                text = "On-device AI Masking, Generative Remove, Optical Lens Blur Bokeh, Raw DNG & Video Grading — unlocked on your device.",
                color = DrawerPalette.TextPrimary.copy(alpha = 0.88f),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Plan Cards
            SubDrawerUppercaseHeader("CHOOSE YOUR PLAN")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PremiumPlanTile(
                    title = "Annual",
                    price = "Included",
                    subtitle = "All Pro AI + Sync",
                    badge = "BEST VALUE",
                    selected = selectedPlan == "yearly",
                    onClick = { selectedPlan = "yearly" },
                    modifier = Modifier.weight(1f)
                )
                PremiumPlanTile(
                    title = "Monthly",
                    price = "Local Pro",
                    subtitle = "Offline Unlocked",
                    badge = null,
                    selected = selectedPlan == "monthly",
                    onClick = { selectedPlan = "monthly" },
                    modifier = Modifier.weight(1f)
                )
            }

            Surface(
                color = spectrum_400_blue,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        proActivated = true
                        libPrefs.edit().putString("selected_plan_tier", selectedPlan).apply()
                        note = "StudioRAW Pro active (${if (selectedPlan == "yearly") "Annual" else "Monthly"} local entitlement)."
                    }
            ) {
                Text(
                    text = if (proActivated) "StudioRAW Pro Active — All Tools Unlocked" else "Activate StudioRAW Pro",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 13.dp, horizontal = 16.dp)
                )
            }

            if (!note.isNullOrBlank()) {
                Text(
                    text = note!!,
                    color = DrawerPalette.linkColor(),
                    fontSize = 12.5.sp
                )
            }

            Spacer(Modifier.height(4.dp))

            // Authentic Free vs Premium Comparison Matrix
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FEATURES",
                    color = DrawerPalette.TextSection,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Free",
                    color = DrawerPalette.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(54.dp)
                )
                Text(
                    text = "Pro",
                    color = DrawerPalette.linkColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(54.dp)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(DrawerPalette.Surface)
                    .border(1.dp, DrawerPalette.Hairline, RoundedCornerShape(8.dp))
            ) {
                comparisonRows.forEachIndexed { idx, (label, inFree, inPro) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            color = DrawerPalette.TextPrimary,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Box(modifier = Modifier.width(54.dp), contentAlignment = Alignment.Center) {
                            if (inFree) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                    contentDescription = "Included",
                                    tint = DrawerPalette.TextMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Text("—", color = Color(0xFF555555), fontSize = 13.sp)
                            }
                        }
                        Box(modifier = Modifier.width(54.dp), contentAlignment = Alignment.Center) {
                            if (inPro) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                    contentDescription = "Included",
                                    tint = SpectrumBlue,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                    if (idx != comparisonRows.lastIndex) {
                        HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PremiumPlanTile(
    title: String,
    price: String,
    subtitle: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) spectrum_400_blue.copy(alpha = 0.14f) else DrawerPalette.Surface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) SpectrumBlue else DrawerPalette.CardBorder,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (badge != null) {
            Text(
                text = badge,
                color = SpectrumBlue,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
        } else {
            Spacer(Modifier.height(14.dp))
        }
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(price, color = DrawerPalette.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        Text(subtitle, color = DrawerPalette.TextMuted, fontSize = 11.5.sp)
    }
}

// =============================================================================
// 6. S06c — EARLY ACCESS (TECHNOLOGY PREVIEWS) SUB-DRAWER
// =============================================================================
@Composable
private fun EarlyAccessSubDrawerScreen(
    onBack: () -> Unit,
    onOpenLocalStorage: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var notifyPreviews by remember { mutableStateOf(prefs.getBoolean("early_notify_previews", true)) }
    var highResAiMasks by remember { mutableStateOf(prefs.getBoolean("early_highres_masks", true)) }
    var liveFocusPeaking by remember { mutableStateOf(prefs.getBoolean("early_focus_peaking", true)) }
    var hdrDefaultNewPhotos by remember { mutableStateOf(prefs.getBoolean("hdr_edit_default_new_photos", false)) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var feedbackDraft by remember { mutableStateOf("") }
    var statusNote by remember { mutableStateOf<String?>(null) }

    ProfileSubDrawerScaffold(
        title = "Early access",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        // Intro Header Block
        SubDrawerSurfaceBlock(modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FlaskVectorIcon(color = SpectrumBlue)
                Text(
                    text = "Technology Previews",
                    color = DrawerPalette.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Try upcoming neural models and experimental darkroom controls before final release. All previews execute locally on your device.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
        }

        HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)

        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Notify me about new previews",
                description = "Receive release notes when new ONNX AI masks or capture tools are ready.",
                checked = notifyPreviews,
                onCheckedChange = {
                    notifyPreviews = it
                    prefs.edit().putBoolean("early_notify_previews", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "High-Res AI Mask Engine (1024px)",
                description = "Runs BiRefNet & SegFormer sky segmentation at higher spatial resolution for finer hair and foliage masks.",
                checked = highResAiMasks,
                onCheckedChange = {
                    highResAiMasks = it
                    prefs.edit().putBoolean("early_highres_masks", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Pro Camera2 Live Focus Peaking HUD",
                description = "Highlights high-frequency focus edges in real time while adjusting manual focus or Pro capture.",
                checked = liveFocusPeaking,
                onCheckedChange = {
                    liveFocusPeaking = it
                    prefs.edit().putBoolean("early_focus_peaking", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "HDR Edit Mode for Newly Opened Photos",
                description = "Automatically activates Extended Dynamic Range tone pipeline on supported photos.",
                checked = hdrDefaultNewPhotos,
                onCheckedChange = {
                    hdrDefaultNewPhotos = it
                    prefs.edit().putBoolean("hdr_edit_default_new_photos", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerNavRow(
                title = "On-Device AI Model & Expand Cache",
                subtitle = "Core ONNX models bundled fixed in APK • Generative Expand downloads on demand",
                onClick = onOpenLocalStorage
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = DrawerPalette.Surface,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, DrawerPalette.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Tech Previews are experimental features and may require extra device RAM on ultra-high megapixel RAW files.",
                    color = DrawerPalette.TextMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }

            OutlinedButton(
                onClick = { showFeedbackDialog = true },
                shape = CircleShape,
                border = BorderStroke(1.dp, DrawerPalette.OutlinePillBorder),
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text("Leave Feedback", color = DrawerPalette.TextPrimary, fontSize = 14.sp)
            }

            if (!statusNote.isNullOrBlank()) {
                Text(statusNote!!, color = DrawerPalette.linkColor(), fontSize = 12.5.sp)
            }
        }
    }

    if (showFeedbackDialog) {
        SpectrumModalDialog(
            title = "Tech Preview Feedback",
            onDismiss = { showFeedbackDialog = false },
            confirmLabel = "Submit",
            confirmEnabled = feedbackDraft.isNotBlank(),
            onConfirm = {
                prefs.edit().putString("last_early_feedback", feedbackDraft.trim()).apply()
                feedbackDraft = ""
                showFeedbackDialog = false
                statusNote = "Thank you — your local feedback was recorded."
            }
        ) {
            Text(
                text = "Tell us what works well or needs refinement in High-Res AI Masks or Focus Peaking:",
                color = DrawerPalette.TextMuted,
                fontSize = 13.sp
            )
            OutlinedTextField(
                value = feedbackDraft,
                onValueChange = { feedbackDraft = it },
                placeholder = { Text("Describe your experience...", fontSize = 13.sp) },
                minLines = 3,
                colors = spectrumTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// =============================================================================
// 7. S06d — PREFERENCES MAIN & ALL 7 NESTED PREFERENCE SUB-DRAWERS
// (Main screen matches Screenshot_20261024-201254 pixel-for-pixel in hierarchy)
// =============================================================================
@Composable
private fun PreferencesMainSubDrawerScreen(
    onBack: () -> Unit,
    onNavigate: (ProfileSubRoute) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    val driveCfg = remember { GoogleDriveSyncClient(context).loadConfig() }

    val autoAddOn = remember(prefs) {
        prefs.getBoolean("auto_add_camera", true) || prefs.getBoolean("auto_add_screenshots", false)
    }
    val peopleViewEnabled = remember(prefs) { prefs.getBoolean("people_view_enabled", true) }
    val c2paEnabled = remember(prefs) { prefs.getBoolean("c2pa_default_enabled", false) }
    val sendUsageInfo = remember(prefs) { prefs.getBoolean("send_usage_info", false) }

    var useCellularData by remember { mutableStateOf(prefs.getBoolean("use_cellular_data", true)) }
    var onlyReducedRes by remember { mutableStateOf(prefs.getBoolean("only_download_reduced_res", false)) }
    var downloadOriginalsForAi by remember { mutableStateOf(prefs.getBoolean("download_originals_ai", false)) }

    var modelStats by remember { mutableStateOf<StorageSummary?>(null) }
    LaunchedEffect(Unit) {
        modelStats = withContext(Dispatchers.IO) { ModelManager(context).getStorageSummary() }
    }

    ProfileSubDrawerScaffold(
        title = "Preferences",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        // Group 1: Categorized Nested Sub-Drawers (exact 201254 order + Appearance + Drive Sync)
        SubDrawerSurfaceBlock {
            SubDrawerNavRow(
                title = "Enable Auto Add",
                valueText = if (autoAddOn) "On" else "Off",
                onClick = { onNavigate(ProfileSubRoute.PreferencesAutoAdd) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "People View",
                valueText = if (peopleViewEnabled) "On" else "Off",
                onClick = { onNavigate(ProfileSubRoute.PreferencesPeopleView) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Photo Import Options",
                onClick = { onNavigate(ProfileSubRoute.PreferencesImportOptions) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Content Credentials",
                valueText = if (c2paEnabled) "On" else "Off",
                onClick = { onNavigate(ProfileSubRoute.PreferencesContentCredentials) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Appearance & Interface",
                valueText = AppThemeState.current.label,
                onClick = { onNavigate(ProfileSubRoute.PreferencesAppearance) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Cloud & Google Drive Sync",
                valueText = if (driveCfg.isConnected) "Connected" else "Local",
                onClick = { onNavigate(ProfileSubRoute.PreferencesCloudSync) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Send Usage Info",
                valueText = if (sendUsageInfo) "On" else "Off",
                onClick = { onNavigate(ProfileSubRoute.PreferencesUsageInfo) }
            )
        }

        SubDrawerBlockGap()

        // Group 2: Standalone Use Cellular Data switch block (exact match to 201254)
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Use Cellular Data",
                checked = useCellularData,
                onCheckedChange = {
                    useCellularData = it
                    prefs.edit().putBoolean("use_cellular_data", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        // Group 3: IMAGE QUALITY section (exact match to 201254)
        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "IMAGE QUALITY",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerSwitchRow(
                title = "Only download reduced-resolution",
                description = "Good quality for social sharing and working on mobile. Reduced file size allows for faster loading, editing, and sharing.",
                checked = onlyReducedRes,
                onCheckedChange = {
                    onlyReducedRes = it
                    prefs.edit().putBoolean("only_download_reduced_res", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Download originals when using AI tools",
                description = "Only recommended if you need higher quality output for printing or archival export. Large file size slows down loading and editing.",
                checked = downloadOriginalsForAi,
                onCheckedChange = {
                    downloadOriginalsForAi = it
                    prefs.edit().putBoolean("download_originals_ai", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        // Group 4: Fixed AI Suite & Storage shortcut
        SubDrawerSurfaceBlock {
            val summaryText = modelStats?.let {
                "${it.installedCount}/${it.totalRegistryCount} ONNX ready • Core fixed in APK"
            } ?: "On-device ONNX runtime active"
            SubDrawerNavRow(
                title = "AI Engine & Storage Diagnostics",
                subtitle = summaryText,
                onClick = { onNavigate(ProfileSubRoute.LocalStorage) }
            )
        }
    }
}

@Composable
private fun PreferencesAutoAddSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var autoImportPhotos by remember { mutableStateOf(prefs.getBoolean("auto_import_photos", false)) }
    var autoAddCamera by remember { mutableStateOf(prefs.getBoolean("auto_add_camera", true)) }
    var autoAddScreenshots by remember { mutableStateOf(prefs.getBoolean("auto_add_screenshots", false)) }
    var autoAddVideos by remember { mutableStateOf(prefs.getBoolean("auto_add_videos", false)) }

    ProfileSubDrawerScaffold(
        title = "Enable Auto Add",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Auto add from device",
                description = "Automatically adds newly discovered media from selected device folders into StudioRAW Library.",
                checked = autoImportPhotos,
                onCheckedChange = {
                    autoImportPhotos = it
                    prefs.edit().putBoolean("auto_import_photos", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "IMPORT LOCATIONS",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerSwitchRow(
                title = "Camera Photos (DCIM)",
                checked = autoAddCamera,
                onCheckedChange = {
                    autoAddCamera = it
                    prefs.edit().putBoolean("auto_add_camera", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Screenshots",
                checked = autoAddScreenshots,
                onCheckedChange = {
                    autoAddScreenshots = it
                    prefs.edit().putBoolean("auto_add_screenshots", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Videos",
                checked = autoAddVideos,
                onCheckedChange = {
                    autoAddVideos = it
                    prefs.edit().putBoolean("auto_add_videos", it).apply()
                }
            )
        }

        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "You can browse device photos directly in the Gallery tab without duplicating files onto storage.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun PreferencesPeopleViewSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var peopleEnabled by remember { mutableStateOf(prefs.getBoolean("people_view_enabled", true)) }

    ProfileSubDrawerScaffold(
        title = "People View",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Enable People Detection",
                description = "Analyzes faces locally on-device to organize portraits inside Library > People without uploading biometric data.",
                checked = peopleEnabled,
                onCheckedChange = {
                    peopleEnabled = it
                    prefs.edit().putBoolean("people_view_enabled", it).apply()
                }
            )
        }
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "All face clustering and subject region detection execute purely offline on your Android device.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun PreferencesImportOptionsSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var hdrEditNew by remember { mutableStateOf(prefs.getBoolean("hdr_edit_default_new_photos", false)) }
    var rawDefaultMode by remember { mutableStateOf(prefs.getString("raw_default_mode", "adobe_default") ?: "adobe_default") }
    var autoToneOnImport by remember { mutableStateOf(prefs.getBoolean("auto_tone_import", false)) }
    var autoImportPreset by remember { mutableStateOf(prefs.getString("auto_import_preset", "None") ?: "None") }
    val presetChoices = remember { listOf("None", "Auto", "Portrait", "Vivid", "Matte", "B&W Punch") }

    ProfileSubDrawerScaffold(
        title = "Photo Import Options",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "HDR EDIT SETTING",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerSwitchRow(
                title = "HDR edit mode for new photos",
                description = "Newly opened or imported HDR images enable HDR edit mode automatically.",
                checked = hdrEditNew,
                onCheckedChange = {
                    hdrEditNew = it
                    prefs.edit().putBoolean("hdr_edit_default_new_photos", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "RAW DEFAULT SETTINGS",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerRadioRow(
                title = "StudioRAW Default",
                description = "\"StudioRAW Default\" is the calibrated neutral starting curve.",
                selected = rawDefaultMode == "adobe_default",
                onClick = {
                    rawDefaultMode = "adobe_default"
                    prefs.edit().putString("raw_default_mode", rawDefaultMode).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerRadioRow(
                title = "Camera Settings",
                description = "\"Camera Settings\" honors embedded camera color profiles whenever possible.",
                selected = rawDefaultMode == "camera_settings",
                onClick = {
                    rawDefaultMode = "camera_settings"
                    prefs.edit().putString("raw_default_mode", rawDefaultMode).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Auto-Tone on Import",
                description = "Automatically computes initial Exposure, Contrast, and Highlights on newly opened photos.",
                checked = autoToneOnImport,
                onCheckedChange = {
                    autoToneOnImport = it
                    prefs.edit().putBoolean("auto_tone_import", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            SubDrawerUppercaseHeader("AUTO-APPLY IMPORT PRESET")
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presetChoices.forEach { presetName ->
                    val sel = autoImportPreset == presetName
                    Surface(
                        color = if (sel) spectrum_400_blue else DrawerPalette.AccountCanvas,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, if (sel) SpectrumBlue else DrawerPalette.CardBorder),
                        modifier = Modifier.clickable {
                            autoImportPreset = presetName
                            prefs.edit().putString("auto_import_preset", presetName).apply()
                        }
                    ) {
                        Text(
                            text = presetName,
                            color = if (sel) Color.White else DrawerPalette.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferencesContentCredentialsSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var applyC2paDefault by remember { mutableStateOf(prefs.getBoolean("c2pa_default_enabled", false)) }
    var includeProducer by remember { mutableStateOf(prefs.getBoolean("c2pa_include_producer", true)) }
    var includeEdits by remember { mutableStateOf(prefs.getBoolean("c2pa_include_edits", true)) }
    var storeDestination by remember { mutableStateOf(prefs.getString("c2pa_store_mode", "files") ?: "files") }

    ProfileSubDrawerScaffold(
        title = "Content Credentials",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Apply Content Credentials",
                description = "Attaches cryptographically signed ES256 JUMBF C2PA provenance metadata when exporting JPEG images.",
                checked = applyC2paDefault,
                onCheckedChange = {
                    applyC2paDefault = it
                    prefs.edit().putBoolean("c2pa_default_enabled", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "INFORMATION TO INCLUDE:",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerSwitchRow(
                title = "Producer",
                checked = includeProducer,
                onCheckedChange = {
                    includeProducer = it
                    prefs.edit().putBoolean("c2pa_include_producer", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Edits and activity",
                description = "Records non-destructive develop actions and AI masking/bokeh provenance tags.",
                checked = includeEdits,
                onCheckedChange = {
                    includeEdits = it
                    prefs.edit().putBoolean("c2pa_include_edits", it).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerUppercaseHeader(
                text = "STORE IN:",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)
            )
            SubDrawerRadioRow(
                title = "Files",
                description = "Embeds C2PA JUMBF APP11 & XMP assertion directly inside exported files.",
                selected = storeDestination == "files",
                onClick = {
                    storeDestination = "files"
                    prefs.edit().putString("c2pa_store_mode", storeDestination).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerRadioRow(
                title = "Files and cloud ledger",
                description = "Stores inside exported files and syncs provenance summary when cloud sync is connected.",
                selected = storeDestination == "files_and_cloud",
                onClick = {
                    storeDestination = "files_and_cloud"
                    prefs.edit().putString("c2pa_store_mode", storeDestination).apply()
                }
            )
        }
    }
}

@Composable
private fun PreferencesAppearanceSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    val selectedTheme = AppThemeState.current
    var doubleTapZoomMode by remember { mutableStateOf(prefs.getString("double_tap_zoom_mode", "100%") ?: "100%") }
    var preferP3Preview by remember { mutableStateOf(prefs.getBoolean("prefer_p3_preview", true)) }
    var hapticsEnabled by remember { mutableStateOf(prefs.getBoolean("haptics_enabled", true)) }

    ProfileSubDrawerScaffold(
        title = "Appearance & Interface",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            SubDrawerUppercaseHeader("UI THEME ACCENT")
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppAccentTheme.entries.forEach { themeOption ->
                    val active = selectedTheme == themeOption
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) themeOption.primary.copy(alpha = 0.16f) else DrawerPalette.AccountCanvas)
                            .border(
                                width = if (active) 1.5.dp else 1.dp,
                                color = if (active) themeOption.active else DrawerPalette.CardBorder,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                AppThemeState.select(context, themeOption)
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(themeOption.active)
                        )
                        Text(
                            text = themeOption.label,
                            color = if (active) Color.White else DrawerPalette.TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            SubDrawerUppercaseHeader("DOUBLE-TAP ZOOM BEHAVIOR")
            Spacer(Modifier.height(10.dp))
            SpectrumSegmentedControl(
                options = listOf("100%" to "100% Detail", "Fit" to "Fit Screen"),
                selectedKey = doubleTapZoomMode,
                onSelect = { mode ->
                    doubleTapZoomMode = mode
                    prefs.edit().putString("double_tap_zoom_mode", mode).apply()
                }
            )
        }

        SubDrawerBlockGap()

        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Display P3 Wide Color Preview",
                description = "Uses wide-gamut SurfaceView color rendering when supported by your display.",
                checked = preferP3Preview,
                onCheckedChange = {
                    preferP3Preview = it
                    prefs.edit().putBoolean("prefer_p3_preview", it).apply()
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerSwitchRow(
                title = "Haptic Slider & Dial Feedback",
                checked = hapticsEnabled,
                onCheckedChange = {
                    hapticsEnabled = it
                    prefs.edit().putBoolean("haptics_enabled", it).apply()
                }
            )
        }
    }
}

@Composable
private fun PreferencesCloudSyncSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val docStore = remember { LocalDocumentStore(context) }
    val driveClient = remember { GoogleDriveSyncClient(context) }
    var driveCfg by remember { mutableStateOf(driveClient.loadConfig()) }
    var driveAuthBusy by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        scope.launch {
            driveAuthBusy = true
            when (val auth = GoogleDriveAuthHelper.handleConsentResult(
                context = context,
                resultCode = activityResult.resultCode,
                data = activityResult.data
            )) {
                is GoogleDriveAuthHelper.DriveAuthState.Authorized -> {
                    val enabledCfg = driveClient.loadConfig().copy(
                        syncEnabled = true,
                        accountEmail = auth.accountEmail,
                        lastStatus = "Connected: ${auth.accountEmail}"
                    )
                    driveClient.saveConfig(enabledCfg)
                    driveCfg = enabledCfg
                    DriveSyncWorker.scheduleOrCancel(context, enabledCfg)
                    statusNote = "Google Drive connected (${auth.accountEmail})"
                    val syncRes = driveClient.syncRecipesDelta(docStore)
                    driveCfg = driveClient.loadConfig()
                    if (syncRes is DriveSyncOutcome.Success) {
                        statusNote = "Connected & synced (↑${syncRes.pushedCount} ↓${syncRes.pulledCount})"
                    }
                }
                is GoogleDriveAuthHelper.DriveAuthState.Failed -> {
                    driveCfg = driveClient.loadConfig()
                    statusNote = auth.message
                }
                is GoogleDriveAuthHelper.DriveAuthState.NeedsConsent -> {
                    statusNote = "Additional Google consent required."
                }
            }
            driveAuthBusy = false
        }
    }

    fun launchGoogleDriveConnect() {
        scope.launch {
            driveAuthBusy = true
            when (val auth = GoogleDriveAuthHelper.requestAuthorization(context)) {
                is GoogleDriveAuthHelper.DriveAuthState.NeedsConsent -> {
                    driveAuthBusy = false
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(auth.intentSender).build())
                }
                is GoogleDriveAuthHelper.DriveAuthState.Authorized -> {
                    val enabledCfg = driveClient.loadConfig().copy(
                        syncEnabled = true,
                        accountEmail = auth.accountEmail,
                        lastStatus = "Connected: ${auth.accountEmail}"
                    )
                    driveClient.saveConfig(enabledCfg)
                    driveCfg = enabledCfg
                    DriveSyncWorker.scheduleOrCancel(context, enabledCfg)
                    statusNote = "Google Drive connected (${auth.accountEmail})"
                    driveAuthBusy = false
                }
                is GoogleDriveAuthHelper.DriveAuthState.Failed -> {
                    statusNote = auth.message
                    driveAuthBusy = false
                }
            }
        }
    }

    ProfileSubDrawerScaffold(
        title = "Cloud & Drive Sync",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Enable Google Drive Sync",
                description = "Syncs non-destructive develop JSON recipes and optional imported photos via private appDataFolder.",
                checked = driveCfg.syncEnabled,
                onCheckedChange = { enabled ->
                    val updated = driveCfg.copy(syncEnabled = enabled)
                    driveCfg = updated
                    driveClient.saveConfig(updated)
                    DriveSyncWorker.scheduleOrCancel(context, updated)
                    if (enabled && !updated.isConnected) {
                        launchGoogleDriveConnect()
                    } else {
                        statusNote = if (enabled) {
                            "Google Drive Sync enabled (${updated.storageCap.label})"
                        } else {
                            "Google Drive Sync paused (100% local offline)"
                        }
                    }
                }
            )
            if (driveCfg.syncEnabled) {
                HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                SubDrawerSwitchRow(
                    title = "Sync Only Imported Photos",
                    checked = driveCfg.syncOnlyImportedPhotos,
                    onCheckedChange = { onlyImp ->
                        val updated = driveCfg.copy(syncOnlyImportedPhotos = onlyImp)
                        driveCfg = updated
                        driveClient.saveConfig(updated)
                    }
                )
                HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                SubDrawerSwitchRow(
                    title = "Sync Original Photos (RAW/JPEG)",
                    checked = driveCfg.syncOriginalPhotos,
                    onCheckedChange = { orig ->
                        val updated = driveCfg.copy(syncOriginalPhotos = orig)
                        driveCfg = updated
                        driveClient.saveConfig(updated)
                    }
                )
                HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                SubDrawerSwitchRow(
                    title = "Wi-Fi Only for Photos & RAW",
                    checked = driveCfg.wifiOnlyForPhotos,
                    onCheckedChange = { wifi ->
                        val updated = driveCfg.copy(wifiOnlyForPhotos = wifi)
                        driveCfg = updated
                        driveClient.saveConfig(updated)
                        DriveSyncWorker.scheduleOrCancel(context, updated)
                    }
                )
            }
        }

        if (driveCfg.syncEnabled) {
            SubDrawerBlockGap()

            SubDrawerSurfaceBlock(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                SubDrawerUppercaseHeader("DEDICATED DRIVE STORAGE LIMIT")
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DriveStorageCap.entries.forEach { cap ->
                        val sel = driveCfg.storageCap == cap
                        Surface(
                            color = if (sel) spectrum_400_blue else DrawerPalette.AccountCanvas,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (sel) SpectrumBlue else DrawerPalette.CardBorder),
                            modifier = Modifier.clickable {
                                val updated = driveCfg.copy(storageCap = cap)
                                driveCfg = updated
                                driveClient.saveConfig(updated)
                                statusNote = "Drive storage cap set to ${cap.label}"
                            }
                        ) {
                            Text(
                                text = cap.label,
                                color = if (sel) Color.White else DrawerPalette.TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                val usedLabel = driveClient.formatBytes(driveCfg.usedBytes)
                val capLabel = driveCfg.storageCap.label
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Dedicated Usage", color = DrawerPalette.TextMuted, fontSize = 13.sp)
                    Text("$usedLabel / $capLabel", color = DrawerPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { driveCfg.usageFraction },
                    color = if (driveCfg.usageFraction >= 0.9f) DrawerPalette.Danger else spectrum_400_blue,
                    trackColor = DrawerPalette.ProgressTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                )

                Spacer(Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!driveCfg.isConnected) {
                        Button(
                            onClick = { launchGoogleDriveConnect() },
                            enabled = !driveAuthBusy,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                        ) {
                            Text(if (driveAuthBusy) "Connecting..." else "Connect Google Drive", color = Color.White, fontSize = 13.sp)
                        }
                    } else {
                        Button(
                            onClick = {
                                scope.launch {
                                    driveAuthBusy = true
                                    when (val out = driveClient.syncRecipesDelta(docStore)) {
                                        is DriveSyncOutcome.Success -> {
                                            driveCfg = driveClient.loadConfig()
                                            statusNote = "Synced (↑${out.pushedCount} ↓${out.pulledCount})"
                                        }
                                        is DriveSyncOutcome.DedicatedCapReached -> {
                                            driveCfg = driveClient.loadConfig()
                                            statusNote = "Dedicated cap reached (${out.cap.label}). Increase cap to sync more."
                                        }
                                        is DriveSyncOutcome.GoogleQuotaExceeded -> {
                                            statusNote = "Your Google account storage is full."
                                        }
                                        is DriveSyncOutcome.AuthRequired -> {
                                            statusNote = out.reason
                                        }
                                        is DriveSyncOutcome.Failure -> {
                                            statusNote = out.message
                                        }
                                    }
                                    driveAuthBusy = false
                                }
                            },
                            enabled = !driveAuthBusy,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                        ) {
                            Text(if (driveAuthBusy) "Syncing..." else "Sync Now", color = Color.White, fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                driveClient.disconnectAccount()
                                driveCfg = driveClient.loadConfig()
                                DriveSyncWorker.scheduleOrCancel(context, driveCfg)
                                statusNote = "Google Drive disconnected."
                            },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, DrawerPalette.CardBorder)
                        ) {
                            Text("Disconnect", color = DrawerPalette.Danger, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        if (!statusNote.isNullOrBlank()) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(statusNote!!, color = DrawerPalette.linkColor(), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PreferencesUsageInfoSubDrawerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var sendUsage by remember { mutableStateOf(prefs.getBoolean("send_usage_info", false)) }

    ProfileSubDrawerScaffold(
        title = "Send Usage Info",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Send Usage Info",
                description = "Optional local diagnostics preference. StudioRAW sends zero telemetry unless you explicitly configure a companion server.",
                checked = sendUsage,
                onCheckedChange = {
                    sendUsage = it
                    prefs.edit().putBoolean("send_usage_info", it).apply()
                }
            )
        }
    }
}

// =============================================================================
// 8. S06e — WHAT'S NEW SUB-DRAWER
// =============================================================================
@Composable
private fun WhatsNewSubDrawerScreen(
    onBack: () -> Unit,
    onOpenSamplePhoto: () -> Unit
) {
    val highlights = remember {
        listOf(
            Triple(
                "Gallery Border Frames & C2PA",
                "Export photographs framed with Gallery White, Polaroid Matte, or Cinema Letterbox borders plus signed ES256 Content Credentials.",
                "Export Sheet"
            ),
            Triple(
                "Pro Camera2 Histogram & Zebra HUD",
                "Real-time 64-bin RGB luminance histogram and highlight Zebra clipping pattern overlay inside Pro Capture mode.",
                "Camera HUD"
            ),
            Triple(
                "On-Device AI Masking & Optical Lens Blur",
                "BiRefNet Subject, SegFormer Sky, 11-region People Parsing, MobileSAM Objects, Depth Anything V2 Bokeh, and LaMa Remove.",
                "Open in Editor"
            ),
            Triple(
                "Video Grading & 3D .cube LUT Export",
                "Media3 non-destructive GLSL video pipeline with Whites/Blacks/Dehaze, Hold-to-Compare Original, and standard .cube LUT export.",
                "Video & LUTs"
            ),
            Triple(
                "Dual Darkroom Accent Themes",
                "Switch anytime between StudioRAW Oceanic Teal (#0E7C7B) and Lightroom Cobalt Blue (#1473E6) under Preferences > Appearance.",
                "Themes"
            )
        )
    }

    ProfileSubDrawerScaffold(
        title = "What's New",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DrawerPalette.Surface)
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SubDrawerUppercaseHeader("SEE WHAT'S NEW • RELEASE v1.5.0")
            Text(
                text = "Full Mobile RAW Studio & Offline AI Engine",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Built clean-room for speed, color fidelity, and privacy-first on-device photography.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            highlights.forEach { (title, desc, badge) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(DrawerPalette.Surface)
                        .border(1.dp, DrawerPalette.Hairline, RoundedCornerShape(8.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = badge.uppercase(),
                        color = DrawerPalette.linkColor(),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = title,
                        color = DrawerPalette.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = desc,
                        color = DrawerPalette.TextMuted,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onOpenSamplePhoto,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Try Features in Editor", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// =============================================================================
// 9. S06f — ABOUT STUDIORAW SUB-DRAWER (Matches Screenshot_20261024-201303)
// =============================================================================
@Composable
private fun AboutStudioRawSubDrawerScreen(onBack: () -> Unit) {
    var activeLegalTopic by remember { mutableStateOf<Pair<String, String>?>(null) }

    val architectureStack = remember {
        listOf(
            "OpenGL ES 3.0 9-Stage RAW Develop Engine",
            "ONNX Runtime XNNPACK & NNAPI Acceleration",
            "BiRefNet-Lite Subject Segmentation",
            "SegFormer-B0 ADE20K Sky Parsing",
            "BiSeNet 19-Class Portrait Retouch Engine",
            "Depth Anything V2 Small Monocular Depth",
            "LaMa FP16 Generative Clean Removal",
            "MobileSAM Promptable Object Refinement",
            "C2PA ES256 JUMBF APP11 Content Signer",
            "AndroidX Media3 GLSL Video Pipeline",
            "Room SQLite WAL + FTS4 Local Catalog",
            "Google Drive appDataFolder Delta Merger"
        )
    }

    ProfileSubDrawerScaffold(
        title = "About StudioRAW",
        onBack = onBack,
        containerColor = DrawerPalette.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "STUDIORAW ANDROID",
                    color = DrawerPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 0.4.sp
                )
                Text(
                    text = "v1.5.0",
                    color = DrawerPalette.TextMuted,
                    fontSize = 14.sp
                )
            }

            Text(
                text = "© 2024 – 2026 StudioRAW Project. All rights reserved.",
                color = DrawerPalette.TextPrimary,
                fontSize = 14.sp
            )

            Text(
                text = "StudioRAW is an independent clean-room mobile darkroom suite focused on on-device AI editing, open photographic standards (.XMP, .cube, DNG, C2PA), and local-first privacy.",
                color = DrawerPalette.TextPrimary,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )

            SubDrawerLinkText(
                label = "THIRD PARTY NOTICES",
                urlDisplay = "studioraw://notices/open-source-licenses",
                onClick = {
                    activeLegalTopic = "Third Party Notices" to
                        "Includes ONNX Runtime, OpenCV image utilities, AndroidX Jetpack Compose & Media3, Kotlin Coroutines, and standard C2PA X.509/ECDSA AndroidKeyStore APIs."
                }
            )
            SubDrawerLinkText(
                label = "PRIVACY POLICY",
                urlDisplay = "studioraw://privacy/local-first-policy",
                onClick = {
                    activeLegalTopic = "Privacy Policy" to
                        "StudioRAW processes photos, faces, masks, and AI inference offline on your device. No analytics or photos leave your device unless you explicitly opt into Google Drive or your own self-hosted server."
                }
            )
            SubDrawerLinkText(
                label = "TERMS OF USE",
                urlDisplay = "studioraw://legal/clean-room-terms",
                onClick = {
                    activeLegalTopic = "Terms of Use" to
                        "Your edited photos, presets, and RAW negatives belong 100% to you with zero cloud lock-in."
                }
            )
            SubDrawerLinkText(
                label = "AI & MODEL TRANSPARENCY",
                urlDisplay = "studioraw://legal/model-cards",
                onClick = {
                    activeLegalTopic = "AI & Model Transparency" to
                        "Bundled models stay compact on-device for predictable offline speed; optional generative expansion downloads remain opt-in."
                }
            )

            Spacer(Modifier.height(4.dp))

            Text(
                text = "ENGINE & ARCHITECTURE",
                color = DrawerPalette.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                architectureStack.forEach { item ->
                    Text(
                        text = item,
                        color = DrawerPalette.TextMuted,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    activeLegalTopic?.let { (heading, body) ->
        SpectrumModalDialog(
            title = heading,
            onDismiss = { activeLegalTopic = null },
            confirmLabel = "Close",
            dismissLabel = null,
            onConfirm = { activeLegalTopic = null }
        ) {
            Text(
                text = body,
                color = DrawerPalette.TextPrimary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
        }
    }
}

// =============================================================================
// 10. S06g — LOCAL STORAGE SUB-DRAWER (Matches Screenshot_20261024-201307)
// =============================================================================
@Composable
private fun LocalStorageSubDrawerScreen(
    photoCount: Int,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val docStore = remember { LocalDocumentStore(context) }
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }

    var storageLocationLabel by remember { mutableStateOf("Device storage") }
    var showLocationMenu by remember { mutableStateOf(false) }
    var showCacheLimitMenu by remember { mutableStateOf(false) }
    var showDetailsExpanded by remember { mutableStateOf(false) }
    var cacheLimitGb by remember { mutableIntStateOf(prefs.getInt("max_cache_limit_gb", 10)) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    data class StorageMetrics(
        val totalDeviceBytes: Long,
        val usedDeviceBytes: Long,
        val freeDeviceBytes: Long,
        val diskCacheBytes: Long,
        val retouchedBytes: Long,
        val aiModelsBytes: Long,
        val catalogStats: LocalDocumentStore.CatalogStatsSummary
    )

    val metrics by produceState<StorageMetrics?>(initialValue = null, refreshTrigger, storageLocationLabel) {
        value = withContext(Dispatchers.IO) {
            val targetPath = if (storageLocationLabel == "Device storage") {
                Environment.getDataDirectory().absolutePath
            } else {
                context.filesDir.absolutePath
            }
            val stat = StatFs(targetPath)
            val total = stat.totalBytes
            val free = stat.availableBytes
            val used = (total - free).coerceAtLeast(0L)

            fun dirBytes(f: File): Long =
                if (!f.exists()) 0L else if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirBytes(it) } ?: 0L)

            val retouchedDir = File(context.filesDir, "retouched")
            val retouchedBytes = dirBytes(retouchedDir)
            val cacheBytes = dirBytes(context.cacheDir)
            val aiSummary = ModelManager(context).getStorageSummary()
            val stats = docStore.getCatalogStats()

            StorageMetrics(
                totalDeviceBytes = total,
                usedDeviceBytes = used,
                freeDeviceBytes = free,
                diskCacheBytes = cacheBytes,
                retouchedBytes = retouchedBytes,
                aiModelsBytes = aiSummary.installedModelsBytes,
                catalogStats = stats
            )
        }
    }

    val cacheOptions = remember {
        listOf(1 to "1 GB", 2 to "2 GB", 4 to "4 GB", 10 to "10 GB", 20 to "20 GB", -1 to "Maximum available")
    }
    val currentLimitLabel = cacheOptions.firstOrNull { it.first == cacheLimitGb }?.second ?: "${cacheLimitGb} GB"

    ProfileSubDrawerScaffold(
        title = "Local storage",
        onBack = onBack,
        containerColor = DrawerPalette.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = "Storage used",
                color = DrawerPalette.TextMuted,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(10.dp))

            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { showLocationMenu = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = storageLocationLabel,
                        color = DrawerPalette.TextPrimary,
                        fontSize = 15.5.sp
                    )
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                        contentDescription = null,
                        tint = DrawerPalette.TextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                DropdownMenu(
                    expanded = showLocationMenu,
                    onDismissRequest = { showLocationMenu = false },
                    modifier = Modifier.spectrumMenuSurface()
                ) {
                    listOf("Device storage", "App files & cache").forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option,
                                    color = if (option == storageLocationLabel) SpectrumBlue else DrawerPalette.TextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            onClick = {
                                storageLocationLabel = option
                                showLocationMenu = false
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            SubDrawerUppercaseHeader("SPACE USED")
            Spacer(Modifier.height(10.dp))

            val totalBytes = metrics?.totalDeviceBytes?.coerceAtLeast(1L) ?: 1L
            val usedBytes = metrics?.usedDeviceBytes ?: 0L
            val freeBytes = metrics?.freeDeviceBytes ?: 0L
            val fraction = (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0.02f, 1f)

            LinearProgressIndicator(
                progress = { fraction },
                color = if (AppThemeState.current == AppAccentTheme.TEAL) SpectrumBlue else Color(0xFF9E9E9E),
                trackColor = DrawerPalette.ProgressTrack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${formatGigabytes(usedBytes)} of ${formatGigabytes(totalBytes)} used",
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.5.sp
                )
                Text(
                    text = "${formatGigabytes(freeBytes)} free",
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.5.sp
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { showDetailsExpanded = !showDetailsExpanded }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(
                        if (showDetailsExpanded) R.drawable.ic_lr_chevron_down else R.drawable.ic_lr_chevron_right
                    ),
                    contentDescription = null,
                    tint = DrawerPalette.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Details",
                    color = DrawerPalette.TextMuted,
                    fontSize = 15.5.sp
                )
            }

            if (showDetailsExpanded) {
                val m = metrics
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp, top = 6.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StorageBreakdownRow("Cataloged Library Items", "$photoCount photos • ${m?.catalogStats?.recipeCount ?: 0} edits")
                    StorageBreakdownRow("Temporary Render Cache", formatHumanBytes(m?.diskCacheBytes ?: 0L))
                    StorageBreakdownRow("Retouched & Mask Plates", formatHumanBytes(m?.retouchedBytes ?: 0L))
                    StorageBreakdownRow("Bundled & On-Demand AI Models", formatHumanBytes(m?.aiModelsBytes ?: 0L))
                    StorageBreakdownRow("Virtual Copies & Albums", "${m?.catalogStats?.virtualCopyCount ?: 0} copies • ${m?.catalogStats?.albumCount ?: 0} albums")
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 1.dp)
            Spacer(Modifier.height(20.dp))

            SubDrawerUppercaseHeader("MANAGE STORAGE")
            Spacer(Modifier.height(18.dp))

            Text(
                text = "Cache size limit",
                color = DrawerPalette.TextPrimary,
                fontSize = 15.5.sp
            )
            Spacer(Modifier.height(12.dp))

            // Outlined Dropdown Box matching 201307
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, DrawerPalette.DropdownBorder, RoundedCornerShape(4.dp))
                        .clickable { showCacheLimitMenu = true }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = currentLimitLabel,
                        color = DrawerPalette.TextPrimary,
                        fontSize = 15.sp
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                        contentDescription = null,
                        tint = DrawerPalette.TextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }

                DropdownMenu(
                    expanded = showCacheLimitMenu,
                    onDismissRequest = { showCacheLimitMenu = false },
                    modifier = Modifier.spectrumMenuSurface()
                ) {
                    cacheOptions.forEach { (gbVal, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    color = if (gbVal == cacheLimitGb) SpectrumBlue else DrawerPalette.TextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            onClick = {
                                cacheLimitGb = gbVal
                                prefs.edit().putInt("max_cache_limit_gb", gbVal).apply()
                                showCacheLimitMenu = false
                                if (gbVal > 0) {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            docStore.enforceCacheLimitBytes(gbVal.toLong() * 1024L * 1024L * 1024L)
                                        }
                                        refreshTrigger++
                                    }
                                }
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "A smaller cache means fewer temporary renders and previews are stored on your device. This limits fast switching in low-storage environments.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )

            Spacer(Modifier.height(20.dp))

            // Outlined Clear Cache Pill Button matching 201307
            Surface(
                color = Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.dp, DrawerPalette.MutedPillBorder),
                modifier = Modifier.clickable {
                    scope.launch {
                        withContext(Dispatchers.IO) { docStore.clearDiskCaches() }
                        refreshTrigger++
                    }
                }
            ) {
                Text(
                    text = "Clear Cache",
                    color = DrawerPalette.TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
                )
            }

            Spacer(Modifier.height(14.dp))
            val totalTempBytes = (metrics?.diskCacheBytes ?: 0L) + (metrics?.retouchedBytes ?: 0L)
            Text(
                text = if (totalTempBytes < 1024L) "The cache is empty." else "${formatHumanBytes(totalTempBytes)} currently cached on device.",
                color = DrawerPalette.TextMuted,
                fontSize = 13.5.sp
            )
        }
    }
}

@Composable
private fun StorageBreakdownRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = DrawerPalette.TextPrimary, fontSize = 13.5.sp)
        Text(value, color = DrawerPalette.TextMuted, fontSize = 13.5.sp)
    }
}

// =============================================================================
// 11. S06h — HELP & SUPPORT + NESTED SHORTCUTS & FAQS SUB-DRAWERS
// (Matches Screenshot_20261024-201313 pixel-for-pixel in card spacing)
// =============================================================================
@Composable
private fun HelpSupportSubDrawerScreen(
    onBack: () -> Unit,
    onNavigate: (ProfileSubRoute) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var diagnosticMode by remember { mutableStateOf(prefs.getBoolean("diagnostic_mode_enabled", false)) }
    var showReportSheet by remember { mutableStateOf(false) }
    var issueSteps by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    ProfileSubDrawerScaffold(
        title = "Help & Support",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        // Card 1: Shortcuts, Coach Marks, FAQs (exact 201313 order)
        SubDrawerSurfaceBlock {
            SubDrawerNavRow(
                title = "Gesture & Keyboard Shortcuts",
                onClick = { onNavigate(ProfileSubRoute.HelpShortcuts) }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Reset Coach Marks and Dialogs",
                showChevron = false,
                onClick = {
                    prefs.edit()
                        .remove("coachmark_masking_seen")
                        .remove("coachmark_lens_blur_seen")
                        .remove("coachmark_before_after_seen")
                        .putBoolean("coachmarks_reset_flag", true)
                        .apply()
                    statusBanner = "Coach Marks and Dialogs have been reset."
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Check out FAQs",
                showChevron = false,
                onClick = { onNavigate(ProfileSubRoute.HelpFaqs) }
            )
        }

        SubDrawerBlockGap()

        // Card 2: Forum, Contact Support, Request a Feature
        SubDrawerSurfaceBlock {
            SubDrawerNavRow(
                title = "Access our Support Forum",
                showChevron = false,
                onClick = {
                    statusBanner = "Offline Documentation & Tutorials opened in FAQs."
                    onNavigate(ProfileSubRoute.HelpFaqs)
                }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Contact StudioRAW Support",
                showChevron = false,
                onClick = { showReportSheet = true }
            )
            HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
            SubDrawerNavRow(
                title = "Request a Feature",
                showChevron = false,
                onClick = { showReportSheet = true }
            )
        }

        SubDrawerBlockGap()

        // Card 3: Report an Issue
        SubDrawerSurfaceBlock {
            SubDrawerNavRow(
                title = "Report an Issue",
                onClick = { showReportSheet = true }
            )
        }

        SubDrawerBlockGap()

        // Card 4: Enable Diagnostic Mode
        SubDrawerSurfaceBlock {
            SubDrawerSwitchRow(
                title = "Enable Diagnostic Mode",
                description = "By re-creating the steps that led to an issue, you can copy a summarized local diagnostic snapshot to inspect or share.",
                checked = diagnosticMode,
                onCheckedChange = {
                    diagnosticMode = it
                    prefs.edit().putBoolean("diagnostic_mode_enabled", it).apply()
                    statusBanner = if (it) {
                        "Diagnostic Mode active. Reproduce steps, then export snapshot."
                    } else {
                        "Diagnostic Mode disabled."
                    }
                }
            )
            if (diagnosticMode) {
                Box(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
                    OutlinedButton(
                        onClick = {
                            val snapshot = buildString {
                                appendLine("StudioRAW Diagnostic Snapshot v1.5.0")
                                appendLine("Theme: ${AppThemeState.current.label}")
                                appendLine("Device SDK: ${android.os.Build.VERSION.SDK_INT} (${android.os.Build.MODEL})")
                                appendLine("Cache Limit GB: ${prefs.getInt("max_cache_limit_gb", 10)}")
                            }
                            clipboard.setText(AnnotatedString(snapshot))
                            statusBanner = "Diagnostic snapshot copied to clipboard."
                        },
                        shape = CircleShape,
                        border = BorderStroke(1.dp, DrawerPalette.OutlinePillBorder)
                    ) {
                        Text("Copy Diagnostic Snapshot", color = DrawerPalette.TextPrimary, fontSize = 13.5.sp)
                    }
                }
            }
        }

        if (!statusBanner.isNullOrBlank()) {
            Text(
                text = statusBanner!!,
                color = DrawerPalette.linkColor(),
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }
    }

    if (showReportSheet) {
        SpectrumModalDialog(
            title = "Report an Issue / Request",
            onDismiss = { showReportSheet = false },
            confirmLabel = "Save Report",
            confirmEnabled = issueSteps.isNotBlank(),
            onConfirm = {
                prefs.edit().putString("last_support_issue", issueSteps.trim()).apply()
                clipboard.setText(AnnotatedString("StudioRAW Report:\n${issueSteps.trim()}"))
                issueSteps = ""
                showReportSheet = false
                statusBanner = "Issue notes saved & copied to clipboard."
            }
        ) {
            Text(
                text = "Include the steps that caused the problem or feature suggestion:",
                color = DrawerPalette.TextMuted,
                fontSize = 13.sp
            )
            OutlinedTextField(
                value = issueSteps,
                onValueChange = { issueSteps = it },
                placeholder = { Text("Step-by-step details...", fontSize = 13.sp) },
                minLines = 3,
                colors = spectrumTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun HelpShortcutsSubDrawerScreen(onBack: () -> Unit) {
    val sections = remember {
        listOf(
            "LOUPE" to listOf(
                "Long Press Canvas" to "Before / After original preview",
                "Double-Tap Photo" to "Toggle 100% Detail / Fit zoom",
                "Two-Finger Tap" to "Toggle Info Overlay / Histogram HUD",
                "Alt-Drag Exposure / Whites" to "Live Highlight & Shadow Clipping view",
                "Ctrl + Z / Ctrl + Y" to "Undo / Redo edit history"
            ),
            "EDIT" to listOf(
                "Double-Tap Slider" to "Reset adjustment back to neutral 0",
                "Drag Vertically While Sliding" to "Precision 0.01 fine adjustment control",
                "Target Adjustment Tool (TAT)" to "Drag directly on image in Curve / Color Mix"
            ),
            "CROP" to listOf(
                "Pinch / Drag Corners" to "Resize crop frame with locked aspect ratio",
                "Two-Finger Rotate" to "Straighten horizon angle interactively",
                "Protractor Dial Drag" to "Fine degree straighten (-45° to +45°)"
            ),
            "CAPTURE" to listOf(
                "Volume Keys" to "Shutter release in Pro Camera2",
                "Long Exposure Badge" to "Multi-frame HDR & RAW DNG burst merge"
            )
        )
    }

    ProfileSubDrawerScaffold(
        title = "Gesture & Keyboard Shortcuts",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        sections.forEachIndexed { secIdx, (heading, rows) ->
            if (secIdx > 0) SubDrawerBlockGap()
            SubDrawerSurfaceBlock {
                SubDrawerUppercaseHeader(
                    text = heading,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp)
                )
                rows.forEachIndexed { idx, (gesture, action) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = gesture,
                            color = DrawerPalette.TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(0.46f).padding(end = 12.dp)
                        )
                        Text(
                            text = action,
                            color = DrawerPalette.TextMuted,
                            fontSize = 13.5.sp,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(0.54f)
                        )
                    }
                    if (idx != rows.lastIndex) {
                        HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpFaqsSubDrawerScreen(onBack: () -> Unit) {
    val faqs = remember {
        listOf(
            "Do AI Masking, Depth Blur, and Remove work offline?" to
                "Yes. Core AI models (BiRefNet-Lite, SegFormer, BiSeNet, Depth Anything V2, MobileSAM, and LaMa) are bundled inside the APK and execute locally via ONNX Runtime without internet.",
            "How do I switch between StudioRAW Teal and Lightroom Blue themes?" to
                "Open Navigation Drawer -> Preferences -> Appearance & Interface, then select your accent theme. All tabs, buttons, dials, and sliders update immediately.",
            "Does Clearing Cache delete my edited photos or recipes?" to
                "No. Clearing cache only frees temporary render previews. Non-destructive develop recipes remain safely inside your SQLite catalog database.",
            "How does Google Drive BYOS sync work?" to
                "Under Preferences -> Cloud & Drive Sync, connect your Google account to sync develop JSON recipes and optional imported originals into a private appDataFolder."
        )
    }

    ProfileSubDrawerScaffold(
        title = "FAQs",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock {
            faqs.forEachIndexed { idx, (q, a) ->
                var expanded by remember { mutableStateOf(idx == 0) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = q,
                            color = DrawerPalette.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f).padding(end = 10.dp)
                        )
                        Icon(
                            painter = painterResource(
                                if (expanded) R.drawable.ic_lr_chevron_down else R.drawable.ic_lr_chevron_right
                            ),
                            contentDescription = null,
                            tint = DrawerPalette.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    if (expanded) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = a,
                            color = DrawerPalette.TextMuted,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
                if (idx != faqs.lastIndex) {
                    HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                }
            }
        }
    }
}

// =============================================================================
// 12. S06i — NOTIFICATIONS SUB-DRAWER
// =============================================================================
@Composable
private fun NotificationsSubDrawerScreen(
    onBack: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenCloudSync: () -> Unit
) {
    val context = LocalContext.current
    val docStore = remember { LocalDocumentStore(context) }
    val driveCfg = remember { GoogleDriveSyncClient(context).loadConfig() }
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var filterTab by remember { mutableStateOf("All") }

    val stats by produceState<LocalDocumentStore.CatalogStatsSummary?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { docStore.getCatalogStats() }
    }

    data class NotifEntry(
        val category: String,
        val title: String,
        val body: String,
        val timestamp: String,
        val onAction: (() -> Unit)? = null
    )

    val entries = remember(stats, driveCfg) {
        buildList {
            val s = stats
            if (driveCfg.isConnected) {
                val timeStr = if (driveCfg.lastSyncTimestampMs > 0L) {
                    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(driveCfg.lastSyncTimestampMs))
                } else {
                    "Ready"
                }
                add(
                    NotifEntry(
                        category = "Sync",
                        title = "Google Drive Backup Connected",
                        body = "${driveCfg.accountEmail} • ${driveCfg.lastStatus.ifBlank { "Private appDataFolder active" }}",
                        timestamp = timeStr,
                        onAction = onOpenCloudSync
                    )
                )
            } else {
                add(
                    NotifEntry(
                        category = "Sync",
                        title = "100% Local Offline Library Active",
                        body = "Cloud uploads paused. Tap to optionally connect Google Drive backup.",
                        timestamp = "Local",
                        onAction = onOpenCloudSync
                    )
                )
            }
            if (s != null) {
                add(
                    NotifEntry(
                        category = "System",
                        title = "Local Darkroom Catalog Healthy",
                        body = "${s.recipeCount} non-destructive recipes • ${s.albumCount} albums • ${formatHumanBytes(s.diskCacheBytes)} cache used.",
                        timestamp = "Now",
                        onAction = onOpenStorage
                    )
                )
            }
            add(
                NotifEntry(
                    category = "System",
                    title = "C2PA Content Credentials Ready",
                    body = if (prefs.getBoolean("c2pa_default_enabled", false)) {
                        "ES256 JUMBF provenance signing is ON by default for exports."
                    } else {
                        "Enable automatic ES256 JUMBF signing under Preferences > Content Credentials."
                    },
                    timestamp = "Export"
                )
            )
        }
    }

    val filtered = remember(entries, filterTab) {
        if (filterTab == "All") entries else entries.filter { it.category.equals(filterTab, ignoreCase = true) }
    }

    ProfileSubDrawerScaffold(
        title = "Notifications",
        onBack = onBack,
        containerColor = DrawerPalette.BlackGap
    ) {
        SubDrawerSurfaceBlock(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            SpectrumSegmentedControl(
                options = listOf("All" to "All Activity", "Sync" to "Sync", "System" to "System"),
                selectedKey = filterTab,
                onSelect = { filterTab = it }
            )
        }

        SubDrawerBlockGap()

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("You're all caught up.", color = DrawerPalette.TextMuted, fontSize = 15.sp)
            }
        } else {
            SubDrawerSurfaceBlock {
                filtered.forEachIndexed { idx, entry ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { m -> if (entry.onAction != null) m.clickable(onClick = entry.onAction) else m }
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.title,
                                color = DrawerPalette.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = entry.timestamp,
                                color = DrawerPalette.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            text = entry.body,
                            color = DrawerPalette.TextMuted,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )
                    }
                    if (idx != filtered.lastIndex) {
                        HorizontalDivider(color = DrawerPalette.Hairline, thickness = 0.8.dp)
                    }
                }
            }
        }
    }
}

// =============================================================================
// 13. S06j — RATE STUDIORAW INTERACTIVE SPECTRUM SHEET
// =============================================================================
@Composable
private fun RateStudioRawDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }
    var selectedStars by remember { mutableIntStateOf(prefs.getInt("user_app_rating", 5).coerceIn(1, 5)) }
    var selectedTags by remember { mutableStateOf(setOf<String>()) }
    var comment by remember { mutableStateOf("") }
    val tags = remember { listOf("RAW Engine", "AI Masking", "Lens Blur Bokeh", "Remove AI", "Export & C2PA") }

    BackHandler(enabled = true) { onDismiss() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xBD000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = DrawerPalette.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, DrawerPalette.CardBorder),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Rate StudioRAW",
                        color = DrawerPalette.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_close),
                            contentDescription = "Close",
                            tint = DrawerPalette.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Text(
                    text = "How has your editing experience been with StudioRAW?",
                    color = DrawerPalette.TextMuted,
                    fontSize = 13.5.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    (1..5).forEach { star ->
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_star_filled),
                            contentDescription = "Rate $star stars",
                            tint = if (star <= selectedStars) DrawerPalette.GoldStar else Color(0xFF454545),
                            modifier = Modifier
                                .size(34.dp)
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    selectedStars = star
                                }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tags.forEach { tag ->
                        val active = tag in selectedTags
                        Surface(
                            color = if (active) spectrum_400_blue else DrawerPalette.AccountCanvas,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (active) SpectrumBlue else DrawerPalette.CardBorder),
                            modifier = Modifier.clickable {
                                selectedTags = if (active) selectedTags - tag else selectedTags + tag
                            }
                        ) {
                            Text(
                                text = tag,
                                color = if (active) Color.White else DrawerPalette.TextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    placeholder = { Text("Optional feedback...", fontSize = 13.sp) },
                    minLines = 2,
                    colors = spectrumTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Not Now", color = DrawerPalette.TextMuted, fontSize = 14.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            prefs.edit()
                                .putInt("user_app_rating", selectedStars)
                                .putString("user_app_rating_note", comment.trim())
                                .apply()
                            Toast.makeText(context, "Rated $selectedStars/5 — thank you!", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                    ) {
                        Text("Submit", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

// =============================================================================
// 14. CLEAN MONOCHROME VECTOR GLYPHS & AVATAR EMBLEM (No External XML Edits)
// =============================================================================
@Composable
private fun SinglePersonVectorIcon(color: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val w = size.width
        val h = size.height
        drawCircle(
            color = color,
            radius = w * 0.19f,
            center = Offset(w * 0.5f, h * 0.30f)
        )
        val shoulders = Path().apply {
            moveTo(w * 0.17f, h * 0.85f)
            quadraticTo(w * 0.17f, h * 0.56f, w * 0.50f, h * 0.56f)
            quadraticTo(w * 0.83f, h * 0.56f, w * 0.83f, h * 0.85f)
            close()
        }
        drawPath(path = shoulders, color = color)
    }
}

@Composable
private fun ProfileEmblemAvatar(size: Dp) {
    val primary = if (AppThemeState.current == AppAccentTheme.LIGHTROOM_BLUE) {
        DrawerPalette.AvatarCyanTop
    } else {
        SpectrumBlue
    }
    val secondary = if (AppThemeState.current == AppAccentTheme.LIGHTROOM_BLUE) {
        DrawerPalette.AvatarCyanBase
    } else {
        spectrum_400_blue
    }
    Canvas(modifier = Modifier.size(size).clip(CircleShape)) {
        drawCircle(color = primary)
        val path = Path().apply {
            moveTo(this@Canvas.size.width * 0.42f, 0f)
            lineTo(this@Canvas.size.width * 0.25f, this@Canvas.size.height * 0.72f)
            lineTo(this@Canvas.size.width, this@Canvas.size.height * 0.72f)
            lineTo(this@Canvas.size.width, this@Canvas.size.height)
            lineTo(0f, this@Canvas.size.height)
            lineTo(0f, 0f)
            close()
        }
        drawPath(path = path, color = secondary)
    }
}

@Composable
private fun FlaskVectorIcon(color: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.36f, h * 0.14f)
            lineTo(w * 0.64f, h * 0.14f)
            moveTo(w * 0.42f, h * 0.14f)
            lineTo(w * 0.42f, h * 0.38f)
            lineTo(w * 0.18f, h * 0.80f)
            quadraticTo(w * 0.14f, h * 0.88f, w * 0.24f, h * 0.88f)
            lineTo(w * 0.76f, h * 0.88f)
            quadraticTo(w * 0.86f, h * 0.88f, w * 0.82f, h * 0.80f)
            lineTo(w * 0.58f, h * 0.38f)
            lineTo(w * 0.58f, h * 0.14f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.28f, h * 0.66f),
            end = Offset(w * 0.72f, h * 0.66f),
            strokeWidth = w * 0.075f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun GearVectorIcon(color: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val rInner = size.minDimension * 0.16f
        val rOuter = size.minDimension * 0.34f
        drawCircle(
            color = color,
            radius = rInner,
            center = Offset(cx, cy),
            style = Stroke(width = size.minDimension * 0.11f)
        )
        drawCircle(
            color = color,
            radius = rOuter,
            center = Offset(cx, cy),
            style = Stroke(width = size.minDimension * 0.12f)
        )
        for (i in 0 until 8) {
            val ang = i * (PI / 4.0)
            val x1 = cx + (rOuter * 0.92f * cos(ang)).toFloat()
            val y1 = cy + (rOuter * 0.92f * sin(ang)).toFloat()
            val x2 = cx + (size.minDimension * 0.45f * cos(ang)).toFloat()
            val y2 = cy + (size.minDimension * 0.45f * sin(ang)).toFloat()
            drawLine(
                color = color,
                start = Offset(x1, y1),
                end = Offset(x2, y2),
                strokeWidth = size.minDimension * 0.12f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun MegaphoneVectorIcon(color: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val w = size.width
        val h = size.height
        val horn = Path().apply {
            moveTo(w * 0.18f, h * 0.42f)
            lineTo(w * 0.44f, h * 0.38f)
            lineTo(w * 0.80f, h * 0.20f)
            lineTo(w * 0.80f, h * 0.72f)
            lineTo(w * 0.44f, h * 0.56f)
            lineTo(w * 0.18f, h * 0.54f)
            close()
        }
        drawPath(
            path = horn,
            color = color,
            style = Stroke(width = w * 0.08f, join = StrokeJoin.Round, cap = StrokeCap.Round)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.30f, h * 0.55f),
            end = Offset(w * 0.38f, h * 0.82f),
            strokeWidth = w * 0.09f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun AppMonogramBadge(tint: Color) {
    Box(
        modifier = Modifier
            .size(21.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(tint),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "SR",
            color = DrawerPalette.Surface,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp
        )
    }
}

@Composable
private fun ExternalLinkVectorIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.22f),
            size = Size(w * 0.64f, h * 0.64f),
            cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
            style = Stroke(width = w * 0.09f)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.48f, h * 0.52f),
            end = Offset(w * 0.84f, h * 0.16f),
            strokeWidth = w * 0.095f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.58f, h * 0.16f),
            end = Offset(w * 0.84f, h * 0.16f),
            strokeWidth = w * 0.095f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.84f, h * 0.16f),
            end = Offset(w * 0.84f, h * 0.42f),
            strokeWidth = w * 0.095f,
            cap = StrokeCap.Round
        )
    }
}

private fun formatGigabytes(bytes: Long): String {
    val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f GB", gb)
}

private fun formatHumanBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
