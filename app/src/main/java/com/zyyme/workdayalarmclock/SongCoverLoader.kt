package com.zyyme.workdayalarmclock

import android.app.Activity
import android.graphics.Bitmap
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 后台下载唱片封面并解码成 Bitmap。
 * 只负责网络和解码，不能在主线程调用。
 */
object SongCoverLoader {
    private const val UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1"

    private const val MAX_BYTES = 6 * 1024 * 1024

    fun load(cacheDir: File, url: String, maxWidth: Int, maxHeight: Int): Bitmap? {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        return try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("User-Agent", UA)
            if (connection.responseCode != HttpURLConnection.HTTP_OK || connection.contentLength > MAX_BYTES) return null
            // Avoid keeping compressed data and the decoded cover in memory at the same time.
            val file = File.createTempFile("cover-", ".tmp", cacheDir)
            try {
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_BYTES) return null
                            output.write(buffer, 0, count)
                        }
                    }
                }
                decodeSampledFileSafely(file, maxWidth, maxHeight)
            } finally {
                file.delete()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}

/** Each foreground clock owns its own cover. Never let a late download replace a newer song. */
internal class SongCover(private val host: Activity, private val refresh: () -> Unit) {
    var bitmap: Bitmap? = null
        private set
    private var url = ""
    private var generation = 0

    fun sync(enabled: Boolean = true) {
        val next = if (enabled && MeSettings.isEnabled(host, MeSettings.KEY_SONG_COVER))
            MeService.me?.songCoverUrl.orEmpty() else ""
        if (next == url) return
        val hadCover = bitmap != null
        clear()
        if (hadCover) refresh()
        if (next.isEmpty()) return
        url = next
        val request = generation
        val metrics = host.resources.displayMetrics
        Thread({
            val image = SongCoverLoader.load(host.cacheDir, next, metrics.widthPixels, metrics.heightPixels)
            host.runOnUiThread {
                if (generation != request || host.isFinishing) image?.recycle()
                else if (image == null) url = ""
                else {
                    bitmap = image
                    refresh()
                }
            }
        }, "song-cover").start()
    }

    fun clear() {
        generation++
        bitmap = null
        url = ""
    }
}
