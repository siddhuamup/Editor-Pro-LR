package com.cleanlr.ui.editor.state

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/**
 * Generic bounded RAM + disk-spill undo stack backing [BitmapUndoDiskStack].
 */
internal class HybridDiskSpillStack<T>(
    private val spillDir: File,
    private val maxInMemory: Int = 2,
    private val maxTotal: Int = 5,
    private val writeItem: (T, File) -> Boolean,
    private val readItem: (File) -> T?
) {
    private sealed class Entry<out T> {
        data class InMemory<out T>(val value: T) : Entry<T>()
        data class OnDisk(val file: File) : Entry<Nothing>()
    }

    init {
        spillDir.mkdirs()
    }

    private val stack = ArrayDeque<Entry<T>>()
    private var nextFileSeq = 0L

    @Synchronized
    fun isEmpty(): Boolean = stack.isEmpty()

    @Synchronized
    fun isNotEmpty(): Boolean = stack.isNotEmpty()

    @Synchronized
    fun size(): Int = stack.size

    @Synchronized
    fun inMemoryCount(): Int = stack.count { it is Entry.InMemory }

    @Synchronized
    fun onDiskCount(): Int = stack.count { it is Entry.OnDisk }

    @Synchronized
    fun push(item: T) {
        // Evict oldest entry if at total capacity
        while (stack.size >= maxTotal) {
            when (val evicted = stack.removeFirst()) {
                is Entry.OnDisk -> evicted.file.delete()
                is Entry.InMemory -> { /* let GC reclaim */ }
            }
        }
        stack.addLast(Entry.InMemory(item))

        // Spill oldest in-memory entries to disk whenever RAM count exceeds maxInMemory
        var inMemCount = stack.count { it is Entry.InMemory }
        if (inMemCount > maxInMemory) {
            for (i in stack.indices) {
                if (inMemCount <= maxInMemory) break
                val entry = stack[i]
                if (entry is Entry.InMemory) {
                    val spilled = spillToDisk(entry.value)
                    if (spilled != null) {
                        stack[i] = Entry.OnDisk(spilled)
                        inMemCount--
                    }
                }
            }
        }
    }

    @Synchronized
    fun pop(): T? {
        if (stack.isEmpty()) return null
        return when (val entry = stack.removeLast()) {
            is Entry.InMemory -> entry.value
            is Entry.OnDisk -> {
                val decoded = try {
                    readItem(entry.file)
                } finally {
                    entry.file.delete()
                }
                decoded
            }
        }
    }

    @Synchronized
    fun clear() {
        for (entry in stack) {
            if (entry is Entry.OnDisk) {
                entry.file.delete()
            }
        }
        stack.clear()
        spillDir.listFiles()?.forEach { it.delete() }
    }

    private fun spillToDisk(item: T): File? {
        return try {
            if (!spillDir.exists()) spillDir.mkdirs()
            val outFile = File(spillDir, "undo_${System.currentTimeMillis()}_${nextFileSeq++}.png")
            if (writeItem(item, outFile)) outFile else {
                outFile.delete()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Memory-safe hybrid Bitmap Undo stack for generative / pixel-level edits.
 *
 * Keeps at most [maxInMemory] most recent full-resolution bitmaps in RAM and spills
 * older snapshots (up to [maxTotal]) to compressed PNG files under [cacheDir]/bitmap_undo.
 * Prevents OOM crashes on 12MP–50MP photos while preserving instant undo for recent edits.
 */
class BitmapUndoDiskStack(
    context: Context,
    private val maxInMemory: Int = 2,
    private val maxTotal: Int = 5
) {
    private val delegate = HybridDiskSpillStack<Bitmap>(
        spillDir = File(context.cacheDir, "bitmap_undo"),
        maxInMemory = maxInMemory,
        maxTotal = maxTotal,
        writeItem = { bmp, outFile ->
            if (bmp.isRecycled) {
                false
            } else {
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
            }
        },
        readItem = { file -> BitmapFactory.decodeFile(file.absolutePath) }
    )

    fun isEmpty(): Boolean = delegate.isEmpty()

    fun isNotEmpty(): Boolean = delegate.isNotEmpty()

    fun push(bmp: Bitmap) = delegate.push(bmp)

    fun pop(): Bitmap? = delegate.pop()

    fun clear() = delegate.clear()
}
