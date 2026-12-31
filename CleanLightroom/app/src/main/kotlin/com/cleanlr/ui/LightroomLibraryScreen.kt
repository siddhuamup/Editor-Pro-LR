package com.cleanlr.ui

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cleanlr.R
import com.cleanlr.catalog.CatalogRepository
import com.cleanlr.catalog.MediaAsset
import com.cleanlr.catalog.MediaStoreScanner
import com.cleanlr.model.SubMask
import com.cleanlr.storage.LibraryAlbum
import com.cleanlr.storage.LibraryFolder
import com.cleanlr.storage.LocalDocumentStore
import com.cleanlr.storage.VirtualCopyRecord
import com.cleanlr.ui.components.*
import com.cleanlr.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private enum class LightroomWorkspace(val label: String) {
    GALLERY("Gallery"),
    LIGHTROOM("StudioRAW"),
    COMMUNITY("Community")
}

private data class PhotoSearchTags(
    val smartCategories: Set<String> = emptySet(),
    val searchableText: String = "",
    val faceCount: Int = 0,
    val primaryFaceRegion: com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion? = null,
    val personClusterKey: String? = null
)

private data class LibraryPeopleCluster(
    val clusterKey: String,
    val label: String,
    val count: Int,
    val sampleAsset: MediaAsset,
    val faceRegion: com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion
)

private data class SmartCullSummaryState(
    val scanned: Int,
    val pickCount: Int,
    val reviewCount: Int,
    val rejectBlurryCount: Int,
    val rejectExposureCount: Int
) {
    val rejectCount: Int get() = rejectBlurryCount + rejectExposureCount
}

private data class LibraryGridItem(
    val asset: MediaAsset,
    val virtualCopy: VirtualCopyRecord? = null,
    val trashEntry: com.cleanlr.storage.TrashEntry? = null
) {
    val itemKey: String
        get() = trashEntry?.let { "trash:${it.id}" }
            ?: virtualCopy?.let { "vc:${it.id}" }
            ?: "asset:${asset.uriString}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LightroomLibraryScreen(
    onPhotoSelected: (Uri) -> Unit,
    onOpenCamera: () -> Unit = {},
    onVideoSelected: (MediaAsset) -> Unit = {},
    onOpenReelsComposer: (List<MediaAsset>) -> Unit = {},
    onOpenPtpImport: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val imagePermission = remember { imageReadPermission() }
    var hasPhotoAccess by remember { mutableStateOf(hasImageReadPermission(context, imagePermission)) }
    var photos by remember { mutableStateOf<List<MediaAsset>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }
    var workspace by remember { mutableStateOf(LightroomWorkspace.LIGHTROOM) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selectedSmartChip by remember { mutableStateOf<String?>(null) }
    var filterMode by remember { mutableStateOf("All") } // All, RAW Only, Edited, Picked, Rejected, 3+ Stars
    var sortMode by remember { mutableStateOf("Newest") } // Newest, Oldest, Name
    var showSortMenu by remember { mutableStateOf(false) }
    var collection by remember { mutableStateOf("Imports") }
    var selectedAlbumId by remember { mutableStateOf<String?>(null) }
    var selectedPeopleCluster by remember { mutableStateOf<String?>(null) }
    var galleryCollection by remember { mutableStateOf("Photos on device") }
    var showCollectionMenu by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var showSlideshow by remember { mutableStateOf(false) }
    var activeDrawerDialogTopic by remember { mutableStateOf<String?>(null) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedItemKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pinchColumnOverride by remember { mutableStateOf<Int?>(null) }
    var metaVersion by remember { mutableIntStateOf(0) }
    var catalogVersion by remember { mutableIntStateOf(0) }

    val docStore = remember { LocalDocumentStore(context) }
    val libPrefs = remember { context.getSharedPreferences("cleanlr_library_prefs", Context.MODE_PRIVATE) }

    LaunchedEffect(Unit) {
        val maxGb = libPrefs.getInt("max_cache_limit_gb", 4)
        if (maxGb > 0) {
            withContext(Dispatchers.IO) {
                docStore.enforceCacheLimitBytes(maxGb.toLong() * 1024L * 1024L * 1024L)
            }
        }
    }

    // Albums, Folders, Virtual Copies & Dialogs State
    var folders by remember(catalogVersion) { mutableStateOf(docStore.loadFolders()) }
    var albums by remember(catalogVersion) { mutableStateOf(docStore.loadAlbums()) }
    var virtualCopies by remember(catalogVersion) { mutableStateOf(docStore.loadVirtualCopies()) }
    var trashEntries by remember(catalogVersion) { mutableStateOf(docStore.loadTrashEntries()) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var pendingMoveUris by remember { mutableStateOf<List<String>?>(null) }
    var pendingDeleteTargets by remember { mutableStateOf<Pair<List<MediaAsset>, List<VirtualCopyRecord>>?>(null) }
    var pendingDeleteForcePermanent by remember { mutableStateOf(false) }
    var pendingDeviceDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var actionSheetItem by remember { mutableStateOf<LibraryGridItem?>(null) }
    var pendingBatchExportItems by remember { mutableStateOf<List<LibraryGridItem>>(emptyList()) }
    var showLibraryBatchExportConfig by remember { mutableStateOf(false) }
    var activeLibraryBatchId by remember { mutableStateOf<String?>(null) }
    val activeLibraryBatchProgress by remember(activeLibraryBatchId) {
        activeLibraryBatchId?.let { com.cleanlr.export.BatchExportManager.instance.observeProgress(it) }
            ?: kotlinx.coroutines.flow.MutableStateFlow(null)
    }.collectAsState()
    var libraryStatusBanner by remember { mutableStateOf<String?>(null) }
    var isAutoCulling by remember { mutableStateOf(false) }
    var smartCullSummary by remember { mutableStateOf<SmartCullSummaryState?>(null) }

    // AI Smart Search Index
    val smartSearchChips = remember {
        listOf("People", "Food", "Nature", "Sky", "Animals", "Cameras", "Lenses", "Locations")
    }
    var photoSearchIndex by remember { mutableStateOf<Map<String, PhotoSearchTags>>(emptyMap()) }
    var semanticMatchScores by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }

    // View Options state
    var isJustifiedGrid by remember { mutableStateOf(true) }
    var isGridSegmented by remember { mutableStateOf(true) }
    var segmentBy by remember { mutableStateOf("Date") }

    val repository = remember { CatalogRepository() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPhotoAccess = granted
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            docStore.setActiveCopyRecipeKey(LocalDocumentStore.recipeKeyForUri(it.toString()), null)
            onPhotoSelected(it)
        }
    }

    fun applyLocalPostDeleteCleanup(deletedUriStrings: List<String>, deletedCopies: List<VirtualCopyRecord>) {
        if (deletedUriStrings.isNotEmpty()) {
            val delSet = deletedUriStrings.toSet()
            photos = photos.filterNot { it.uriString in delSet }
            deletedUriStrings.forEach { u ->
                docStore.deleteVirtualCopiesForUri(u)
                docStore.deleteRecipe(LocalDocumentStore.recipeKeyForUri(u))
            }
            docStore.removePhotosFromAlbums(deletedUriStrings)
            val trashIdsForUri = docStore.loadTrashEntries().filter { it.uriString in delSet }.map { it.id }
            docStore.permanentlyDeleteFromTrash(trashIdsForUri)
        }
        if (deletedCopies.isNotEmpty()) {
            val copyIds = deletedCopies.mapTo(HashSet()) { it.id }
            deletedCopies.forEach { vc ->
                docStore.deleteVirtualCopy(vc.id)
            }
            val trashIdsForCopy = docStore.loadTrashEntries().filter { it.virtualCopyId in copyIds }.map { it.id }
            docStore.permanentlyDeleteFromTrash(trashIdsForCopy)
        }
        selectedItemKeys = emptySet()
        isMultiSelectMode = false
        catalogVersion++
        metaVersion++
    }

    fun moveTargetsToTrash(assetsToTrash: List<MediaAsset>, copiesToTrash: List<VirtualCopyRecord>) {
        val nameMap = assetsToTrash.associate { it.uriString to it.fileName }
        var count = 0
        if (assetsToTrash.isNotEmpty()) {
            count += docStore.softDeleteToTrash(assetsToTrash.map { it.uriString }, nameMap).size
        }
        if (copiesToTrash.isNotEmpty()) {
            count += docStore.softDeleteVirtualCopiesToTrash(copiesToTrash).size
        }
        selectedItemKeys = emptySet()
        isMultiSelectMode = false
        catalogVersion++
        libraryStatusBanner = "Moved $count item${if (count == 1) "" else "s"} to Recently Deleted (60 days)"
    }

    fun restoreFromTrashIds(entryIds: List<String>) {
        val restored = docStore.restoreFromTrash(entryIds)
        selectedItemKeys = emptySet()
        isMultiSelectMode = false
        catalogVersion++
        if (restored.isNotEmpty()) {
            libraryStatusBanner = "Restored ${restored.size} item${if (restored.size == 1) "" else "s"} to Library"
        }
    }

    val deleteIntentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pending = pendingDeviceDeleteUris
            pendingDeviceDeleteUris = emptyList()
            applyLocalPostDeleteCleanup(pending, emptyList())
            libraryStatusBanner = "Deleted ${pending.size} ${if (pending.size == 1) "photo" else "photos"} from device"
        } else {
            pendingDeviceDeleteUris = emptyList()
        }
    }

    fun executePermanentDelete(assetsToDelete: List<MediaAsset>, copiesToDelete: List<VirtualCopyRecord>) {
        if (copiesToDelete.isNotEmpty() && assetsToDelete.isEmpty()) {
            applyLocalPostDeleteCleanup(emptyList(), copiesToDelete)
            libraryStatusBanner = "Removed ${copiesToDelete.size} virtual ${if (copiesToDelete.size == 1) "copy" else "copies"}"
            return
        }
        // Delete any standalone selected virtual copies immediately
        if (copiesToDelete.isNotEmpty()) {
            copiesToDelete.forEach { docStore.deleteVirtualCopy(it.id) }
            catalogVersion++
        }
        if (assetsToDelete.isEmpty()) return

        val uris = assetsToDelete.map { it.uri }
        val uriStrings = assetsToDelete.map { it.uriString }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, uris)
                pendingDeviceDeleteUris = uriStrings
                deleteIntentLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
            }.onFailure {
                libraryStatusBanner = "Unable to request device delete: ${it.message}"
            }
        } else {
            coroutineScope.launch(Dispatchers.IO) {
                val deletedUris = mutableListOf<String>()
                var recoverableIntent: android.content.IntentSender? = null
                val remaining = mutableListOf<String>()
                for (asset in assetsToDelete) {
                    try {
                        val rows = context.contentResolver.delete(asset.uri, null, null)
                        if (rows > 0) deletedUris.add(asset.uriString)
                    } catch (e: SecurityException) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                            if (recoverableIntent == null) {
                                recoverableIntent = e.userAction.actionIntent.intentSender
                            }
                            remaining.add(asset.uriString)
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("LightroomLibrary", "Device delete failed for ${asset.uriString}: ${e.message}")
                    }
                }
                withContext(Dispatchers.Main) {
                    if (deletedUris.isNotEmpty()) {
                        applyLocalPostDeleteCleanup(deletedUris, emptyList())
                        libraryStatusBanner = "Deleted ${deletedUris.size} ${if (deletedUris.size == 1) "photo" else "photos"} from device"
                    }
                    val intentSender = recoverableIntent
                    if (intentSender != null && remaining.isNotEmpty()) {
                        pendingDeviceDeleteUris = remaining
                        deleteIntentLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }
                }
            }
        }
    }

    // Refresh albums / virtual copies when returning from Camera or Editor
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                catalogVersion++
                metaVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!hasPhotoAccess) permissionLauncher.launch(imagePermission)
    }

    LaunchedEffect(hasPhotoAccess) {
        if (!hasPhotoAccess) return@LaunchedEffect
        isScanning = true
        photos = withContext(Dispatchers.IO) {
            repository.clear()
            MediaStoreScanner.scanMediaStore(context, repository)
            repository.getPagedAssets(pageSize = 5000).items
        }
        isScanning = false
    }

    // Background Smart Search Indexer (EXIF + Recipes + Filename + Thumbnail Heuristics)
    LaunchedEffect(photos, catalogVersion) {
        if (photos.isEmpty()) {
            photoSearchIndex = emptyMap()
            return@LaunchedEffect
        }
        val computed = withContext(Dispatchers.IO) {
            val map = HashMap<String, PhotoSearchTags>(photos.size)
            photos.forEachIndexed { idx, asset ->
                map[asset.uriString] = analyzePhotoForSmartSearch(
                    context = context,
                    asset = asset,
                    docStore = docStore,
                    sampleThumbnail = idx < 180
                )
            }
            map
        }
        photoSearchIndex = computed
    }

    LaunchedEffect(query, photos, photoSearchIndex) {
        val q = query.trim()
        if (q.isEmpty()) {
            semanticMatchScores = emptyMap()
        } else {
            val matches = com.cleanlr.ai.SemanticSearchEngine.search(
                context = context,
                store = docStore,
                query = q,
                assets = photos
            )
            semanticMatchScores = matches.associate { it.assetKey to it.score }
        }
    }

    LaunchedEffect(libraryStatusBanner) {
        if (libraryStatusBanner != null) {
            kotlinx.coroutines.delay(2600L)
            libraryStatusBanner = null
        }
    }

    val activeAlbum = remember(albums, selectedAlbumId) {
        selectedAlbumId?.let { id -> albums.firstOrNull { it.id == id } }
    }
    val trashedAssetUris = remember(trashEntries) {
        trashEntries.filter { it.virtualCopyId == null }.mapTo(HashSet()) { it.uriString }
    }
    val isTrashCollection = workspace == LightroomWorkspace.LIGHTROOM && activeAlbum == null && collection == "Recently Deleted"
    val isPeopleCollection = workspace == LightroomWorkspace.LIGHTROOM && activeAlbum == null && collection == "People"

    val peopleClusters = remember(photos, photoSearchIndex, trashedAssetUris) {
        val grouped = linkedMapOf<String, MutableList<Pair<MediaAsset, PhotoSearchTags>>>()
        for (asset in photos) {
            if (asset.uriString in trashedAssetUris) continue
            val tags = photoSearchIndex[asset.uriString] ?: continue
            val cKey = tags.personClusterKey
            if (cKey != null && tags.primaryFaceRegion != null) {
                grouped.getOrPut(cKey) { mutableListOf() }.add(asset to tags)
            }
        }
        grouped.entries.mapIndexed { idx, (key, list) ->
            val first = list.first()
            LibraryPeopleCluster(
                clusterKey = key,
                label = "Person ${idx + 1}",
                count = list.size,
                sampleAsset = first.first,
                faceRegion = first.second.primaryFaceRegion!!
            )
        }
    }

    val visibleGridItems = remember(
        photos,
        virtualCopies,
        trashEntries,
        trashedAssetUris,
        query,
        selectedSmartChip,
        selectedPeopleCluster,
        photoSearchIndex,
        filterMode,
        sortMode,
        metaVersion,
        workspace,
        collection,
        activeAlbum,
        galleryCollection
    ) {
        if (workspace == LightroomWorkspace.LIGHTROOM && activeAlbum == null && collection == "Recently Deleted") {
            val photoByUri = photos.associateBy { it.uriString }
            return@remember trashEntries.mapNotNull { entry ->
                val baseAsset = photoByUri[entry.uriString] ?: return@mapNotNull null
                val vc = if (entry.virtualCopyId != null && entry.virtualCopyRecipeKey != null) {
                    VirtualCopyRecord(
                        id = entry.virtualCopyId,
                        sourceUriString = entry.uriString,
                        copyName = entry.virtualCopyName ?: "Copy",
                        recipeKey = entry.virtualCopyRecipeKey,
                        createdAt = entry.deletedAtMs
                    )
                } else null
                LibraryGridItem(asset = baseAsset, virtualCopy = vc, trashEntry = entry)
            }
        }

        val albumUriSet = if (workspace == LightroomWorkspace.LIGHTROOM && activeAlbum != null) {
            activeAlbum.photoUriStrings.toSet()
        } else {
            null
        }
        val nowMs = System.currentTimeMillis()
        val recentCutoffMs = nowMs - 7L * 24L * 3600L * 1000L

        val autoAddScreenshots = libPrefs.getBoolean("auto_add_screenshots", false)
        val autoAddCamera = libPrefs.getBoolean("auto_add_camera", true)

        val filteredAssets = photos.filter { photo ->
            if (photo.uriString in trashedAssetUris) return@filter false
            if (albumUriSet != null && photo.uriString !in albumUriSet) return@filter false

            if (workspace == LightroomWorkspace.LIGHTROOM && activeAlbum == null) {
                val isShot = photo.fileName.contains("screenshot", true)
                val isCam = photo.fileName.contains("IMG", true) || photo.fileName.contains("LR_CAP", true) || photo.fileName.contains("PXL", true)
                if (!autoAddScreenshots && isShot) return@filter false
                if (!autoAddCamera && isCam && !photo.isRaw && docStore.loadRecipeDirect(LocalDocumentStore.recipeKeyForUri(photo.uriString)) == null) return@filter false
                when (collection) {
                    "Recently added" -> if (photo.dateTaken < recentCutoffMs) return@filter false
                    "Edited" -> {
                        val baseKey = LocalDocumentStore.recipeKeyForUri(photo.uriString)
                        if (!photo.hasEdits && docStore.loadRecipeDirect(baseKey) == null) return@filter false
                    }
                    "People" -> {
                        val tagsEntry = photoSearchIndex[photo.uriString]
                        val isPerson = (tagsEntry?.faceCount ?: 0) > 0 || (tagsEntry?.smartCategories?.contains("People") == true)
                        if (!isPerson) return@filter false
                        if (selectedPeopleCluster != null && tagsEntry?.personClusterKey != selectedPeopleCluster) return@filter false
                    }
                }
            } else if (workspace == LightroomWorkspace.GALLERY) {
                when (galleryCollection) {
                    "Camera" -> if (!photo.fileName.contains("IMG", true) && !photo.fileName.contains("LR_CAP", true) && !photo.fileName.contains("PXL", true) && !photo.isRaw) return@filter false
                    "Screenshots" -> if (!photo.fileName.contains("screen", true)) return@filter false
                    "WhatsApp" -> if (!photo.fileName.contains("WA", true)) return@filter false
                }
            }

            val tagsEntry = photoSearchIndex[photo.uriString]
            if (selectedSmartChip != null) {
                val matchesChip = tagsEntry?.smartCategories?.contains(selectedSmartChip) == true
                if (!matchesChip) return@filter false
            }

            val q = query.trim()
            val baseKeyForSearch = LocalDocumentStore.recipeKeyForUri(photo.uriString)
            val qOk = q.isEmpty() ||
                photo.fileName.contains(q, ignoreCase = true) ||
                (tagsEntry?.searchableText?.contains(q, ignoreCase = true) == true) ||
                semanticMatchScores.containsKey(baseKeyForSearch)
            if (!qOk) return@filter false

            val baseKey = LocalDocumentStore.recipeKeyForUri(photo.uriString)
            when (filterMode) {
                "RAW Only" -> photo.isRaw
                "Edited" -> photo.hasEdits || docStore.loadRecipeDirect(baseKey) != null
                "Picked" -> docStore.loadAssetMeta(photo.uriString).second == "PICK"
                "Rejected" -> docStore.loadAssetMeta(photo.uriString).second == "REJECT"
                "3+ Stars" -> docStore.loadAssetMeta(photo.uriString).first >= 3
                else -> true
            }
        }

        val sortedAssets = when (sortMode) {
            "Oldest" -> filteredAssets.sortedBy { it.dateTaken }
            "Name" -> filteredAssets.sortedBy { it.fileName.lowercase() }
            else -> filteredAssets.sortedByDescending { it.dateTaken }
        }

        val copiesByUri = if (workspace == LightroomWorkspace.LIGHTROOM) {
            virtualCopies.groupBy { it.sourceUriString }
        } else {
            emptyMap()
        }

        buildList {
            for (asset in sortedAssets) {
                add(LibraryGridItem(asset = asset, virtualCopy = null))
                copiesByUri[asset.uriString]?.forEach { vc ->
                    add(LibraryGridItem(asset = asset, virtualCopy = vc))
                }
            }
        }
    }

    fun openGridItem(item: LibraryGridItem) {
        if (item.asset.isVideo) {
            onVideoSelected(item.asset)
            return
        }
        val baseKey = LocalDocumentStore.recipeKeyForUri(item.asset.uriString)
        if (item.virtualCopy != null) {
            docStore.setActiveCopyRecipeKey(baseKey, item.virtualCopy.recipeKey)
        } else {
            docStore.setActiveCopyRecipeKey(baseKey, null)
        }
        onPhotoSelected(item.asset.uri)
    }

    fun createVirtualCopiesForItems(items: List<LibraryGridItem>) {
        if (items.isEmpty()) return
        val created = items.map { item ->
            val baseKey = LocalDocumentStore.recipeKeyForUri(item.asset.uriString)
            val sourceRecipeKey = item.virtualCopy?.recipeKey ?: baseKey
            docStore.createVirtualCopy(item.asset.uriString, sourceRecipeKey)
        }
        catalogVersion++
        libraryStatusBanner = "Created ${created.size} virtual ${if (created.size == 1) "copy" else "copies"}"
    }

    // Intercept Android Back when Drawer or Search is open so Back doesn't exit the app
    BackHandler(enabled = drawerState.isOpen || searchOpen || isMultiSelectMode) {
        when {
            drawerState.isOpen -> coroutineScope.launch { drawerState.close() }
            isMultiSelectMode -> {
                isMultiSelectMode = false
                selectedItemKeys = emptySet()
            }
            searchOpen -> {
                searchOpen = false
                query = ""
                selectedSmartChip = null
            }
        }
    }

    // Modal Navigation Drawer
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = LrSheetBg,
                drawerContentColor = Color.White,
                drawerShape = RoundedCornerShape(0.dp),
                modifier = Modifier.width(304.dp)
            ) {
                LibraryNavigationDrawerContent(
                    onCloseDrawer = { coroutineScope.launch { drawerState.close() } },
                    onSelectTopic = { topic ->
                        activeDrawerDialogTopic = topic
                        coroutineScope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = Color.Black,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                NavigationBar(
                    modifier = Modifier.navigationBarsPadding(),
                    containerColor = Color(0xFF1D1D1D),
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = workspace == LightroomWorkspace.GALLERY,
                        onClick = { workspace = LightroomWorkspace.GALLERY },
                        icon = { Icon(painter = painterResource(R.drawable.ic_lr_device_tab), contentDescription = null, modifier = Modifier.size(24.dp)) },
                        label = { Text("Gallery", fontSize = 11.sp) },
                        colors = libraryNavigationColors()
                    )
                    NavigationBarItem(
                        selected = workspace == LightroomWorkspace.LIGHTROOM,
                        onClick = { workspace = LightroomWorkspace.LIGHTROOM },
                        icon = { Icon(painter = painterResource(R.drawable.ic_lr_lightroom_cloud_tab), contentDescription = null, modifier = Modifier.size(24.dp)) },
                        label = { Text("StudioRAW", fontSize = 11.sp) },
                        colors = libraryNavigationColors()
                    )
                    NavigationBarItem(
                        selected = workspace == LightroomWorkspace.COMMUNITY,
                        onClick = { workspace = LightroomWorkspace.COMMUNITY },
                        icon = { Icon(painter = painterResource(R.drawable.ic_lr_community_tab), contentDescription = null, modifier = Modifier.size(24.dp)) },
                        label = { Text("Community", fontSize = 11.sp) },
                        colors = libraryNavigationColors()
                    )
                }
            }
        ) { insets ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets)
                    .background(Color.Black)
            ) {
                // Top Bar with Hamburger, Search, Bell, Cloud, Overflow
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(54.dp)
                        .background(Color(0xFF1A1A1A))
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { coroutineScope.launch { drawerState.open() } }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lr_hamburger_menu),
                            contentDescription = "Navigation drawer",
                            tint = Color(0xFFE3E3E3),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (workspace == LightroomWorkspace.COMMUNITY) {
                        var communitySearchOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = { communitySearchOpen = !communitySearchOpen }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_search_bar),
                                contentDescription = "Search Community",
                                tint = if (communitySearchOpen) SpectrumBlue else Color(0xFFE3E3E3),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = { showFilterMenu = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_filter_funnel),
                                contentDescription = "Filter",
                                tint = Color(0xFFE3E3E3),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 6.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(SpectrumBlue)
                                .clickable { activeDrawerDialogTopic = "Account" }
                        )
                    } else if (workspace == LightroomWorkspace.LIGHTROOM) {
                        IconButton(onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) {
                                query = ""
                                selectedSmartChip = null
                            }
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lr_search_bar),
                                contentDescription = "Search",
                                tint = if (searchOpen || selectedSmartChip != null) SpectrumBlue else Color(0xFFE3E3E3),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = { activeDrawerDialogTopic = "Notifications" }) {
                            Icon(painter = painterResource(R.drawable.ic_lr_notifications_bell), contentDescription = "Notifications", tint = Color(0xFFE3E3E3), modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = { activeDrawerDialogTopic = "Local storage" }) {
                            Icon(painter = painterResource(R.drawable.ic_lr_cloud_uploading), contentDescription = "Cloud & Local Storage", tint = Color(0xFFE3E3E3), modifier = Modifier.size(22.dp))
                        }
                    }
                    IconButton(onClick = { showViewOptionsSheet = true }) {
                        Icon(painter = painterResource(R.drawable.ic_lr_more_vert), contentDescription = "View options and more", tint = Color(0xFFE3E3E3), modifier = Modifier.size(22.dp))
                    }
                }

                if (workspace == LightroomWorkspace.COMMUNITY) {
                    InteractiveCommunityWorkspace(
                        photos = photos,
                        onOpenWithPreset = { asset, preset ->
                            val baseKey = LocalDocumentStore.recipeKeyForUri(asset.uriString)
                            docStore.setActiveCopyRecipeKey(baseKey, null)
                            val applied = com.cleanlr.preset.PresetManager.applyPresetWithAmount(com.cleanlr.model.EditRecipe(), preset, 100f)
                            docStore.saveLastEditedRecipe(asset.uriString, applied)
                            onPhotoSelected(asset.uri)
                        },
                        onPickPhoto = { importLauncher.launch("image/*") }
                    )
                } else {
                    // Header Row: Collection Dropdown / Search Input, Filter & Sort
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .padding(start = 16.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (searchOpen) {
                            TextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("Search photos, cameras, tags...", color = Color.Gray) },
                                trailingIcon = {
                                    if (query.isNotEmpty() || selectedSmartChip != null) {
                                        IconButton(onClick = {
                                            query = ""
                                            selectedSmartChip = null
                                        }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_close),
                                                contentDescription = "Clear search",
                                                tint = Color(0xFFCCCCCC),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedIndicatorColor = SpectrumBlue,
                                    unfocusedIndicatorColor = Color.DarkGray
                                )
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showCollectionMenu = true }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = when {
                                            workspace == LightroomWorkspace.GALLERY -> galleryCollection
                                            activeAlbum != null -> activeAlbum.name
                                            else -> collection
                                        },
                                        color = Color.White,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                                        contentDescription = "Choose collection",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                if (workspace != LightroomWorkspace.GALLERY) {
                                    Text(
                                        text = "${visibleGridItems.size} items",
                                        color = Color(0xFF9B9B9B),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showCollectionMenu,
                                onDismissRequest = { showCollectionMenu = false },
                                modifier = Modifier.spectrumMenuSurface()
                            ) {
                                if (workspace == LightroomWorkspace.GALLERY) {
                                    listOf("Photos on device", "Camera", "Screenshots", "WhatsApp").forEach { item ->
                                        DropdownMenuItem(
                                            text = { Text(item) },
                                            onClick = {
                                                galleryCollection = item
                                                showCollectionMenu = false
                                            }
                                        )
                                    }
                                } else {
                                    listOf("Imports", "All photos", "People", "Recently added", "Edited", "Recently Deleted").forEach { item ->
                                        val suffix = when (item) {
                                            "People" -> if (peopleClusters.isNotEmpty()) " (${peopleClusters.size})" else ""
                                            "Recently Deleted" -> if (trashEntries.isNotEmpty()) " (${trashEntries.size})" else ""
                                            else -> ""
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = (if (activeAlbum == null && collection == item) "✓ $item" else item) + suffix,
                                                    color = if (activeAlbum == null && collection == item) SpectrumBlue else Color.White
                                                )
                                            },
                                            onClick = {
                                                selectedAlbumId = null
                                                selectedPeopleCluster = null
                                                collection = item
                                                showCollectionMenu = false
                                            }
                                        )
                                    }

                                    if (folders.isNotEmpty() || albums.isNotEmpty()) {
                                        HorizontalDivider()
                                    }
                                    folders.forEach { folder ->
                                        val folderAlbums = albums.filter { it.folderId == folder.id }
                                        DropdownMenuItem(
                                            enabled = folderAlbums.isNotEmpty(),
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_lr_folder),
                                                    contentDescription = null,
                                                    tint = SpectrumTextSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            text = { Text(folder.name, fontWeight = FontWeight.SemiBold, color = SpectrumTextPrimary) },
                                            onClick = {
                                                folderAlbums.firstOrNull()?.let { firstAlbum ->
                                                    selectedAlbumId = firstAlbum.id
                                                    showCollectionMenu = false
                                                }
                                            }
                                        )
                                        folderAlbums.forEach { album ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = "   ${album.name} (${album.photoUriStrings.size})",
                                                        color = if (selectedAlbumId == album.id) SpectrumBlue else Color.White
                                                    )
                                                },
                                                onClick = {
                                                    selectedAlbumId = album.id
                                                    showCollectionMenu = false
                                                }
                                            )
                                        }
                                    }
                                    albums.filter { it.folderId == null }.forEach { album ->
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_lr_move_to_album),
                                                    contentDescription = null,
                                                    tint = SpectrumBlue,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            text = {
                                                Text(
                                                    text = "${album.name} (${album.photoUriStrings.size})",
                                                    color = if (selectedAlbumId == album.id) SpectrumBlue else Color.White
                                                )
                                            },
                                            onClick = {
                                                selectedAlbumId = album.id
                                                showCollectionMenu = false
                                            }
                                        )
                                    }

                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_add_to_album),
                                                contentDescription = null,
                                                tint = SpectrumBlue,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        text = { Text("Create Album", color = SpectrumBlue, fontWeight = FontWeight.Medium) },
                                        onClick = {
                                            showCollectionMenu = false
                                            showCreateAlbumDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_lr_folder),
                                                contentDescription = null,
                                                tint = SpectrumBlue,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        text = { Text("Create Folder", color = SpectrumBlue, fontWeight = FontWeight.Medium) },
                                        onClick = {
                                            showCollectionMenu = false
                                            showCreateFolderDialog = true
                                        }
                                    )
                                }
                            }
                        }

                        if (!searchOpen) {
                            Surface(
                                color = if (isAutoCulling) SpectrumBlue else Color(0xFF1F1F24),
                                shape = RoundedCornerShape(14.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    0.9.dp,
                                    SpectrumBlue.copy(alpha = if (isAutoCulling) 1f else 0.78f)
                                ),
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .clickable(enabled = !isAutoCulling && photos.isNotEmpty()) {
                                        val targets = visibleGridItems
                                            .map { it.asset }
                                            .distinctBy { it.uriString }
                                            .ifEmpty { photos }
                                            .filterNot { it.isVideo }
                                        if (targets.isEmpty()) {
                                            libraryStatusBanner = "No photos available for Smart Auto-Cull"
                                        } else {
                                            isAutoCulling = true
                                            libraryStatusBanner = "Analyzing ${targets.size} photos with Smart Auto-Cull..."
                                            coroutineScope.launch {
                                                val summary = withContext(Dispatchers.Default) {
                                                    var scanned = 0
                                                    var picks = 0
                                                    var reviews = 0
                                                    var rejectBlurry = 0
                                                    var rejectExposure = 0
                                                    for (asset in targets) {
                                                        val bmp = runCatching {
                                                            loadPhotoThumbnail(context, asset.uri, sizePx = 320)
                                                        }.getOrNull() ?: continue
                                                        try {
                                                            val report = com.cleanlr.catalog.SmartCullAnalyzer.analyze(bmp)
                                                            scanned++
                                                            val (curRating, curFlag) = docStore.loadAssetMeta(asset.uriString)
                                                            when (report.verdict) {
                                                                com.cleanlr.catalog.CullVerdict.PICK -> {
                                                                    picks++
                                                                    docStore.saveAssetMeta(
                                                                        asset.uriString,
                                                                        rating = maxOf(curRating, 4),
                                                                        flagName = "PICK"
                                                                    )
                                                                }
                                                                com.cleanlr.catalog.CullVerdict.REVIEW -> {
                                                                    reviews++
                                                                    docStore.saveAssetMeta(
                                                                        asset.uriString,
                                                                        rating = curRating,
                                                                        flagName = curFlag
                                                                    )
                                                                }
                                                                com.cleanlr.catalog.CullVerdict.REJECT_BLURRY -> {
                                                                    rejectBlurry++
                                                                    docStore.saveAssetMeta(
                                                                        asset.uriString,
                                                                        rating = curRating,
                                                                        flagName = "REJECT"
                                                                    )
                                                                }
                                                                com.cleanlr.catalog.CullVerdict.REJECT_EXPOSURE -> {
                                                                    rejectExposure++
                                                                    docStore.saveAssetMeta(
                                                                        asset.uriString,
                                                                        rating = curRating,
                                                                        flagName = "REJECT"
                                                                    )
                                                                }
                                                            }
                                                        } finally {
                                                            if (!bmp.isRecycled) bmp.recycle()
                                                        }
                                                    }
                                                    SmartCullSummaryState(
                                                        scanned = scanned,
                                                        pickCount = picks,
                                                        reviewCount = reviews,
                                                        rejectBlurryCount = rejectBlurry,
                                                        rejectExposureCount = rejectExposure
                                                    )
                                                }
                                                metaVersion++
                                                smartCullSummary = summary
                                                libraryStatusBanner =
                                                    "Smart Auto-Cull: ${summary.pickCount} Pick • ${summary.reviewCount} Review • ${summary.rejectCount} Reject"
                                                isAutoCulling = false
                                            }
                                        }
                                    }
                            ) {
                                Text(
                                    text = if (isAutoCulling) "Culling..." else "Smart Auto-Cull",
                                    color = if (photos.isNotEmpty()) Color.White else Color(0xFF77777E),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        // Filter Button (All / RAW / Edited / Picked / Rejected / 3+ Stars)
                        Box {
                            IconButton(onClick = { showFilterMenu = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_filter_funnel),
                                    contentDescription = "Filter photos",
                                    tint = if (filterMode != "All") SpectrumBlue else Color(0xFFE3E3E3),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                                modifier = Modifier.spectrumMenuSurface()
                            ) {
                                listOf("All", "RAW Only", "Edited", "Picked", "Rejected", "3+ Stars").forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (filterMode == mode) "✓ $mode" else mode,
                                                color = if (filterMode == mode) SpectrumBlue else Color.White
                                            )
                                        },
                                        onClick = {
                                            filterMode = mode
                                            showFilterMenu = false
                                        }
                                    )
                                }
                            }
                        }

                        // Sort Button
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_sort_order),
                                    contentDescription = "Sort photos",
                                    tint = if (sortMode != "Newest") SpectrumBlue else Color(0xFFE3E3E3),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                modifier = Modifier.spectrumMenuSurface()
                            ) {
                                listOf("Newest" to "Capture Date (Newest)", "Oldest" to "Capture Date (Oldest)", "Name" to "File Name (A-Z)").forEach { (key, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (sortMode == key) "✓ $label" else label,
                                                color = if (sortMode == key) SpectrumBlue else Color.White
                                            )
                                        },
                                        onClick = {
                                            sortMode = key
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // AI Smart Search Chips Row (Shown under Search bar when search is open or active)
                    if (workspace == LightroomWorkspace.LIGHTROOM && (searchOpen || selectedSmartChip != null)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            smartSearchChips.forEach { chip ->
                                val isSelected = selectedSmartChip == chip
                                Surface(
                                    color = if (isSelected) SpectrumBlue else Color(0xFF1F1F24),
                                    shape = RoundedCornerShape(16.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        0.8.dp,
                                        if (isSelected) SpectrumBlue else Color(0xFF36363E)
                                    ),
                                    modifier = Modifier.clickable {
                                        selectedSmartChip = if (isSelected) null else chip
                                    }
                                ) {
                                    Text(
                                        text = chip,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    libraryStatusBanner?.let { banner ->
                        Surface(
                            color = SpectrumAccentContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = banner,
                                color = Color.White,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (isPeopleCollection || (workspace == LightroomWorkspace.LIGHTROOM && selectedSmartChip == "People")) {
                        Surface(
                            color = Color(0xFF141418),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = if (selectedPeopleCluster == null) SpectrumBlue else Color(0xFF222228),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.clickable { selectedPeopleCluster = null }
                                ) {
                                    Text(
                                        text = "All People (${peopleClusters.sumOf { it.count }})",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                                peopleClusters.forEach { cluster ->
                                    val selected = selectedPeopleCluster == cluster.clusterKey
                                    val clusterThumb by produceState<Bitmap?>(initialValue = null, key1 = cluster.sampleAsset.uriString) {
                                        value = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                                    context.contentResolver.loadThumbnail(cluster.sampleAsset.uri, Size(160, 160), null)
                                                } else null ?: return@runCatching null
                                                val r = cluster.faceRegion
                                                val x = (r.faceLeftNorm * bmp.width).toInt().coerceIn(0, (bmp.width - 2).coerceAtLeast(0))
                                                val y = (r.faceTopNorm * bmp.height).toInt().coerceIn(0, (bmp.height - 2).coerceAtLeast(0))
                                                val w = ((r.faceRightNorm - r.faceLeftNorm) * bmp.width).toInt().coerceIn(2, (bmp.width - x).coerceAtLeast(2))
                                                val h = ((r.faceBottomNorm - r.faceTopNorm) * bmp.height).toInt().coerceIn(2, (bmp.height - y).coerceAtLeast(2))
                                                val cropped = Bitmap.createBitmap(bmp, x, y, w, h)
                                                bmp.recycle()
                                                cropped
                                            }.getOrNull()
                                        }
                                    }
                                    Surface(
                                        color = if (selected) SpectrumAccentContainer else Color(0xFF222228),
                                        shape = RoundedCornerShape(14.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) SpectrumBlue else Color(0xFF34343C)),
                                        modifier = Modifier.clickable {
                                            selectedPeopleCluster = if (selected) null else cluster.clusterKey
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF2C2C34)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                val tb = clusterThumb
                                                if (tb != null) {
                                                    Image(
                                                        bitmap = tb.asImageBitmap(),
                                                        contentDescription = cluster.label,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(painterResource(R.drawable.ic_lr_mask_people), null, tint = Color(0xFF8CC8FF), modifier = Modifier.size(16.dp))
                                                }
                                            }
                                            Text(
                                                text = "${cluster.label} (${cluster.count})",
                                                color = Color.White,
                                                fontSize = 11.5.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isTrashCollection) {
                        Surface(
                            color = Color(0xFF1E1718),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, Color(0xFF3E292B)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Recently Deleted • Auto-emptied after 60 days",
                                    color = Color(0xFFD6B8BA),
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (visibleGridItems.isNotEmpty()) {
                                    TextButton(onClick = {
                                        restoreFromTrashIds(trashEntries.map { it.id })
                                    }) {
                                        Text("Restore All", color = Color(0xFF8CC8FF), fontSize = 12.sp)
                                    }
                                    TextButton(onClick = {
                                        val assets = visibleGridItems.filter { it.virtualCopy == null }.map { it.asset }.distinctBy { it.uriString }
                                        val copies = visibleGridItems.mapNotNull { it.virtualCopy }.distinctBy { it.id }
                                        pendingDeleteForcePermanent = true
                                        pendingDeleteTargets = assets to copies
                                    }) {
                                        Text("Empty", color = Color(0xFFFF6E6E), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    // Multi-Select Contextual Batch Toolbar
                    if (isMultiSelectMode) {
                        val selectedItems = visibleGridItems.filter { it.itemKey in selectedItemKeys }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SpectrumAccentContainer)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${selectedItemKeys.size} sel",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = {
                                    selectedItems.map { it.asset.uriString }.distinct().forEach { u ->
                                        val (curRating, _) = docStore.loadAssetMeta(u)
                                        docStore.saveAssetMeta(u, rating = curRating, flagName = "PICK")
                                    }
                                    metaVersion++
                                    isMultiSelectMode = false
                                    selectedItemKeys = emptySet()
                                }) { Text("Pick", color = Color(0xFF4CD964), fontSize = 12.sp) }

                                TextButton(onClick = {
                                    selectedItems.map { it.asset.uriString }.distinct().forEach { u ->
                                        val (_, curFlag) = docStore.loadAssetMeta(u)
                                        docStore.saveAssetMeta(u, rating = 5, flagName = curFlag)
                                    }
                                    metaVersion++
                                    isMultiSelectMode = false
                                    selectedItemKeys = emptySet()
                                }) { Text("5★", color = Color(0xFFFFB300), fontSize = 12.sp) }

                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        pendingBatchExportItems = selectedItems
                                        showLibraryBatchExportConfig = true
                                    }
                                ) { Text("Export", color = Color(0xFF4CD964), fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }

                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        val uris = selectedItems.map { it.asset.uri }.distinct()
                                        if (uris.size == 1) {
                                            com.cleanlr.export.MediaStoreWriter.launchShare(context, uris.first())
                                        } else if (uris.size > 1) {
                                            com.cleanlr.export.MediaStoreWriter.launchShareMultiple(context, uris)
                                        }
                                        isMultiSelectMode = false
                                        selectedItemKeys = emptySet()
                                    }
                                ) { Text("Share", color = Color(0xFF8CC8FF), fontSize = 12.sp) }

                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        val picked = selectedItems.map { it.asset }.distinctBy { it.uriString }
                                        isMultiSelectMode = false
                                        selectedItemKeys = emptySet()
                                        onOpenReelsComposer(picked)
                                    }
                                ) { Text("Reel", color = Color(0xFF4CD964), fontSize = 12.sp) }

                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        pendingMoveUris = selectedItems.map { it.asset.uriString }.distinct()
                                    }
                                ) { Text("Album", color = Color(0xFF8CC8FF), fontSize = 12.sp) }

                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        createVirtualCopiesForItems(selectedItems)
                                        isMultiSelectMode = false
                                        selectedItemKeys = emptySet()
                                    }
                                ) { Text("V.Copy", color = Color(0xFFE3E3E3), fontSize = 12.sp) }

                                if (isTrashCollection) {
                                    TextButton(
                                        enabled = selectedItems.isNotEmpty(),
                                        onClick = {
                                            val ids = selectedItems.mapNotNull { it.trashEntry?.id }
                                            restoreFromTrashIds(ids)
                                        }
                                    ) { Text("Restore", color = Color(0xFF8CC8FF), fontSize = 12.sp) }
                                }
                                TextButton(
                                    enabled = selectedItems.isNotEmpty(),
                                    onClick = {
                                        val assets = selectedItems.filter { it.virtualCopy == null }.map { it.asset }.distinctBy { it.uriString }
                                        val copies = selectedItems.mapNotNull { it.virtualCopy }.distinctBy { it.id }
                                        pendingDeleteForcePermanent = isTrashCollection
                                        pendingDeleteTargets = assets to copies
                                    }
                                ) { Text(if (isTrashCollection) "Purge" else "Delete", color = Color(0xFFFF6E6E), fontSize = 12.sp) }

                                TextButton(onClick = {
                                    selectedItemKeys = if (selectedItemKeys.size == visibleGridItems.size) emptySet()
                                    else visibleGridItems.map { it.itemKey }.toSet()
                                }) { Text("All", color = SpectrumBlue, fontSize = 12.sp) }

                                TextButton(onClick = {
                                    isMultiSelectMode = false
                                    selectedItemKeys = emptySet()
                                }) { Text("Done", color = Color.White, fontSize = 12.sp) }
                            }
                        }
                    }

                    // Photo Grid Area
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            !hasPhotoAccess -> EmptyLibrary(
                                title = "See photos on this device",
                                message = "Allow photo access to show your StudioRAW library.",
                                action = "Allow access",
                                onAction = { permissionLauncher.launch(imagePermission) }
                            )
                            isScanning -> EmptyLibrary(
                                title = "Loading photos",
                                message = "Your photos will appear here shortly.",
                                action = null,
                                onAction = {}
                            )
                            visibleGridItems.isEmpty() -> EmptyLibrary(
                                title = "No photos found",
                                message = if (activeAlbum != null) "This album is empty. Long-press any photo or select photos to move here."
                                else "Add a photo from your device to start editing.",
                                action = if (activeAlbum != null) "View All Photos" else "Add photos",
                                onAction = {
                                    if (activeAlbum != null) {
                                        selectedAlbumId = null
                                        collection = "Imports"
                                    } else {
                                        importLauncher.launch("image/*")
                                    }
                                }
                            )
                            else -> {
                                val isGallery = workspace == LightroomWorkspace.GALLERY
                                val baseCols = if (isGallery) 4 else if (isJustifiedGrid) 2 else 3
                                val columnCount = (pinchColumnOverride ?: baseCols).coerceIn(2, 5)
                                var cumulativeZoom by remember { mutableFloatStateOf(1f) }

                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columnCount),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(columnCount) {
                                            detectTransformGestures { _, _, zoom, _ ->
                                                cumulativeZoom *= zoom
                                                if (cumulativeZoom > 1.25f) {
                                                    pinchColumnOverride = (columnCount - 1).coerceIn(2, 5)
                                                    cumulativeZoom = 1f
                                                } else if (cumulativeZoom < 0.78f) {
                                                    pinchColumnOverride = (columnCount + 1).coerceIn(2, 5)
                                                    cumulativeZoom = 1f
                                                }
                                            }
                                        },
                                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 80.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    if (isGridSegmented && visibleGridItems.isNotEmpty()) {
                                        item(span = { GridItemSpan(columnCount) }) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val dateLabel = SimpleDateFormat("MMMM d, yyyy", Locale.US).format(Date())
                                                Text(
                                                    text = dateLabel,
                                                    color = Color(0xFFE3E3E3),
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Normal
                                                )
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "${visibleGridItems.size}",
                                                        color = Color(0xFFE3E3E3),
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Normal
                                                    )
                                                    Icon(
                                                        painter = painterResource(R.drawable.ic_lr_chevron_down),
                                                        contentDescription = null,
                                                        tint = Color(0xFFE3E3E3),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    itemsIndexed(
                                        items = visibleGridItems,
                                        key = { _, item -> item.itemKey },
                                        span = { index, _ ->
                                            if (!isGallery && isJustifiedGrid && index % 7 == 2) GridItemSpan(2) else GridItemSpan(1)
                                        }
                                    ) { index, item ->
                                        val isTileSelected = selectedItemKeys.contains(item.itemKey)
                                        LibraryPhotoTile(
                                            photo = item.asset,
                                            virtualCopy = item.virtualCopy,
                                            wide = !isGallery && isJustifiedGrid && index % 7 == 2 && columnCount <= 3,
                                            compact = isGallery || columnCount >= 4,
                                            isSelectionMode = isMultiSelectMode,
                                            isSelected = isTileSelected,
                                            onClick = {
                                                if (isMultiSelectMode) {
                                                    selectedItemKeys = if (isTileSelected) {
                                                        selectedItemKeys - item.itemKey
                                                    } else {
                                                        selectedItemKeys + item.itemKey
                                                    }
                                                } else if (isTrashCollection) {
                                                    actionSheetItem = item
                                                } else {
                                                    openGridItem(item)
                                                }
                                            },
                                            onLongClick = {
                                                if (!isMultiSelectMode) {
                                                    actionSheetItem = item
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // Lightroom Tab Dual-Pill Blue FAB (Add Photo | Camera)
                        if (workspace == LightroomWorkspace.LIGHTROOM) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 18.dp, bottom = 18.dp),
                                shape = RoundedCornerShape(28.dp),
                                color = spectrum_400_blue,
                                shadowElevation = 6.dp
                            ) {
                                Row(
                                    modifier = Modifier.height(52.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { importLauncher.launch("image/*") },
                                        modifier = Modifier.padding(start = 4.dp)
                                    ) {
                                        Icon(painter = painterResource(R.drawable.ic_lr_import_add), contentDescription = "Add photos", tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                    Box(
                                        Modifier
                                            .width(1.dp)
                                            .height(26.dp)
                                            .background(Color(0xFF6AA9F2))
                                    )
                                    IconButton(
                                        onClick = { onOpenCamera() },
                                        modifier = Modifier.padding(end = 4.dp)
                                    ) {
                                        Icon(painter = painterResource(R.drawable.ic_lr_camera_pro), contentDescription = "Camera", tint = Color.White, modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // View Options Bottom Sheet
    if (showViewOptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showViewOptionsSheet = false },
            containerColor = LrSheetBg,
            contentColor = Color.White,
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            dragHandle = { SpectrumSheetDragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    text = "BATCH & ORGANIZE",
                    color = Color(0xFF888888),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            isMultiSelectMode = !isMultiSelectMode
                            selectedItemKeys = emptySet()
                            showViewOptionsSheet = false
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_select_all), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(if (isMultiSelectMode) "Exit select mode" else "Select", color = Color.White, fontSize = 15.sp)
                }
                if (workspace != LightroomWorkspace.GALLERY) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showViewOptionsSheet = false
                                showCreateAlbumDialog = true
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_add_to_album), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(16.dp))
                        Text("Create Album", color = Color.White, fontSize = 15.sp)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showViewOptionsSheet = false
                                showCreateFolderDialog = true
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_lr_folder), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(16.dp))
                        Text("Create Folder", color = Color.White, fontSize = 15.sp)
                    }
                }

                HorizontalDivider(color = SpectrumBorder, modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    text = "VIEW OPTIONS",
                    color = SpectrumTextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isJustifiedGrid = false; showViewOptionsSheet = false }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_grid_level_overlay), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Square grid", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    if (!isJustifiedGrid) {
                        Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = "Active", tint = SpectrumBlue, modifier = Modifier.size(18.dp))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isJustifiedGrid = true; showViewOptionsSheet = false }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_grid_segmentation), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Justified grid", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    if (isJustifiedGrid) {
                        Icon(painter = painterResource(R.drawable.ic_lr_select_checkmark), contentDescription = "Active", tint = SpectrumBlue, modifier = Modifier.size(18.dp))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_grid_segmentation), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Grid segmentation", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    SpectrumSwitch(
                        checked = isGridSegmented,
                        onCheckedChange = { isGridSegmented = it }
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            segmentBy = if (segmentBy == "Date") "Device" else "Date"
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_grid_segmentation), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Segment by", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(segmentBy, color = Color(0xFF999999), fontSize = 14.sp)
                    Icon(painter = painterResource(R.drawable.ic_lr_variation_next), contentDescription = null, tint = Color(0xFF999999), modifier = Modifier.size(16.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showViewOptionsSheet = false
                            if (visibleGridItems.isNotEmpty()) showSlideshow = true
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_slideshow), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Slideshow", color = Color.White, fontSize = 15.sp)
                }

                HorizontalDivider(color = SpectrumBorder, modifier = Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showViewOptionsSheet = false
                            importLauncher.launch("image/*")
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_import_add), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Add photos", color = SpectrumBlue, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showViewOptionsSheet = false
                            onOpenReelsComposer(photos.take(5))
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_slideshow), contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Create Reel (9:16)", color = Color(0xFF4CD964), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showViewOptionsSheet = false
                            onOpenPtpImport()
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painter = painterResource(R.drawable.ic_lr_import_add), contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Import from USB Camera (PTP)", color = Color(0xFFFFB300), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }

    // Long-Press Photo Contextual Action Sheet
    actionSheetItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { actionSheetItem = null },
            containerColor = LrSheetBg,
            contentColor = Color.White,
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            dragHandle = { SpectrumSheetDragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.virtualCopy?.let { "${item.asset.fileName} (${it.copyName})" } ?: item.asset.fileName,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (item.trashEntry != null) {
                    Text(
                        text = "${item.trashEntry.daysRemaining()} days remaining in Recently Deleted",
                        color = Color(0xFFD0A0A4),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_undo,
                        label = "Restore to Library",
                        tint = Color(0xFF8CC8FF),
                        onClick = {
                            actionSheetItem = null
                            restoreFromTrashIds(listOf(item.trashEntry.id))
                        }
                    )
                    HorizontalDivider(color = Color(0xFF333338), modifier = Modifier.padding(vertical = 4.dp))
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_mask_delete,
                        label = "Permanent Delete from Device",
                        tint = Color(0xFFFF6E6E),
                        onClick = {
                            actionSheetItem = null
                            pendingDeleteForcePermanent = true
                            pendingDeleteTargets = if (item.virtualCopy != null) {
                                emptyList<MediaAsset>() to listOf(item.virtualCopy)
                            } else {
                                listOf(item.asset) to emptyList()
                            }
                        }
                    )
                } else {
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_edit_sliders,
                        label = "Open in Editor",
                        onClick = {
                            actionSheetItem = null
                            openGridItem(item)
                        }
                    )
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_copy_settings,
                        label = "Create Virtual Copy",
                        onClick = {
                            actionSheetItem = null
                            createVirtualCopiesForItems(listOf(item))
                        }
                    )
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_move_to_album,
                        label = "Move to Album",
                        onClick = {
                            actionSheetItem = null
                            pendingMoveUris = listOf(item.asset.uriString)
                        }
                    )
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_select_all,
                        label = "Select Multiple",
                        onClick = {
                            actionSheetItem = null
                            isMultiSelectMode = true
                            selectedItemKeys = setOf(item.itemKey)
                        }
                    )
                    HorizontalDivider(color = Color(0xFF333338), modifier = Modifier.padding(vertical = 4.dp))
                    PhotoActionRow(
                        iconRes = R.drawable.ic_lr_mask_delete,
                        label = if (item.virtualCopy != null) "Move Virtual Copy to Trash" else "Move to Trash (60 days)",
                        tint = Color(0xFFFF6E6E),
                        onClick = {
                            actionSheetItem = null
                            pendingDeleteForcePermanent = false
                            pendingDeleteTargets = if (item.virtualCopy != null) {
                                emptyList<MediaAsset>() to listOf(item.virtualCopy)
                            } else {
                                listOf(item.asset) to emptyList()
                            }
                        }
                    )
                }
            }
        }
    }

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            onConfirm = { name ->
                docStore.createFolder(name)
                catalogVersion++
                libraryStatusBanner = "Created folder '$name'"
            },
            onDismiss = { showCreateFolderDialog = false }
        )
    }

    if (showCreateAlbumDialog) {
        CreateAlbumDialog(
            folders = folders,
            onConfirm = { name, folderId ->
                val created = docStore.createAlbum(name, folderId)
                selectedAlbumId = created.id
                catalogVersion++
                libraryStatusBanner = "Created album '$name'"
            },
            onDismiss = { showCreateAlbumDialog = false }
        )
    }

    pendingMoveUris?.let { uris ->
        MoveToAlbumDialog(
            albums = albums,
            folders = folders,
            selectedCount = uris.size,
            onMoveToAlbum = { targetAlbumId ->
                docStore.movePhotosToAlbum(targetAlbumId, uris, sourceAlbumId = selectedAlbumId)
                catalogVersion++
                isMultiSelectMode = false
                selectedItemKeys = emptySet()
                val albumName = albums.firstOrNull { it.id == targetAlbumId }?.name ?: "Album"
                libraryStatusBanner = "Moved ${uris.size} ${if (uris.size == 1) "photo" else "photos"} to $albumName"
            },
            onCreateAndMove = { newName, folderId ->
                val created = docStore.createAlbum(newName, folderId)
                docStore.movePhotosToAlbum(created.id, uris, sourceAlbumId = selectedAlbumId)
                catalogVersion++
                isMultiSelectMode = false
                selectedItemKeys = emptySet()
                libraryStatusBanner = "Moved ${uris.size} ${if (uris.size == 1) "photo" else "photos"} to '$newName'"
            },
            onDismiss = { pendingMoveUris = null }
        )
    }

    pendingDeleteTargets?.let { (assetsToDelete, copiesToDelete) ->
        ConfirmPermanentDeleteDialog(
            devicePhotoCount = assetsToDelete.size,
            virtualCopyCount = copiesToDelete.size,
            inTrashView = pendingDeleteForcePermanent,
            onMoveToTrash = { moveTargetsToTrash(assetsToDelete, copiesToDelete) },
            onConfirm = { executePermanentDelete(assetsToDelete, copiesToDelete) },
            onDismiss = {
                pendingDeleteTargets = null
                pendingDeleteForcePermanent = false
            }
        )
    }

    activeDrawerDialogTopic?.let { topic ->
        LibraryDrawerDetailDialog(
            topic = topic,
            photoCount = photos.size,
            onOpenSamplePhoto = {
                activeDrawerDialogTopic = null
                photos.firstOrNull()?.let {
                    docStore.setActiveCopyRecipeKey(LocalDocumentStore.recipeKeyForUri(it.uriString), null)
                    onPhotoSelected(it.uri)
                }
            },
            onDismiss = { activeDrawerDialogTopic = null }
        )
    }

    if (showSlideshow && visibleGridItems.isNotEmpty()) {
        LibrarySlideshowDialog(
            photos = visibleGridItems.map { it.asset }.distinctBy { it.uriString },
            onClose = { showSlideshow = false }
        )
    }

    smartCullSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { smartCullSummary = null },
            containerColor = Color(0xFF1E1E22),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFDCDCE2),
            title = {
                Text(
                    text = "Smart Auto-Cull Complete",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Analyzed ${summary.scanned} photos on-device for sharpness & exposure.",
                        fontSize = 12.5.sp,
                        color = Color(0xFFB4B4BC)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Pick (Flagged)", color = Color(0xFF4CD964), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("${summary.pickCount}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Review", color = SpectrumBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("${summary.reviewCount}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Reject (${summary.rejectBlurryCount} Blurry, ${summary.rejectExposureCount} Exposure)",
                            color = Color(0xFFFF6E6E),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("${summary.rejectCount}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                if (summary.pickCount > 0) {
                    TextButton(
                        onClick = {
                            filterMode = "Picked"
                            smartCullSummary = null
                        }
                    ) {
                        Text("View Picked (${summary.pickCount})", color = SpectrumBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { smartCullSummary = null }) {
                    Text("Done", color = Color(0xFFCCCCCC))
                }
            }
        )
    }

    if (showLibraryBatchExportConfig && pendingBatchExportItems.isNotEmpty()) {
        com.cleanlr.ui.export.ExportConfigBottomSheet(
            onDismiss = {
                showLibraryBatchExportConfig = false
                pendingBatchExportItems = emptyList()
            },
            onExportConfirmed = { config ->
                val items = pendingBatchExportItems.mapIndexed { idx, item ->
                    val uriKey = LocalDocumentStore.recipeKeyForUri(item.asset.uriString)
                    val recipeForItem = item.virtualCopy?.let { docStore.loadRecipeDirect(it.recipeKey) }
                        ?: docStore.loadRecipe(uriKey)
                        ?: com.cleanlr.model.EditRecipe()
                    com.cleanlr.export.BatchExportItem(
                        id = "lib_batch_${System.currentTimeMillis()}_$idx",
                        sourceUriString = item.asset.uriString,
                        recipe = recipeForItem,
                        config = config
                    )
                }
                showLibraryBatchExportConfig = false
                pendingBatchExportItems = emptyList()
                isMultiSelectMode = false
                selectedItemKeys = emptySet()
                val processor = com.cleanlr.export.DefaultBatchItemProcessor(context)
                activeLibraryBatchId = com.cleanlr.export.BatchExportManager.instance.startBatch(
                    items = items,
                    processor = processor,
                    scope = coroutineScope
                )
            }
        )
    }

    activeLibraryBatchId?.let { batchId ->
        activeLibraryBatchProgress?.let { progress ->
            com.cleanlr.ui.export.BatchExportProgressDialog(
                progress = progress,
                onCancel = { com.cleanlr.export.BatchExportManager.instance.cancelBatch(batchId) },
                onDismiss = {
                    activeLibraryBatchId = null
                    libraryStatusBanner = if (progress.isCancelled) "Batch export cancelled"
                    else "Exported ${progress.completedCount} of ${progress.totalCount} photos to Pictures/StudioRAW"
                },
                onShareCompleted = { exportedUris ->
                    val parsed = exportedUris.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
                    if (parsed.size == 1) {
                        com.cleanlr.export.MediaStoreWriter.launchShare(context, parsed.first())
                    } else if (parsed.size > 1) {
                        com.cleanlr.export.MediaStoreWriter.launchShareMultiple(context, parsed)
                    }
                }
            )
        }
    }
}

@Composable
private fun PhotoActionRow(
    iconRes: Int,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(text = label, color = tint, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
    }
}

private fun analyzePhotoForSmartSearch(
    context: Context,
    asset: MediaAsset,
    docStore: LocalDocumentStore,
    sampleThumbnail: Boolean
): PhotoSearchTags {
    val tags = linkedSetOf<String>()
    val textParts = mutableListOf(asset.fileName)
    val lowerName = asset.fileName.lowercase(Locale.US)

    if (listOf("portrait", "selfie", "person", "face", "people", "family", "wedding").any { lowerName.contains(it) }) tags.add("People")
    if (listOf("food", "meal", "dish", "cafe", "coffee", "cake", "pizza", "dinner", "lunch", "brunch").any { lowerName.contains(it) }) tags.add("Food")
    if (listOf("nature", "tree", "forest", "mountain", "park", "flower", "leaf", "garden", "lake", "river", "trail").any { lowerName.contains(it) }) tags.add("Nature")
    if (listOf("sky", "cloud", "sunset", "sunrise", "horizon", "night", "stars").any { lowerName.contains(it) }) tags.add("Sky")
    if (listOf("dog", "cat", "pet", "bird", "animal", "wildlife", "zoo", "horse").any { lowerName.contains(it) }) tags.add("Animals")
    if (asset.isRaw || lowerName.contains("lr_cap") || lowerName.contains("dsc") || lowerName.contains("img_") || lowerName.contains("pxl_")) {
        tags.add("Cameras")
    }

    // EXIF analysis
    runCatching {
        context.contentResolver.openInputStream(asset.uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val make = exif.getAttribute(ExifInterface.TAG_MAKE).orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL).orEmpty()
            if (make.isNotBlank() || model.isNotBlank()) {
                tags.add("Cameras")
                textParts.add("$make $model".trim())
            }
            val lensMake = exif.getAttribute(ExifInterface.TAG_LENS_MAKE).orEmpty()
            val lensModel = exif.getAttribute(ExifInterface.TAG_LENS_MODEL).orEmpty()
            val focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH).orEmpty()
            if (lensModel.isNotBlank() || lensMake.isNotBlank() || focal.isNotBlank()) {
                tags.add("Lenses")
                textParts.add("$lensMake $lensModel $focal".trim())
            }
            val lat = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)
            val lon = exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE)
            if (!lat.isNullOrBlank() && !lon.isNullOrBlank()) {
                tags.add("Locations")
            }
            val desc = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION).orEmpty()
            val comment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT).orEmpty()
            val xmp = exif.getAttribute(ExifInterface.TAG_XMP).orEmpty()
            if (xmp.contains("PersonInImage", ignoreCase = true)) tags.add("People")
            val metaText = "$desc $comment $xmp".lowercase(Locale.US)
            if (desc.isNotBlank() && !desc.startsWith("CLEANLR_RECIPE:")) textParts.add(desc)
            if (metaText.contains("food") || metaText.contains("meal")) tags.add("Food")
            if (metaText.contains("sky") || metaText.contains("sunset")) tags.add("Sky")
            if (metaText.contains("nature") || metaText.contains("forest")) tags.add("Nature")
            if (metaText.contains("animal") || metaText.contains("dog") || metaText.contains("cat")) tags.add("Animals")
            if (metaText.contains("portrait") || metaText.contains("person")) tags.add("People")
        }
    }

    // Recipe mask heuristics
    val baseKey = LocalDocumentStore.recipeKeyForUri(asset.uriString)
    docStore.loadRecipeDirect(baseKey)?.let { recipe ->
        if (recipe.optics.lensModel.isNotBlank() && recipe.optics.lensModel != "Default Lens Profile") {
            tags.add("Lenses")
            textParts.add(recipe.optics.lensModel)
        }
        recipe.masks.forEach { layer ->
            layer.subMasks.forEach { sub ->
                if (sub.javaClass.simpleName == "SelectPeople" || sub is SubMask.AISubject) tags.add("People")
                if (sub is SubMask.AISky) tags.add("Sky")
            }
        }
    }

    var detectedFaceCount = 0
    var primaryFaceRegion: com.cleanlr.ai.AiVisionPipeline.DetectedPersonRegion? = null
    var personClusterKey: String? = null

    // Offline FaceDetector + lightweight thumbnail color & spatial heuristics
    if (sampleThumbnail) {
        runCatching {
            val tiny = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(asset.uri, Size(160, 160), null)
            } else {
                null
            }
            if (tiny != null) {
                val faces = com.cleanlr.ai.AiVisionPipeline.detectPersonRegions(tiny)
                if (faces.isNotEmpty()) {
                    tags.add("People")
                    detectedFaceCount = faces.size
                    val primary = faces.first()
                    primaryFaceRegion = primary
                    val fx0 = (primary.faceLeftNorm * tiny.width).toInt().coerceIn(0, tiny.width - 1)
                    val fy0 = (primary.faceTopNorm * tiny.height).toInt().coerceIn(0, tiny.height - 1)
                    val fx1 = (primary.faceRightNorm * tiny.width).toInt().coerceIn(fx0, tiny.width - 1)
                    val fy1 = (primary.faceBottomNorm * tiny.height).toInt().coerceIn(fy0, tiny.height - 1)
                    var sumR = 0L; var sumG = 0L; var sumB = 0L; var n = 0
                    for (yy in fy0..fy1 step 2) {
                        for (xx in fx0..fx1 step 2) {
                            val pxColor = tiny.getPixel(xx, yy)
                            sumR += (pxColor shr 16) and 0xFF
                            sumG += (pxColor shr 8) and 0xFF
                            sumB += pxColor and 0xFF
                            n++
                        }
                    }
                    val avgLuma = if (n > 0) ((sumR + sumG + sumB) / (3f * n * 255f)) else 0.5f
                    val avgWarm = if (n > 0) ((sumR - sumB) / (n * 255f)) else 0.1f
                    val lumaBucket = (avgLuma * 3f).toInt().coerceIn(0, 2)
                    val warmBucket = if (avgWarm > 0.12f) "w" else "c"
                    personClusterKey = "face_${lumaBucket}_$warmBucket"
                }

                val (vec, semanticTags) = com.cleanlr.ai.SemanticSearchEngine.extractPerceptualDescriptor(
                    bitmap = tiny,
                    fileName = asset.fileName,
                    isRaw = asset.isRaw,
                    isVideo = asset.mimeType.startsWith("video/", ignoreCase = true)
                )
                tags.addAll(semanticTags)

                val tw = tiny.width
                val th = tiny.height
                val px = IntArray(tw * th)
                tiny.getPixels(px, 0, tw, 0, 0, tw, th)
                tiny.recycle()

                var topSkyPx = 0
                var topTotal = 0
                var greenNaturePx = 0
                var warmFoodPx = 0
                var skinPx = 0
                var earthAnimalPx = 0

                for (y in 0 until th) {
                    for (x in 0 until tw) {
                        val c = px[y * tw + x]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        if (y < th / 3) {
                            topTotal++
                            if ((b > g + 8 && b > r + 15) || (r > 180 && g > 120 && b < 140)) topSkyPx++
                        }
                        if (g > r + 10 && g > b + 12 && g > 50) greenNaturePx++
                        if (y in (th / 5)..(th * 4 / 5) && x in (tw / 5)..(tw * 4 / 5)) {
                            if (r > 130 && g in 50..185 && b < 110 && (r - b) > 45) warmFoodPx++
                            if (r > 95 && g > 45 && b > 25 && r > g && g > b && (r - g) in 12..85) skinPx++
                            if (r in 70..170 && g in 50..140 && b in 30..105 && abs(r - g) < 40) earthAnimalPx++
                        }
                    }
                }
                val totalPx = (tw * th).coerceAtLeast(1)
                val centerPx = ((tw * 3 / 5) * (th * 3 / 5)).coerceAtLeast(1)
                if (topTotal > 0 && topSkyPx.toFloat() / topTotal > 0.30f) tags.add("Sky")
                if (greenNaturePx.toFloat() / totalPx > 0.22f) tags.add("Nature")
                if (warmFoodPx.toFloat() / centerPx > 0.24f) tags.add("Food")
                if (detectedFaceCount == 0 && skinPx.toFloat() / centerPx > 0.24f) tags.add("People")
                if (earthAnimalPx.toFloat() / centerPx > 0.34f && warmFoodPx.toFloat() / centerPx < 0.2f) tags.add("Animals")

                docStore.upsertSearchIndex(
                    assetKey = baseKey,
                    fileName = asset.fileName,
                    tagsSummary = tags.joinToString(", "),
                    exifSummary = textParts.joinToString(" "),
                    albumNames = "",
                    modelId = "perceptual_tags_v1",
                    vector = vec
                )
            }
        }
    }

    textParts.addAll(tags)
    return PhotoSearchTags(
        smartCategories = tags,
        searchableText = textParts.joinToString(" "),
        faceCount = detectedFaceCount,
        primaryFaceRegion = primaryFaceRegion,
        personClusterKey = personClusterKey
    )
}

/**
 * Slide-out Navigation Drawer content
 */
@Composable
private fun LibraryNavigationDrawerContent(
    onCloseDrawer: () -> Unit,
    onSelectTopic: (String) -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LrSheetBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF333333))
                    .border(1.5.dp, Color(0xFF555555), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lr_mask_people),
                    contentDescription = "User Avatar",
                    tint = Color(0xFFB0B0B0),
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = "StudioRAW",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Local Library • Device Storage",
                    color = Color(0xFF9E9E9E),
                    fontSize = 12.sp
                )
            }
        }

        HorizontalDivider(color = Color(0xFF2C2C2C))

        DrawerItem(painter = painterResource(R.drawable.ic_lr_mask_people), label = "Account", onClick = { onSelectTopic("Account") })
        DrawerItem(
            painter = painterResource(R.drawable.ic_lr_star_filled),
            label = "Premium Features",
            tint = SpectrumBlue,
            labelColor = SpectrumBlue,
            onClick = { onSelectTopic("Premium Features") }
        )
        DrawerItem(painter = painterResource(R.drawable.ic_lr_ai_edit_status), label = "Early access", onClick = { onSelectTopic("Early access") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_edit_sliders), label = "Preferences", onClick = { onSelectTopic("Preferences") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_quick_actions), label = "What's New", onClick = { onSelectTopic("What's New") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_mobile_badge), label = "About StudioRAW", onClick = { onSelectTopic("About StudioRAW") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_device_tab), label = "Local storage", onClick = { onSelectTopic("Local storage") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_context_help), label = "Help & Support", onClick = { onSelectTopic("Help & Support") })
        DrawerItem(painter = painterResource(R.drawable.ic_lr_star_filled), tint = Color(0xFFFFB300), label = "Rate StudioRAW", onClick = { onSelectTopic("Rate StudioRAW") })

        HorizontalDivider(color = Color(0xFF2C2C2C), modifier = Modifier.padding(vertical = 8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painter = painterResource(R.drawable.ic_lr_social_facebook), contentDescription = "Facebook", tint = Color(0xFF888888), modifier = Modifier.size(20.dp))
            Icon(painter = painterResource(R.drawable.ic_lr_social_instagram), contentDescription = "Instagram", tint = Color(0xFF888888), modifier = Modifier.size(20.dp))
            Icon(painter = painterResource(R.drawable.ic_lr_social_x), contentDescription = "X", tint = Color(0xFF888888), modifier = Modifier.size(18.dp))
        }

        Text(
            text = "StudioRAW v1.5.0",
            color = Color(0xFF666666),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun DrawerItem(
    painter: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    tint: Color = Color(0xFFCCCCCC),
    labelColor: Color = Color.White,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painter,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = label,
            color = labelColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun EmptyLibrary(
    title: String,
    message: String,
    action: String?,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Color(0xFFAAAAAA), fontSize = 13.sp)
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryPhotoTile(
    photo: MediaAsset,
    virtualCopy: VirtualCopyRecord? = null,
    wide: Boolean,
    compact: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = photo.uriString) {
        value = withContext(Dispatchers.IO) {
            runCatching { loadPhotoThumbnail(context, photo.uri) }.getOrNull()
        }
    }
    val aspectRatio = if (compact) 1.0f else if (wide) 1.65f else 0.92f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0xFF282828))
            .then(
                when {
                    isSelected -> Modifier.border(2.5.dp, SpectrumBlue, RoundedCornerShape(2.dp))
                    virtualCopy != null -> Modifier.border(1.dp, Color(0x881686FF), RoundedCornerShape(2.dp))
                    else -> Modifier
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = photo.fileName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) SpectrumBlue else Color(0x88000000))
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lr_select_checkmark),
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        if (virtualCopy != null) {
            Text(
                text = "VC • ${virtualCopy.copyName}",
                color = Color.White,
                fontSize = if (compact) 8.sp else 9.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(if (isSelectionMode) Alignment.BottomEnd else Alignment.TopStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xCC1686FF))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
        if (photo.isRaw) {
            Text(
                "RAW",
                color = Color.White,
                fontSize = if (compact) 8.sp else 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        } else if (photo.isVideo) {
            val secs = ((photo.durationMs / 1000L).coerceAtLeast(0L)).toInt()
            Text(
                text = "▶ %d:%02d".format(secs / 60, secs % 60),
                color = Color.White,
                fontSize = if (compact) 8.sp else 9.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
        if (!compact) {
            Text(
                text = virtualCopy?.let { "${photo.fileName} (${it.copyName})" } ?: photo.fileName,
                color = Color.White,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0x66000000))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
}

internal suspend fun loadPhotoThumbnail(context: Context, uri: Uri, sizePx: Int = 640): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        return context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val sample = if (sizePx <= 200) 8 else 4
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun imageReadPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasImageReadPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun libraryNavigationColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = SpectrumBlue,
    selectedTextColor = SpectrumBlue,
    indicatorColor = Color.Transparent,
    unselectedIconColor = Color(0xFFB7B7B7),
    unselectedTextColor = Color(0xFFB7B7B7)
)
