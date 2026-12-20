package com.cleanlr.usb

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.mtp.MtpConstants
import android.mtp.MtpDevice
import android.mtp.MtpObjectInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.cleanlr.catalog.MediaAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PtpRemoteObject(
    val objectHandle: Int,
    val fileName: String,
    val byteSize: Long,
    val isRaw: Boolean,
    val formatCode: Int,
    val thumbWidth: Int,
    val thumbHeight: Int,
    val dateCreatedMs: Long,
    val thumbnail: Bitmap?
)

data class PtpConnectedCamera(
    val device: UsbDevice,
    val displayName: String,
    val hasPermission: Boolean
)

/**
 * Clean-Room USB OTG / PTP Direct DSLR & Mirrorless Camera Importer.
 * Uses Android's standard UsbManager + MtpDevice without proprietary drivers.
 */
object PtpImportManager {

    const val ACTION_USB_PERMISSION = "com.cleanlr.USB_PTP_PERMISSION"

    fun listConnectedCameras(context: Context): List<PtpConnectedCamera> {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return usbManager.deviceList.values
            .filter { isCameraOrMtpDevice(it) }
            .map { dev ->
                val title = listOfNotNull(dev.manufacturerName, dev.productName)
                    .joinToString(" ")
                    .ifBlank { "USB Camera (${dev.vendorId}:${dev.productId})" }
                PtpConnectedCamera(
                    device = dev,
                    displayName = title,
                    hasPermission = usbManager.hasPermission(dev)
                )
            }
    }

    fun isCameraOrMtpDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == 6) return true
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == 6 && intf.interfaceSubclass == 1) return true
        }
        return false
    }

    fun requestPermission(context: Context, device: UsbDevice) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(context, 4102, Intent(ACTION_USB_PERMISSION), flags)
        usbManager.requestPermission(device, pi)
    }

    suspend fun scanObjects(
        context: Context,
        device: UsbDevice,
        maxItems: Int = 200
    ): List<PtpRemoteObject> = withContext(Dispatchers.IO) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return@withContext emptyList()
        if (!usbManager.hasPermission(device)) return@withContext emptyList()

        val conn: UsbDeviceConnection = usbManager.openDevice(device) ?: return@withContext emptyList()
        val mtp = MtpDevice(device)
        val out = mutableListOf<PtpRemoteObject>()
        try {
            if (!mtp.open(conn)) return@withContext emptyList()
            val storageIds = mtp.storageIds ?: return@withContext emptyList()
            for (sid in storageIds) {
                val handles = mtp.getObjectHandles(sid, 0, 0) ?: continue
                for (h in handles.reversed()) {
                    if (out.size >= maxItems) break
                    val info: MtpObjectInfo = mtp.getObjectInfo(h) ?: continue
                    val name = info.name ?: continue
                    val fmt = info.format
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val isSupportedImg = fmt == MtpConstants.FORMAT_EXIF_JPEG ||
                        fmt == MtpConstants.FORMAT_JFIF ||
                        fmt == MtpConstants.FORMAT_DNG ||
                        fmt == MtpConstants.FORMAT_TIFF ||
                        fmt == MtpConstants.FORMAT_TIFF_EP ||
                        MediaAsset.isRawFile(name) ||
                        ext in setOf("jpg", "jpeg", "png", "heif", "heic")
                    if (!isSupportedImg) continue

                    val thumbBytes = runCatching { mtp.getThumbnail(h) }.getOrNull()
                    val thumb = thumbBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    out.add(
                        PtpRemoteObject(
                            objectHandle = h,
                            fileName = name,
                            byteSize = info.compressedSizeLong.takeIf { it > 0L } ?: info.compressedSize.toLong(),
                            isRaw = MediaAsset.isRawFile(name),
                            formatCode = fmt,
                            thumbWidth = info.thumbPixWidth,
                            thumbHeight = info.thumbPixHeight,
                            dateCreatedMs = info.dateCreated,
                            thumbnail = thumb
                        )
                    )
                }
            }
        } finally {
            runCatching { mtp.close() }
        }
        out
    }

    suspend fun importSelectedObjects(
        context: Context,
        device: UsbDevice,
        objects: List<PtpRemoteObject>
    ): List<Uri> = withContext(Dispatchers.IO) {
        if (objects.isEmpty()) return@withContext emptyList()
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return@withContext emptyList()
        if (!usbManager.hasPermission(device)) return@withContext emptyList()

        val conn = usbManager.openDevice(device) ?: return@withContext emptyList()
        val mtp = MtpDevice(device)
        val imported = mutableListOf<Uri>()
        try {
            if (!mtp.open(conn)) return@withContext emptyList()
            val resolver = context.contentResolver
            for (obj in objects) {
                val temp = File(context.cacheDir, "ptp_${obj.objectHandle}_${obj.fileName}")
                val ok = mtp.importFile(obj.objectHandle, temp.absolutePath)
                if (!ok || !temp.exists()) {
                    temp.delete()
                    continue
                }
                val mime = if (obj.isRaw) "image/x-adobe-dng" else "image/jpeg"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, obj.fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CleanLightroom/PTP")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val outUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (outUri != null) {
                    resolver.openOutputStream(outUri)?.use { out ->
                        temp.inputStream().use { it.copyTo(out) }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(outUri, values, null, null)
                    }
                    imported.add(outUri)
                }
                temp.delete()
            }
        } finally {
            runCatching { mtp.close() }
        }
        imported
    }
}
