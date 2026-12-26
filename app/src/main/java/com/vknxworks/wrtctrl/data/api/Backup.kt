package com.vknxworks.wrtctrl.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.GZIPInputStream

/** What came instead of a backup isn't a whole gzip archive, such as a sign-in page or an archive that was cut off. */
class NotABackup : IOException()

/** The file couldn't be written on this phone, for example because it's full. */
class PhoneStorage(cause: Throwable?) : IOException(cause)

/**
 * The backup on its way to the file the user chose. It holds passwords and keys, so it stays in the app's own folder and
 * is gone right after, also when something failed; [clear] at the start of the app covers one that was closed meanwhile.
 */
object BackupCopy {
    private const val PREFIX = "router-backup-"

    /** Fetches the backup into a private file in [dir], has it checked and gives it to [use]. */
    suspend fun <T> with(dir: File, fetch: suspend (OutputStream) -> Unit, use: (File) -> T): T {
        val file = withContext(Dispatchers.IO) { File.createTempFile(PREFIX, null, dir) }
        try {
            return withContext(Dispatchers.IO) {
                file.outputStream().use { fetch(it) }
                if (!whole(file)) throw NotABackup()
                use(file)
            }
        } finally {
            file.delete()
        }
    }

    /** Read to its end: gzip's own checksum and length at the end have to fit. */
    fun whole(file: File): Boolean = runCatching {
        GZIPInputStream(file.inputStream()).use { input ->
            val buffer = ByteArray(16 * 1024)
            while (input.read(buffer) >= 0) Unit
        }
    }.isSuccess

    fun clear(dir: File) {
        dir.listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() }
    }
}

/**
 * Downloads a configuration backup (what LuCI's "Generate archive" makes, `sysupgrade -b`) through
 * cgi-io's backup endpoint, with this login's session, into [out]. The login needs the cgi-io "backup"
 * permission.
 */
suspend fun UbusClient.downloadBackup(out: OutputStream) {
    // Make sure the session is fresh: cgi-io checks it, but can't sign in again by itself.
    call("system", "board")
    val url = "${router.url.trimEnd('/')}/cgi-bin/cgi-backup".toHttpUrl()
    val body = FormBody.Builder().add("sessionid", secrets.session).build()
    val request = Request.Builder().url(url).post(body).build()
    return withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { res ->
                when (res.code) {
                    200 -> Unit
                    403 -> throw RouterError.Forbidden("cgi-io backup")
                    404 -> throw RouterError.NotOpenWrt("cgi-backup: HTTP 404")
                    else -> throw RouterError.Ubus(res.code, "cgi-backup: HTTP ${res.code}")
                }
                val type = res.header("Content-Type").orEmpty()
                if (type.contains("text/html")) throw RouterError.Forbidden("cgi-io backup")
                val src = res.body?.byteStream() ?: throw RouterError.Ubus(UbusStatus.NO_DATA, null)
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = src.read(buffer)
                    if (n < 0) break
                    try {
                        out.write(buffer, 0, n)
                    } catch (e: IOException) {
                        // The phone's storage, not the router.
                        throw PhoneStorage(e)
                    }
                }
            }
        } catch (e: RouterError) {
            throw e
        } catch (e: PhoneStorage) {
            throw e
        } catch (e: IOException) {
            throw RouterError.fromIo(e)
        }
    }
}
