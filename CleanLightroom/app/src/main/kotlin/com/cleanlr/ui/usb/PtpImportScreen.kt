package com.cleanlr.ui.usb

import com.cleanlr.ui.theme.*

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleanlr.R
import com.cleanlr.usb.PtpConnectedCamera
import com.cleanlr.usb.PtpImportManager
import com.cleanlr.usb.PtpRemoteObject
import kotlinx.coroutines.launch

/**
 * Clean-Room USB OTG / PTP Direct DSLR RAW & JPEG Selective Importer Screen.
 */
@Composable
fun PtpImportScreen(
    onBack: () -> Unit,
    onImportedToEditor: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var cameras by remember { mutableStateOf<List<PtpConnectedCamera>>(PtpImportManager.listConnectedCameras(context)) }
    var activeCamera by remember { mutableStateOf(cameras.firstOrNull()) }
    var remoteObjects by remember { mutableStateOf<List<PtpRemoteObject>>(emptyList()) }
    var selectedHandles by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var isScanning by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }

    fun refreshCamerasAndScan() {
        cameras = PtpImportManager.listConnectedCameras(context)
        val cam = activeCamera?.let { prev -> cameras.firstOrNull { it.device.deviceId == prev.device.deviceId } } ?: cameras.firstOrNull()
        activeCamera = cam
        if (cam != null && cam.hasPermission) {
            scope.launch {
                isScanning = true
                remoteObjects = PtpImportManager.scanObjects(context, cam.device)
                isScanning = false
            }
        } else {
            remoteObjects = emptyList()
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                refreshCamerasAndScan()
            }
        }
        val filter = IntentFilter().apply {
            addAction(PtpImportManager.ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        refreshCamerasAndScan()
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(Color(0xFF1A1A1A))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(painter = painterResource(R.drawable.ic_lr_back_chevron), contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Text(
                text = activeCamera?.displayName ?: "USB Camera Import (PTP)",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { refreshCamerasAndScan() }) {
                Icon(painter = painterResource(R.drawable.ic_lr_generative_refresh), contentDescription = "Rescan USB", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            if (selectedHandles.isNotEmpty() && activeCamera != null) {
                Button(
                    enabled = !isImporting,
                    onClick = {
                        val cam = activeCamera ?: return@Button
                        val picked = remoteObjects.filter { it.objectHandle in selectedHandles }
                        scope.launch {
                            isImporting = true
                            val uris = PtpImportManager.importSelectedObjects(context, cam.device, picked)
                            isImporting = false
                            selectedHandles = emptySet()
                            if (uris.isNotEmpty()) {
                                Toast.makeText(context, "Imported ${uris.size} camera file(s)", Toast.LENGTH_SHORT).show()
                                onImportedToEditor(uris.first())
                            } else {
                                Toast.makeText(context, "USB import returned no files", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                ) {
                    Text(if (isImporting) "Importing..." else "Import (${selectedHandles.size})", fontSize = 12.sp)
                }
            }
        }

        val cam = activeCamera
        when {
            cam == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                        Icon(painter = painterResource(R.drawable.ic_lr_camera_pro), contentDescription = null, tint = SpectrumBlue, modifier = Modifier.size(56.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("Connect a DSLR / Mirrorless Camera", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Plug in via USB-C OTG cable with Camera USB mode set to PTP/MTP. RAW (DNG, CR3, NEF, ARW) and JPEG photos appear here automatically.",
                            color = Color(0xFFB5B5B5),
                            fontSize = 13.sp
                        )
                    }
                }
            }
            !cam.hasPermission -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${cam.displayName} detected", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { PtpImportManager.requestPermission(context, cam.device) },
                            colors = ButtonDefaults.buttonColors(containerColor = spectrum_400_blue)
                        ) {
                            Text("Grant USB PTP Permission")
                        }
                    }
                }
            }
            isScanning -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = SpectrumBlue)
                }
            }
            remoteObjects.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No RAW or JPEG photos found on camera storage", color = Color(0xFFB5B5B5), fontSize = 14.sp)
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(remoteObjects, key = { it.objectHandle }) { item ->
                        val isSel = item.objectHandle in selectedHandles
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF242424))
                                .border(if (isSel) 2.5.dp else 0.dp, if (isSel) spectrum_400_blue else Color.Transparent, RoundedCornerShape(4.dp))
                                .clickable {
                                    selectedHandles = if (isSel) selectedHandles - item.objectHandle else selectedHandles + item.objectHandle
                                }
                        ) {
                            item.thumbnail?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = item.fileName,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            if (item.isRaw) {
                                Text(
                                    "RAW",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .background(Color(0xAA000000), RoundedCornerShape(3.dp))
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                            if (isSel) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_lr_select_checkmark),
                                    contentDescription = "Selected",
                                    tint = SpectrumBlue,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(4.dp)
                                        .size(20.dp)
                                )
                            }
                            Text(
                                text = item.fileName,
                                color = Color.White,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(Color(0x88000000))
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
