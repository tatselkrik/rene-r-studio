package com.idphoto.printing.print

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShareJpegTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `successive ID and landscape shares retain their original photo contents`() {
        val directory = File(temporary.root, "print")
        val exports = (1..20).flatMap { index ->
            listOf("id-photo-5x7-share-", "landscape-share-").map { prefix ->
                val contents = "$prefix customer $index"
                val file = createShareJpeg(directory, prefix).apply { writeText(contents) }
                file to contents
            }
        }
        assertEquals(exports.size, exports.map { it.first.canonicalPath }.distinct().size)
        exports.forEach { (file, originalContents) -> assertEquals(originalContents, file.readText()) }
    }

    @Test fun `direct print files are unique and removed on success or failure`() {
        lateinit var first: File
        withPrintFile(temporary.root) { first = it; assertTrue(it.exists()) }
        assertEquals("jobs", first.parentFile.name)
        assertFalse(first.exists())
        lateinit var second: File
        val result = runCatching { withPrintFile(temporary.root) { second = it; error("offline") } }
        assertTrue(result.isFailure)
        assertNotEquals(first, second)
        assertFalse(second.exists())
    }

    @Test fun `expired copies are pruned without touching fresh shares and unrelated files`() {
        val dir = temporary.newFolder()
        val old = createShareJpeg(dir, "asa-share-")
        val keep = File(dir, "unrelated.jpg").apply { createNewFile() }
        val fresh = createShareJpeg(dir, "landscape-share-")
        old.setLastModified(1000L)
        keep.setLastModified(1000L)
        pruneExports(dir)
        assertFalse(old.exists())
        assertTrue(keep.exists())
        assertTrue(fresh.exists())
    }
}
