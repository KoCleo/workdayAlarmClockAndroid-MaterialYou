package com.zyyme.workdayalarmclock

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.google.android.material.R.attr
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet

/** The same transient playback panel hosts Material Forest, Flip and Analog. */
internal class ClockPlayerOverlay(
    private val host: ScreenShapeActivity,
    private val playerOverlay: FrameLayout,
    private val alignPortraitEdges: (ScreenOutline) -> Boolean,
    private val useWidePortraitCard: () -> Boolean,
    private val onExit: () -> Unit,
    private val onVisibilityChanged: () -> Unit = {},
    private val onStopPlayback: () -> Unit = {}
) {
    private companion object {
        const val TOP_ACTION_CIRCLE_INSET_DP = 5
        const val PORTRAIT_TOP_ACTION_INSET_DP = 12
        const val OVERLAY_AUTO_HIDE_MILLIS = 10_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val playerPanel = findViewById<LinearLayout>(R.id.player_panel)
    private val playButton = findViewById<ImageView>(R.id.btn_play)
    private val tvSongName = findViewById<TextView>(R.id.tv_song_name)
    private val seekBar = findViewById<WaveSeekBar>(R.id.sb_music_progress)
    private val positionView = findViewById<TextView>(R.id.tv_music_position)
    private val durationView = findViewById<TextView>(R.id.tv_music_duration)
    private var facePalette: FaceOptions.Palette? = null
    private var keepVisible = false
    private var isUserSeeking = false
    private var playerExitAnimation: ValueAnimator? = null
    val isVisible get() = playerOverlay.visibility == View.VISIBLE
    private val overlayAutoHideRunnable = Runnable { hide() }
    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!isVisible || playerExitAnimation != null) return
            refresh()
            scheduleRefresh()
        }
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 1000L - System.currentTimeMillis() % 1000L)
    }

    fun dismissImmediately() {
        handler.removeCallbacks(overlayAutoHideRunnable)
        handler.removeCallbacks(refreshRunnable)
        isUserSeeking = false
        keepVisible = false
        playerExitAnimation?.cancel()
        playerPanel.animate().cancel()
        TransitionManager.endTransitions(playerOverlay)
        if (isVisible) finishHidingPlayerOverlay()
    }

    private fun dp(value: Int) = host.dp(value)
    private fun <T : View> findViewById(id: Int): T = playerOverlay.findViewById(id)

    fun fit() {
        val screenShape = host.screenShape
        val shape = screenShape.geometry
        if (shape.width <= 0 || shape.height <= 0) return
        val overlay = playerPanel.layoutParams as FrameLayout.LayoutParams
        val left = findViewById<View>(R.id.clock_exit)
        val stop = findViewById<View>(R.id.clock_stop)
        val topBand = screenShape.clockTopControlBand(smallClock = true)
        val alignEdges = alignPortraitEdges(shape)
        val circleInset = dp(TOP_ACTION_CIRCLE_INSET_DP)
        val compact = shape.height < dp(330)
        val widePortrait = useWidePortraitCard() && shape.height > dp(460)
        val maxWidth = if (alignEdges) shape.width - 2 * (topBand.safeInset + circleInset) else shape.width
        overlay.width = minOf(dp(if (widePortrait) 320 else 280), shape.width - dp(16), maxWidth)
            .coerceAtLeast(1)
        val progress = findViewById<View>(R.id.sb_music_progress)
        val progressParams = progress.layoutParams as LinearLayout.LayoutParams
        progressParams.height = dp(if (compact) 22 else 28)
        progressParams.topMargin = dp(if (compact) 7 else 11)
        progress.layoutParams = progressParams
        val showProgress = progress.visibility == View.VISIBLE
        shape.placeTransportCard(playerPanel, playButton, overlay, topBand.bottom + dp(4), compact,
            anchor = if (shape.mode == ScreenMode.SQUARE || showProgress) TransportCardAnchor.BOTTOM else TransportCardAnchor.CENTER,
            bottomSpace = dp(14), bottomPadding = if (showProgress) dp(if (compact) 10 else 14) else null)
        playerPanel.layoutParams = overlay
        // Use the fitted card as the reference for the portrait button gutters.
        screenShape.fitClockTopControls(left, stop,
            band = topBand, cardWidth = overlay.width.takeIf { alignEdges }, circleInset = circleInset,
            inwardOffset = dp(PORTRAIT_TOP_ACTION_INSET_DP))
    }

    init {
        // 面板本身吃掉点击，点面板外面才算"点空白"
        playerPanel.isClickable = true
        playerOverlay.setOnClickListener { hide() }
        findViewById<View>(R.id.overlay_scrim).setOnClickListener {
            if (playerExitAnimation != null) show() else hide()
        }
        bindPlayerButton(R.id.btn_prev, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        bindPlayerButton(R.id.btn_play, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        bindPlayerButton(R.id.btn_next, 2147483645)
        bindPlayerButton(R.id.clock_stop, KeyEvent.KEYCODE_MEDIA_STOP)
        findViewById<View>(R.id.clock_exit).setOnClickListener { onExit() }
        applyColors()
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    positionView.text = formatMusicTime(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                handler.removeCallbacks(overlayAutoHideRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seekMusicTo(seekBar?.progress ?: 0)
                isUserSeeking = false
                scheduleOverlayAutoHide()
            }
        })
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                isUserSeeking = true
                handler.removeCallbacks(overlayAutoHideRunnable)
                positionView.text = formatMusicTime(seekBar.progress)
                false
            } else if (event.action == KeyEvent.ACTION_UP && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                seekMusicTo(seekBar.progress)
                isUserSeeking = false
                scheduleOverlayAutoHide()
                true
            } else {
                false
            }
        }
    }

    private fun bindPlayerButton(id: Int, keyCode: Int) {
        findViewById<View>(id).setOnClickListener {
            MeService.me?.keyHandleAction(keyCode)
            if (keyCode == KeyEvent.KEYCODE_MEDIA_STOP) onStopPlayback()
            refresh()
            scheduleOverlayAutoHide()
        }
    }

    fun show(keepVisible: Boolean = this.keepVisible) {
        this.keepVisible = keepVisible
        refresh()
        val wasVisible = playerOverlay.visibility == View.VISIBLE && playerExitAnimation == null
        playerExitAnimation?.cancel()
        playerExitAnimation = null
        playerOverlay.alpha = 1f
        playerOverlay.visibility = View.VISIBLE
        onVisibilityChanged()
        fit()
        if (!wasVisible) playerPanel.revealTransportCard()
        scheduleOverlayAutoHide()
        scheduleRefresh()
    }

    fun hide() {
        if (keepVisible) return
        handler.removeCallbacks(overlayAutoHideRunnable)
        if (playerOverlay.visibility != View.VISIBLE || playerExitAnimation != null) return
        TransitionManager.endTransitions(playerOverlay)
        if (playerPanel.visibility == View.VISIBLE) {
            val exit = playerPanel.dismissTransportCard { finishHidingPlayerOverlay() }
            playerExitAnimation = exit
            exit.start()
        } else finishHidingPlayerOverlay()
    }

    private fun finishHidingPlayerOverlay() {
        playerExitAnimation = null
        playerOverlay.alpha = 0f
        playerOverlay.visibility = View.GONE
        handler.removeCallbacks(refreshRunnable)
        onVisibilityChanged()
    }

    fun resumeAutoHide() {
        keepVisible = false
        scheduleOverlayAutoHide()
    }

    private fun scheduleOverlayAutoHide() {
        handler.removeCallbacks(overlayAutoHideRunnable)
        val overlayVisible = playerOverlay.visibility == View.VISIBLE
        if (overlayVisible && !isUserSeeking && !keepVisible) {
            handler.postDelayed(overlayAutoHideRunnable, OVERLAY_AUTO_HIDE_MILLIS)
        }
    }

    private fun refresh() {
        val service = MeService.me
        updateMusicProgress(service?.getPlaybackPosition(), service?.getPlaybackDuration() ?: 0)
        setTextIfChanged(tvSongName, service.mediaPanelTitle(host.getString(R.string.clock_idle_title)))
        val showPause = service?.shouldShowPauseIcon() == true
        if (playButton.isSelected != showPause) {
            playButton.isSelected = showPause
            // Use a direct vector so scaled selector children cannot inherit stale bounds.
            playButton.setImageResource(if (showPause) R.drawable.console_round_pause else R.drawable.console_round_play_arrow)
        }
        playButton.contentDescription = if (playButton.isSelected) "暂停" else "播放"
    }

    fun useFacePalette(palette: FaceOptions.Palette) {
        if (facePalette == palette) return
        facePalette = palette
        applyColors()
    }

    private fun applyColors() {
        val palette = facePalette
        val panelColor = palette?.card ?: ColorUtils.blendARGB(
            host.colorRole(attr.colorSurface), host.colorRole(attr.colorSurfaceVariant), .32f
        )
        val buttonColor = palette?.accent ?: host.smallClockAccent()
        val songColor = palette?.ink ?: host.colorRole(attr.colorOnSurface)
        val timeColor = palette?.muted ?: host.colorRole(attr.colorOnSurfaceVariant)
        // The clock ink and surface form the two contrast candidates for its accent color.
        val buttonInk = if (palette != null) {
            if (ColorUtils.calculateContrast(palette.surface, buttonColor) >=
                ColorUtils.calculateContrast(palette.ink, buttonColor)) palette.surface else palette.ink
        } else host.colorRole(attr.colorOnPrimary)
        val secondaryInk = palette?.ink ?: host.colorRole(attr.colorOnSecondaryContainer)
        val secondaryFill = if (palette != null) ColorUtils.blendARGB(panelColor, palette.accent, .15f)
            else host.colorRole(attr.colorSecondaryContainer)
        val panelFill = ColorUtils.setAlphaComponent(panelColor, if (palette != null) 219 else 242)
        val panelBackground = host.materialShape(panelFill, 28)
        val outlineColor = ColorUtils.blendARGB(panelColor, palette?.muted ?: host.colorRole(attr.colorOutline), .28f)
        panelBackground.setStroke(dp(1).toFloat(), outlineColor)

        tvSongName.setTextColor(songColor)
        positionView.setTextColor(timeColor)
        durationView.setTextColor(timeColor)
        ViewCompat.setBackground(playerPanel, panelBackground)
        seekBar.activeColor = buttonColor
        seekBar.trackColor = ColorUtils.blendARGB(panelColor, timeColor, .46f)
        listOf(R.id.clock_exit, R.id.clock_stop, R.id.btn_play, R.id.btn_prev, R.id.btn_next).forEach { id ->
            val icon = findViewById<ImageView>(id)
            val topAction = id == R.id.clock_exit || id == R.id.clock_stop
            val isPlay = id == R.id.btn_play
            val fill = if (isPlay) buttonColor else secondaryFill
            val ink = if (isPlay) buttonInk else secondaryInk
            icon.styleIcon(fill, ink, when {
                topAction -> TOP_ACTION_CIRCLE_INSET_DP
                isPlay -> 0
                else -> 3
            })
            icon.enlargeTransportGlyph(when {
                topAction -> 11
                isPlay -> 7
                else -> 8
            })
        }
    }

    private fun updateMusicProgress(position: Int?, duration: Int) {
        val targetVisibility = if (position != null && duration > 0) View.VISIBLE else View.GONE
        val times = findViewById<View>(R.id.clock_seek_times)
        if (seekBar.visibility != targetVisibility || times.visibility != targetVisibility) {
            setPlayerProgressVisibility(seekBar, times, targetVisibility)
        }
        if (position == null || duration <= 0) {
            if (isUserSeeking) {
                isUserSeeking = false
                scheduleOverlayAutoHide()
            }
            // Keep the last drawn progress while its view fades out. A new track replaces it
            // before the section becomes visible again, and a hidden SeekBar cannot seek.
            if (seekBar.isEnabled) seekBar.isEnabled = false
            return
        }

        if (!seekBar.isEnabled) seekBar.isEnabled = true
        if (seekBar.max != duration) {
            seekBar.max = duration
        }
        if (!isUserSeeking) {
            val progress = position.coerceIn(0, duration)
            if (seekBar.progress != progress) seekBar.progress = progress
            setTextIfChanged(positionView, formatMusicTime(position))
        }
        setTextIfChanged(durationView, formatMusicTime(duration))
    }

    private fun setPlayerProgressVisibility(seekBar: SeekBar, times: View, visibility: Int) {
        val overlayVisible = playerOverlay.visibility == View.VISIBLE
        if (overlayVisible && playerExitAnimation == null && ViewCompat.isLaidOut(playerPanel)) {
            val bounds = ChangeBounds().addTarget(playerPanel)
                .addTarget(tvSongName).addTarget(playButton.parent as View)
                .addTarget(R.id.clock_exit).addTarget(R.id.clock_stop)
            val fade = Fade().addTarget(seekBar).addTarget(times)
            val reveal = TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
                .addTransition(bounds).addTransition(fade)
                .setDuration(240L)
                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            TransitionManager.beginDelayedTransition(playerOverlay, reveal)
        }
        seekBar.visibility = visibility
        times.visibility = visibility
        if (overlayVisible) fit()
    }

    private fun setTextIfChanged(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }

    private fun seekMusicTo(target: Int) {
        MeService.me?.seekPlaybackTo(target)
    }

    private fun formatMusicTime(millis: Int): String {
        val totalSeconds = millis.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }

}
