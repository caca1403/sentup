package com.sentup.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubscriptionTransferTest {

    @Test
    fun `fromUrl strips query params from handles and preserves channel ids`() {
        val handle = SubscriptionTransfer.fromUrl("https://www.youtube.com/@mkbhd?sub_confirmation=1", "MKBHD")
        assertNotNull(handle)
        assertNull(handle?.channelId)
        assertEquals("@mkbhd", handle?.unresolvedPath)

        val uc = SubscriptionTransfer.fromUrl("https://m.youtube.com/channel/UCBJycsmduvYEL83R_U4JriQ?si=abc", "MKBHD")
        assertNotNull(uc)
        assertEquals("UCBJycsmduvYEL83R_U4JriQ", uc?.channelId)
    }

    @Test
    fun `buildExportJson and parseGroups round-trip folders`() {
        val subs = listOf(
            LocalSubscription(channelId = "UC1111111111111111111111", name = "Channel One")
        )
        val groups = listOf(
            SubscriptionGroup(id = "g1", name = "Tech", channelIds = listOf("UC1111111111111111111111", "UC2222222222222222222222"))
        )
        val json = SubscriptionTransfer.buildExportJson(subs, groups, "13.4")
        val parsedGroups = SubscriptionTransfer.parseGroups(json)
        assertEquals(1, parsedGroups.size)
        assertEquals("Tech", parsedGroups[0].name)
        assertEquals(listOf("UC1111111111111111111111", "UC2222222222222222222222"), parsedGroups[0].channelIds)
    }

    @Test
    fun `unpackDatabase extracts main db alongside wal and shm files`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("newpipe.db"))
            zip.write("main-db".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("newpipe.db-wal"))
            zip.write("wal-data".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("newpipe.db-shm"))
            zip.write("shm-data".toByteArray())
            zip.closeEntry()
        }

        val dir = Files.createTempDirectory("sentup_sub_transfer").toFile()
        try {
            val dest = File(dir, "subscription-import.db")
            assertTrue(SubscriptionTransfer.unpackDatabase(baos.toByteArray().inputStream(), dest))
            assertEquals("main-db", dest.readText())
            assertEquals("wal-data", File(dest.absolutePath + "-wal").readText())
            assertEquals("shm-data", File(dest.absolutePath + "-shm").readText())

            SubscriptionTransfer.deleteDatabaseFiles(dest)
            assertTrue(!dest.exists())
            assertTrue(!File(dest.absolutePath + "-wal").exists())
            assertTrue(!File(dest.absolutePath + "-shm").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
