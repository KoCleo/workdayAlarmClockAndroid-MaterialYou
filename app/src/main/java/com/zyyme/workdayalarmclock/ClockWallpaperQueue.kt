package com.zyyme.workdayalarmclock

import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import androidx.annotation.RequiresApi
import java.io.File
import java.util.Locale

/** The clock and its settings share the current rotation without starting another clock. */
internal class ClockWallpaperQueue private constructor() {
    companion object {
        private val small = ClockWallpaperQueue()
        private val large = ClockWallpaperQueue()
        fun forStyle(style: ClockStyle) = if (style == ClockStyle.FOREST) small else large
    }

    private val autoWallpaperDirectory = File("/sdcard/zyymeWallpaper")
    private var autoWallpaperFiles = emptyList<File>()
    private var autoWallpaperIndex = -1
    private var currentAutoWallpaper: File? = null
    fun listFiles(): List<File> {
        return try {
            if (!autoWallpaperDirectory.exists()) {
                autoWallpaperDirectory.mkdirs()
            }
            if (!autoWallpaperDirectory.isDirectory) {
                emptyList()
            } else {
                autoWallpaperDirectory.listFiles()
                    ?.filter { it.isFile && isAutoWallpaperFile(it) }
                    ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                    .orEmpty()
            }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun isAutoWallpaperFile(file: File): Boolean {
        return when (file.extension.lowercase(Locale.ROOT)) {
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "mp4" -> true
            else -> false
        }
    }

    private fun hasSameAutoWallpaperFiles(files: List<File>): Boolean {
        return files.map { it.absolutePath }.toSet() ==
                autoWallpaperFiles.map { it.absolutePath }.toSet()
    }

    private fun shuffleAutoWallpaperFiles(files: List<File>, avoid: File? = null): List<File> {
        val shuffled = files.shuffled().toMutableList()
        if (avoid != null && shuffled.size > 1 && shuffled.first().absolutePath == avoid.absolutePath) {
            shuffled[0] = shuffled[1].also { shuffled[1] = shuffled[0] }
        }
        return shuffled
    }

    fun advance() {
        val files = listFiles()
        if (files.isEmpty()) {
            autoWallpaperFiles = emptyList()
            autoWallpaperIndex = -1
            currentAutoWallpaper = null
            return
        }

        val previous = currentAutoWallpaper
        if (!hasSameAutoWallpaperFiles(files) || autoWallpaperIndex !in autoWallpaperFiles.indices) {
            autoWallpaperFiles = shuffleAutoWallpaperFiles(files, previous)
            autoWallpaperIndex = 0
        } else if (autoWallpaperIndex == autoWallpaperFiles.lastIndex) {
            autoWallpaperFiles = shuffleAutoWallpaperFiles(files, previous)
            autoWallpaperIndex = 0
        } else {
            autoWallpaperIndex++
        }
        currentAutoWallpaper = autoWallpaperFiles[autoWallpaperIndex]
    }

    fun current(): File? {
        val files = listFiles()
        if (files.isEmpty()) {
            autoWallpaperFiles = emptyList()
            autoWallpaperIndex = -1
            currentAutoWallpaper = null
            return null
        }
        if (!hasSameAutoWallpaperFiles(files) ||
            currentAutoWallpaper == null || !currentAutoWallpaper!!.isFile
        ) {
            autoWallpaperFiles = shuffleAutoWallpaperFiles(files)
            autoWallpaperIndex = 0
            currentAutoWallpaper = autoWallpaperFiles[autoWallpaperIndex]
        }
        return currentAutoWallpaper
    }

}

internal fun savedClockWallpaper(directory: File): File =
    sequenceOf("mp4", "gif", "jpg").map { File(directory, "desk.$it") }.firstOrNull { it.isFile }
        ?: File(directory, "desk.jpg")

@RequiresApi(28)
internal fun decodeAnimatedClockWallpaper(file: File, width: Int, height: Int): Drawable? {
    if (!file.extension.equals("gif", ignoreCase = true) || !file.isFile) return null
    return runCatching {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
            var sample = 1
            val targetWidth = width.coerceAtLeast(1)
            val targetHeight = height.coerceAtLeast(1)
            while (info.size.width / sample / 2 >= targetWidth && info.size.height / sample / 2 >= targetHeight) {
                sample *= 2
            }
            decoder.setTargetSampleSize(sample)
        }
    }.getOrNull()?.takeIf { it is Animatable }
}
