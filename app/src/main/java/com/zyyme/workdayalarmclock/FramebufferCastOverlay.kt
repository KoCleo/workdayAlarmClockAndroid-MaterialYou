package com.zyyme.workdayalarmclock

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageButton
import com.zyyme.workdayalarmclock.camera.FramebufferVideoRenderer

/**
 * 电脑投屏的最顶层显示层：
 * - 投屏时整层盖在表盘/播放控件上面，铺满窗口；
 * - 点击画面空白处弹出与四大表盘左上角同款的退出键；
 * - 点退出键回调 [onExit]，由上层断开投屏会话。
 */
internal class FramebufferCastOverlay(
    private val activity: Activity,
    private val shape: ScreenShapeLayout,
    private val onExit: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val hideExitRunnable = Runnable { exitButton.visibility = View.GONE }
    private var frameBitmap: Bitmap? = null

    private val root = FrameLayout(activity).apply {
        layoutParams = matchParent()
        setBackgroundColor(Color.BLACK)
    }

    private val image = ImageView(activity).apply {
        contentDescription = "电脑屏幕串流"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        layoutParams = matchParent()
        visibility = View.GONE
    }

    private val videoContainer = FrameLayout(activity).apply {
        setBackgroundColor(Color.BLACK)
        layoutParams = matchParent()
        visibility = View.GONE
    }

    private val videoView = FramebufferVideoSurfaceView(activity).apply {
        contentDescription = "电脑屏幕串流"
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                FramebufferVideoRenderer.onSurfaceCreated(holder, this@apply)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                FramebufferVideoRenderer.onSurfaceDestroyed(holder, this@apply)
            }
        })
    }

    /** 透明但可点击的全屏层，用来接收点空白处的触摸。 */
    private val tapCatcher = View(activity).apply {
        layoutParams = matchParent()
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { toggleExit() }
    }

    /** fitClockTopControls 需要左右两个按钮的 LayoutParams，右侧占位但不加入布局。 */
    private val exitSpacer = View(activity).apply {
        layoutParams = FrameLayout.LayoutParams(1, 1)
    }

    private val exitButton = AppCompatImageButton(activity).apply {
        setImageResource(R.drawable.clock_back_rounded)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = "退出投屏"
        visibility = View.GONE
        setOnClickListener {
            hideExitNow()
            onExit()
        }
    }

    init {
        val fill = activity.colorRole(com.google.android.material.R.attr.colorSecondaryContainer)
        val ink = activity.colorRole(com.google.android.material.R.attr.colorOnSecondaryContainer)
        exitButton.styleIcon(fill, ink, 5)
        exitButton.enlargeTransportGlyph(11)
        videoContainer.addView(videoView)
        root.addView(image)
        root.addView(videoContainer)
        root.addView(tapCatcher)
        root.addView(exitButton)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )

    /** 把投屏层挂到 android.R.id.content 最后（最顶层）。 */
    fun attach() {
        if (root.parent != null) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.addView(root)
        root.bringToFront()
    }

    /** 移除投屏层；返回最后显示的位图，交给上层回收。 */
    fun detach(): Bitmap? {
        handler.removeCallbacks(hideExitRunnable)
        exitButton.visibility = View.GONE
        hideVideo()
        image.setImageDrawable(null)
        image.visibility = View.GONE
        val last = frameBitmap
        frameBitmap = null
        (root.parent as? ViewGroup)?.removeView(root)
        return last
    }

    fun showFrame(bitmap: Bitmap): Bitmap? {
        if (FramebufferVideoRenderer.isActive()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        hideVideo()
        videoContainer.visibility = View.GONE
        image.visibility = View.VISIBLE
        image.setImageBitmap(bitmap)
        val previous = frameBitmap
        frameBitmap = bitmap
        return previous
    }

    fun showVideo() {
        image.setImageDrawable(null)
        image.visibility = View.GONE
        videoContainer.visibility = View.VISIBLE
        if (videoView.parent == null) videoContainer.addView(videoView)
        videoView.post {
            val holder = videoView.holder
            if (FramebufferVideoRenderer.isActive() && holder.surface.isValid) {
                FramebufferVideoRenderer.onSurfaceCreated(holder, videoView)
            }
        }
    }

    fun hideVideo() {
        if (videoView.parent === videoContainer) videoContainer.removeView(videoView)
        videoContainer.visibility = View.GONE
    }

    private fun toggleExit() {
        if (exitButton.visibility == View.VISIBLE) {
            hideExitNow()
            return
        }
        shape.fitClockTopControls(
            exitButton, exitSpacer,
            band = shape.clockTopControlBand(smallClock = true),
            circleInset = activity.dp(5)
        )
        exitButton.visibility = View.VISIBLE
        handler.removeCallbacks(hideExitRunnable)
        handler.postDelayed(hideExitRunnable, EXIT_AUTO_HIDE_MILLIS)
    }

    private fun hideExitNow() {
        handler.removeCallbacks(hideExitRunnable)
        exitButton.visibility = View.GONE
    }

    private companion object {
        const val EXIT_AUTO_HIDE_MILLIS = 10_000L
    }
}
