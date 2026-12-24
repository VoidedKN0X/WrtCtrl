package com.vknxworks.wrtctrl.data.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Encryption at rest: the sealed file format, the loss-proof move from an ordinary file, the data key's rules and the sealed cache. */
class SealedFileTest {
    private val key = ByteArray(32) { (it * 7 + 1).toByte() }
    private val json = "{\"vehicles\":[]}".toByteArray()

    private fun tempDir(): File = Files.createTempDirectory("wrtctrl-test").toFile()

    /** Stands in for the Android Keystore: a wrap only its own [secret] can undo. */
    private class FakeWrapper(var secret: Byte = 7, var broken: Boolean = false, var busy: Boolean = false) : KeyWrapper {
        override fun isBusy(error: Throwable) = busy

        override fun wrap(plain: ByteArray): ByteArray {
            if (broken || busy) throw IllegalStateException("keystore unavailable")
            return byteArrayOf(secret) + plain.map { (it + secret).toByte() }
        }

        override fun unwrap(wrapped: ByteArray): ByteArray {
            if (broken || busy) throw IllegalStateException("keystore unavailable")
            if (wrapped[0] != secret) throw IllegalStateException("wrong key")
            return wrapped.drop(1).map { (it - secret).toByte() }.toByteArray()
        }
    }

    @Test
    fun sealedBytesOpenAgainAndAreRecognised() {
        val sealed = SealedFile.seal(key, json)
        assertTrue(SealedFile.isSealed(sealed))
        assertFalse(SealedFile.isSealed(json))
        assertFalse(SealedFile.isSealed(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertArrayEquals(json, SealedFile.open(key, sealed))
        assertArrayEquals(ByteArray(0), SealedFile.open(key, SealedFile.seal(key, ByteArray(0))))
    }

    @Test
    fun wrongKeyOrDamageIsRefused() {
        val sealed = SealedFile.seal(key, json)
        assertTrue(runCatching { SealedFile.open(ByteArray(32), sealed) }.exceptionOrNull() is SealedDataException)
        val damaged = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertTrue(runCatching { SealedFile.open(key, damaged) }.exceptionOrNull() is SealedDataException)
        assertTrue(runCatching { SealedFile.open(key, json) }.exceptionOrNull() is SealedDataException)
    }

    @Test
    fun sealInPlaceReplacesTheOrdinaryFileWithACheckedCopy() {
        val dir = tempDir()
        val file = File(dir, "data.json").apply { writeBytes(json) }
        val tmp = File(dir, "data.json.tmp")
        assertTrue(SealedFile.sealInPlace(key, file, tmp))
        assertTrue(SealedFile.isSealed(file))
        assertFalse(tmp.exists())
        assertArrayEquals(json, SealedFile.open(key, file.readBytes()))
        // Already sealed: nothing to do.
        val before = file.readBytes()
        assertTrue(SealedFile.sealInPlace(key, file, tmp))
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun aFailedSealLeavesTheOrdinaryFileAsItWas() {
        val dir = tempDir()
        val file = File(dir, "photo.jpg").apply { writeBytes(json) }
        // The temporary file can't be written (it's a folder with something in it).
        val blocked = File(dir, "photo.jpg.seal.tmp").apply { mkdirs(); File(this, "x").writeText("x") }
        assertFalse(SealedFile.sealInPlace(key, file, blocked))
        assertArrayEquals(json, file.readBytes())
        // A key of the wrong size can't seal anything.
        val tmp = File(dir, "t")
        assertFalse(SealedFile.sealInPlace(ByteArray(5), file, tmp))
        assertArrayEquals(json, file.readBytes())
        assertFalse(tmp.exists())
        // A file that isn't there.
        assertFalse(SealedFile.sealInPlace(key, File(dir, "missing"), tmp))
        assertFalse(File(dir, "missing").exists())
    }

    @Test
    fun cacheSealsWhatItWritesAndReadsBothKinds() {
        val dir = tempDir()
        val cache = SealedCache(DataKeyStore(tempDir(), FakeWrapper()))
        val file = File(dir, "a.json")
        assertNull(cache.read(file))
        cache.write(file, json)
        assertTrue(SealedFile.isSealed(file))
        assertFalse(File(dir, "a.json.tmp").exists())
        assertArrayEquals(json, cache.read(file))
        // A file from before encryption is read as it is.
        val old = File(dir, "old.json").apply { writeBytes(json) }
        assertArrayEquals(json, cache.read(old))
        assertArrayEquals(json, old.readBytes())
    }

    @Test
    fun cacheWithoutAKeyWritesNothingAndNeverAnOrdinaryFile() {
        val keyDir = tempDir()
        val dir = tempDir()
        val cache = SealedCache(DataKeyStore(keyDir, FakeWrapper(broken = true)))
        assertTrue(runCatching { cache.write(File(dir, "a.json"), json) }.isFailure)
        assertTrue(dir.list()!!.isEmpty())
        assertFalse(File(keyDir, DataKeyStore.FILE).exists())
    }

    @Test
    fun afterALostKeyTheCacheIsSealedWithANewOne() {
        val keyDir = tempDir()
        val file = File(tempDir(), "a.json")
        SealedCache(DataKeyStore(keyDir, FakeWrapper())).write(file, json)
        val keyFile = File(keyDir, DataKeyStore.FILE).readBytes()
        val lost = SealedCache(DataKeyStore(keyDir, FakeWrapper(secret = 9)))
        assertNull(lost.read(file))
        lost.write(file, json)
        assertTrue(SealedFile.isSealed(file))
        assertArrayEquals(json, SealedCache(DataKeyStore(keyDir, FakeWrapper(secret = 9))).read(file))
        // The old key is kept aside, unchanged.
        val aside = keyDir.listFiles()!!.filter { it.name.startsWith("data.key.unreadable") }
        assertEquals(1, aside.size)
        assertArrayEquals(keyFile, aside[0].readBytes())
    }

    @Test
    fun aBusyPhoneCostsNoFileAndNoKey() {
        val keyDir = tempDir()
        val file = File(tempDir(), "a.json")
        val wrapper = FakeWrapper()
        SealedCache(DataKeyStore(keyDir, wrapper)).write(file, json)
        val before = file.readBytes()
        val keysBefore = keyDir.list()!!.toSet()
        wrapper.busy = true
        val cache = SealedCache(DataKeyStore(keyDir, wrapper))
        assertNull(cache.read(file))
        assertTrue(runCatching { cache.write(file, json) }.isFailure)
        assertArrayEquals(before, file.readBytes())
        assertEquals(keysBefore, keyDir.list()!!.toSet())
    }

    @Test
    fun aDamagedFileIsAMissAndTheNextWriteTakesItsPlace() {
        val file = File(tempDir(), "a.json")
        val cache = SealedCache(DataKeyStore(tempDir(), FakeWrapper()))
        cache.write(file, json)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertNull(cache.read(file))
        cache.write(file, json)
        assertArrayEquals(json, cache.read(file))
    }

    @Test
    fun sealAllSealsOrdinaryFilesOnly() {
        val keyDir = tempDir()
        val dir = tempDir()
        val cache = SealedCache(DataKeyStore(keyDir, FakeWrapper()))
        // Nothing to seal: no key is made, and a folder that isn't there is fine.
        cache.sealAll(dir)
        cache.sealAll(File(dir, "missing"))
        assertFalse(File(keyDir, DataKeyStore.FILE).exists())
        val a = File(dir, "a.json").apply { writeBytes(json) }
        val b = File(dir, "b.json")
        val stray = File(dir, "c.json.tmp").apply { writeBytes(json) }
        cache.sealAll(dir)
        assertTrue(SealedFile.isSealed(a))
        assertArrayEquals(json, cache.read(a))
        assertFalse(stray.exists())
        cache.write(b, json)
        val before = b.readBytes()
        cache.sealAll(dir)
        assertArrayEquals(before, b.readBytes())
        assertEquals(setOf("a.json", "b.json"), dir.list()!!.toSet())
    }

    @Test
    fun sealAllWithoutAKeyLeavesOrdinaryFilesAlone() {
        val dir = tempDir()
        val a = File(dir, "a.json").apply { writeBytes(json) }
        SealedCache(DataKeyStore(tempDir(), FakeWrapper(broken = true))).sealAll(dir)
        assertArrayEquals(json, a.readBytes())
        SealedCache(DataKeyStore(tempDir(), FakeWrapper())).delete(a)
        assertFalse(a.exists())
    }
}
