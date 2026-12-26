package com.vknxworks.wrtctrl.data.api

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

class BackupCopyTest {
    @get:Rule val folder = TemporaryFolder()

    private val archive = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(ByteArray(50_000) { i -> (i * 31 % 251).toByte() }) } }.toByteArray()

    /** What the chosen file was given, or the error; the private copy must be gone either way. */
    private fun save(fetch: suspend (OutputStream) -> Unit): Result<ByteArray> {
        val r = runCatching { runBlocking { BackupCopy.with(folder.root, fetch) { it.readBytes() } } }
        assertEquals(emptyList<File>(), folder.root.listFiles()!!.toList())
        return r
    }

    @Test fun aWholeBackupArrivesAsItIs() {
        assertArrayEquals(archive, save { it.write(archive) }.getOrThrow())
    }

    @Test fun anythingElseNeverReachesTheChosenFile() {
        assertTrue(save { }.exceptionOrNull() is NotABackup)
        assertTrue(save { it.write("<!doctype html><html>Sign in</html>".toByteArray()) }.exceptionOrNull() is NotABackup)
        assertTrue(save { it.write(archive, 0, archive.size - 4) }.exceptionOrNull() is NotABackup)
        assertTrue(save { it.write(archive, 0, archive.size / 2) }.exceptionOrNull() is NotABackup)
        assertTrue(save { it.write(archive, 0, 100); throw RouterError.Unreachable(null) }.exceptionOrNull() is RouterError.Unreachable)
    }

    @Test fun oneLeftBehindIsClearedAndNothingElse() {
        File(folder.root, "router-backup-1.tmp").writeText("left")
        File(folder.root, "routers.copy").writeText("keep")
        BackupCopy.clear(folder.root)
        assertEquals(listOf("routers.copy"), folder.root.list()!!.toList())
    }
}
