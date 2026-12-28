package com.cleanlr.ui.editor.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BitmapUndoDiskStackTest {

    private fun createTestStack(spillDir: File, maxInMemory: Int = 2, maxTotal: Int = 5): HybridDiskSpillStack<String> {
        return HybridDiskSpillStack(
            spillDir = spillDir,
            maxInMemory = maxInMemory,
            maxTotal = maxTotal,
            writeItem = { value, outFile ->
                outFile.writeText(value, Charsets.UTF_8)
                true
            },
            readItem = { file ->
                if (file.exists()) file.readText(Charsets.UTF_8) else null
            }
        )
    }

    @Test
    fun `push spills oldest snapshots to disk beyond maxInMemory and evicts past maxTotal`() {
        val tempDir = Files.createTempDirectory("bitmap_undo_stack_test").toFile()
        try {
            val stack = createTestStack(tempDir, maxInMemory = 2, maxTotal = 5)
            assertTrue(stack.isEmpty())
            assertFalse(stack.isNotEmpty())
            assertNull(stack.pop())

            // Push 2: stays completely in RAM
            stack.push("s1")
            stack.push("s2")
            assertEquals(2, stack.inMemoryCount())
            assertEquals(0, stack.onDiskCount())
            assertEquals(0, tempDir.listFiles()?.size ?: 0)

            // Push 3rd..5th: spills oldest entries to disk while keeping newest 2 in RAM
            stack.push("s3")
            stack.push("s4")
            stack.push("s5")
            assertEquals(5, stack.size())
            assertEquals(2, stack.inMemoryCount())
            assertEquals(3, stack.onDiskCount())
            assertEquals(3, tempDir.listFiles()?.size ?: 0)

            // Push 6th: evicts oldest spilled item ("s1") and deletes its file from disk
            stack.push("s6")
            assertEquals(5, stack.size())
            assertEquals(2, stack.inMemoryCount())
            assertEquals(3, stack.onDiskCount())
            assertEquals(3, tempDir.listFiles()?.size ?: 0)

            // LIFO pop recovers s6..s2 in exact reverse order and deletes disk files as popped
            assertEquals("s6", stack.pop())
            assertEquals("s5", stack.pop())
            assertEquals("s4", stack.pop())
            assertEquals("s3", stack.pop())
            assertEquals("s2", stack.pop())
            assertNull(stack.pop())
            assertTrue(stack.isEmpty())
            assertEquals(0, tempDir.listFiles()?.size ?: 0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `clear removes all in-memory entries and deletes residual spilled disk files`() {
        val tempDir = Files.createTempDirectory("bitmap_undo_clear_test").toFile()
        try {
            val stack = createTestStack(tempDir, maxInMemory = 1, maxTotal = 4)
            stack.push("a")
            stack.push("b")
            stack.push("c")
            assertTrue((tempDir.listFiles()?.size ?: 0) == 2)

            stack.clear()
            assertTrue(stack.isEmpty())
            assertEquals(0, stack.size())
            assertEquals(0, tempDir.listFiles()?.size ?: 0)
            assertNull(stack.pop())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
