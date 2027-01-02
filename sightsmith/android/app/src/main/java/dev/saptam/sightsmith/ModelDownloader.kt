package dev.saptam.sightsmith

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads one model file, once, after the licence and the yes.
 *
 * It writes to a .part file and renames only when the whole file arrived, so a half
 * download can never look like a working model. Progress is reported in megabytes.
 */
object ModelDownloader {

    fun download(
        url: String,
        target: File,
        part: File,
        expectedMb: Int,
        onProgress: (downloadedMb: Int, totalMb: Int) -> Unit,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        target.parentFile?.mkdirs()
        if (part.exists()) part.delete()
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("accept", "*/*")
            }
            val code = connection.responseCode
            if (code !in 200..299) return false
            val total = connection.contentLengthLong.takeIf { it > 0 }
                ?: (expectedMb * 1_000_000L)
            var written = 0L
            var lastReported = -1
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (isCancelled()) return false
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        val mb = (written / 1_000_000L).toInt()
                        if (mb != lastReported) {
                            lastReported = mb
                            onProgress(mb, (total / 1_000_000L).toInt())
                        }
                    }
                }
            }
            if (written < expectedMb * 900_000L) return false
            return part.renameTo(target)
        } catch (exc: Exception) {
            return false
        } finally {
            connection?.disconnect()
        }
    }
}
