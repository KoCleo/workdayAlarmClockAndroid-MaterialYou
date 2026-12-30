package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Animatable
import android.media.MediaPlayer
import android.os.Build
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File

/** Only the glass theme needs wallpaper. A playing track can temporarily replace it. */
internal class GlassBackdrop(context: Context) : FrameLayout(context) {
    private val queue = ClockWallpaperQueue.forStyle(ClockStyle.DYNAMIC)
    private val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private var video: CenterCropVideoSurfaceView? = null
    private var player: MediaPlayer? = null
    private val rotate = Runnable {
        queue.advance()
        show(true, null)
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(image, LayoutParams(-1, -1))
        // Keep white edges legible on light artwork.
        addView(View(context).apply { setBackgroundColor(0x66000000) }, LayoutParams(-1, -1))
    }

    fun clear() {
        removeCallbacks(rotate)
        (image.drawable as? Animatable)?.stop()
        image.setImageDrawable(null)
        releasePlayer()
        video?.let { removeView(it) }
        video = null
        visibility = GONE
    }

    fun show(glass: Boolean, cover: Bitmap?) {
        clear()
        if (!glass && cover == null) return
        visibility = VISIBLE
        if (cover != null) {
            image.setImageBitmap(cover)
            return
        }
        val hour = 3_600_000L
        postDelayed(rotate, hour - System.currentTimeMillis() % hour)
        val file = queue.current() ?: savedClockWallpaper(context.filesDir)
        if (!file.isFile) return
        if (file.extension.equals("mp4", true)) {
            showVideo(file)
            return
        }
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        if (Build.VERSION.SDK_INT >= 28) {
            decodeAnimatedClockWallpaper(file, w, h)?.let {
                image.setImageDrawable(it)
                (it as Animatable).start()
                return
            }
        }
        image.setImageBitmap(decodeSampledFileSafely(file, w, h))
    }

    private fun showVideo(file: File) {
        val surface = CenterCropVideoSurfaceView(context)
        video = surface
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (video !== surface) return
                val media = MediaPlayer()
                player = media
                try {
                    media.setDisplay(holder)
                    media.setDataSource(file.absolutePath)
                    media.setVolume(0f, 0f)
                    media.isLooping = true
                    media.setOnPreparedListener {
                        if (player === it) {
                            surface.setVideoSize(it.videoWidth, it.videoHeight)
                            it.start()
                        }
                    }
                    media.setOnErrorListener { failed, _, _ ->
                        if (player === failed) releasePlayer()
                        true
                    }
                    media.prepareAsync()
                } catch (_: Exception) {
                    releasePlayer()
                }
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (video === surface) releasePlayer()
            }
        })
        addView(surface, 0, LayoutParams(-1, -1, Gravity.CENTER))
    }

    private fun releasePlayer() {
        player?.release()
        player = null
    }
}
