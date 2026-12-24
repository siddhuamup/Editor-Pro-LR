package com.cleanlr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.ui.LightroomLibraryScreen
import com.cleanlr.ui.editor.EditorScreen
import com.cleanlr.ui.editor.EditorViewModel
import com.cleanlr.ui.shortcuts.KeyboardShortcutsHandler
import com.cleanlr.ui.camera.CameraScreen
import com.cleanlr.ui.video.VideoEditorScreen
import com.cleanlr.ui.video.ReelsComposerScreen
import com.cleanlr.ui.usb.PtpImportScreen
import com.cleanlr.ui.theme.CleanLightroomTheme

class MainActivity : ComponentActivity() {

    companion object {
        private const val STATE_EDITOR_VISIBLE = "nav_is_editor_visible"
        private const val STATE_CAMERA_VISIBLE = "nav_is_camera_visible"
        private const val STATE_PTP_VISIBLE = "nav_is_ptp_visible"
    }

    private val viewModel: EditorViewModel by viewModels()
    private var isEditorVisible by mutableStateOf(false)
    private var isCameraVisible by mutableStateOf(false)
    private var activeVideoAsset by mutableStateOf<MediaAsset?>(null)
    private var reelsComposerAssets by mutableStateOf<List<MediaAsset>?>(null)
    private var isPtpImportVisible by mutableStateOf(false)
    private lateinit var shortcutsHandler: KeyboardShortcutsHandler

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            isEditorVisible = savedInstanceState.getBoolean(STATE_EDITOR_VISIBLE, false)
            isCameraVisible = savedInstanceState.getBoolean(STATE_CAMERA_VISIBLE, false)
            isPtpImportVisible = savedInstanceState.getBoolean(STATE_PTP_VISIBLE, false)
        }
        com.cleanlr.ui.theme.AppThemeState.load(applicationContext)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        shortcutsHandler = KeyboardShortcutsHandler(viewModel)

        consumeIncomingIntent(intent)

        setContent {
            CleanLightroomTheme {
                BackHandler(enabled = isCameraVisible || isEditorVisible || activeVideoAsset != null || reelsComposerAssets != null || isPtpImportVisible) {
                    when {
                        isCameraVisible -> isCameraVisible = false
                        isPtpImportVisible -> isPtpImportVisible = false
                        activeVideoAsset != null -> activeVideoAsset = null
                        reelsComposerAssets != null -> reelsComposerAssets = null
                        isEditorVisible -> isEditorVisible = false
                    }
                }

                when {
                    isCameraVisible -> {
                        CameraScreen(
                            onClose = { isCameraVisible = false },
                            onPhotoCaptured = { uri ->
                                viewModel.setCleanScreenMode(false)
                                viewModel.loadFromUri(uri)
                                isCameraVisible = false
                                isEditorVisible = true
                            }
                        )
                    }
                    isPtpImportVisible -> {
                        PtpImportScreen(
                            onBack = { isPtpImportVisible = false },
                            onImportedToEditor = { uri ->
                                isPtpImportVisible = false
                                viewModel.setCleanScreenMode(false)
                                viewModel.loadFromUri(uri)
                                isEditorVisible = true
                            }
                        )
                    }
                    activeVideoAsset != null -> {
                        val vid = activeVideoAsset!!
                        VideoEditorScreen(
                            videoUri = vid.uri,
                            fileName = vid.fileName,
                            onBack = { activeVideoAsset = null },
                            onFrameExtractedToEditor = { frameUri ->
                                activeVideoAsset = null
                                viewModel.setCleanScreenMode(false)
                                viewModel.loadFromUri(frameUri)
                                isEditorVisible = true
                            }
                        )
                    }
                    reelsComposerAssets != null -> {
                        val sel = reelsComposerAssets!!
                        ReelsComposerScreen(
                            availableAssets = sel,
                            initialSelection = sel,
                            onBack = { reelsComposerAssets = null }
                        )
                    }
                    isEditorVisible -> {
                        EditorScreen(
                            viewModel = viewModel,
                            onBack = { isEditorVisible = false },
                            onOpenCamera = { isCameraVisible = true }
                        )
                    }
                    else -> {
                        LightroomLibraryScreen(
                            onPhotoSelected = { uri ->
                                viewModel.setCleanScreenMode(false)
                                viewModel.loadFromUri(uri)
                                isEditorVisible = true
                            },
                            onOpenCamera = { isCameraVisible = true },
                            onVideoSelected = { asset ->
                                activeVideoAsset = asset
                            },
                            onOpenReelsComposer = { assets ->
                                reelsComposerAssets = assets
                            },
                            onOpenPtpImport = { isPtpImportVisible = true }
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_EDITOR_VISIBLE, isEditorVisible)
        outState.putBoolean(STATE_CAMERA_VISIBLE, isCameraVisible)
        outState.putBoolean(STATE_PTP_VISIBLE, isPtpImportVisible)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIncomingIntent(intent)
    }

    private fun consumeIncomingIntent(intent: Intent?) {
        if (intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            isPtpImportVisible = true
            return
        }
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }
        uri?.let {
            val mime = contentResolver.getType(it).orEmpty()
            if (mime.startsWith("video/", ignoreCase = true)) {
                activeVideoAsset = MediaAsset(
                    uriString = it.toString(),
                    fileName = it.lastPathSegment ?: "SharedVideo.mp4",
                    mimeType = mime
                )
            } else {
                viewModel.loadFromUri(it)
                isEditorVisible = true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!::shortcutsHandler.isInitialized) return super.onKeyDown(keyCode, event)
        if (currentFocus is android.widget.EditText) return super.onKeyDown(keyCode, event)
        if (event != null && shortcutsHandler.handleKeyDown(keyCode, event)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (!::shortcutsHandler.isInitialized) return super.onKeyUp(keyCode, event)
        if (currentFocus is android.widget.EditText) return super.onKeyUp(keyCode, event)
        if (event != null && shortcutsHandler.handleKeyUp(keyCode, event)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
