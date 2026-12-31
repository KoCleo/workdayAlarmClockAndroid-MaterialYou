package com.zyyme.workdayalarmclock

import android.animation.ValueAnimator
import android.graphics.Color
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import com.google.android.material.R.attr
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiCaption

/** Shared clock playback panel. Desk can open its queue from an inline player. */
internal class ClockPlayerOverlay(
    private val host: ScreenShapeActivity,
    private val playerOverlay: FrameLayout,
    private val alignPortraitEdges: (ScreenOutline) -> Boolean,
    private val useWidePortraitCard: () -> Boolean,
    private val onExit: () -> Unit,
    private val onVisibilityChanged: () -> Unit = {},
    private val onStopPlayback: () -> Unit = {},
    private val inlinePlayer: View? = null,
    private val onSeekPreview: (Int) -> Unit = {}
) {
    companion object {
        private const val TOP_ACTION_CIRCLE_INSET_DP = 5
        private const val PORTRAIT_TOP_ACTION_INSET_DP = 12
        private const val OVERLAY_AUTO_HIDE_MILLIS = 10_000L
        private const val QUEUE_HINT_SHOWN = "clock_queue_hint_shown"

        fun maybeShowQueueHint(title: View, playing: Boolean) {
            if (!playing || !title.isShown || !title.hasWindowFocus()) return
            val context = title.context
            if (MeSettings.isEnabled(context, QUEUE_HINT_SHOWN)) return
            MeSettings.setEnabled(context, QUEUE_HINT_SHOWN, true)
            Toast.makeText(context.applicationContext, R.string.clock_queue_hint, Toast.LENGTH_SHORT).show()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val playerPanel = findViewById<LinearLayout>(R.id.player_panel)
    private val playButton = findViewById<ImageView>(R.id.btn_play)
    private val tvSongName = findViewById<TextView>(R.id.tv_song_name)
    private val seekBar = findViewById<WaveSeekBar>(R.id.sb_music_progress)
    private val positionView = findViewById<TextView>(R.id.tv_music_position)
    private val durationView = findViewById<TextView>(R.id.tv_music_duration)
    private val queue = findViewById<LinearLayout>(R.id.clock_queue)
    private val queueList = findViewById<RecyclerView>(R.id.clock_queue_list)
    private val queueStatus = findViewById<TextView>(R.id.clock_queue_status)
    private val queueEmpty = findViewById<PlaylistEmptyView>(R.id.playlist_empty)
    private val queueBack = findViewById<ImageView>(R.id.clock_queue_back)
    private val queueLike = findViewById<ImageView>(R.id.clock_queue_like)
    /** Large-screen devices (tablets, TV-sized panels) get a roomier transport card and queue. */
    private val largeScreen: Boolean
        get() = host.resources.configuration.smallestScreenWidthDp >= 480

    private val queueAdapter = PlayQueueAdapter(if (largeScreen) 17f else 15f) { item ->
        PlayQueueStore.jump(item.index)
    }
    private val queueListener = object : PlayQueueStore.Listener {
        override fun onQueueChanged() = refreshQueue()
    }
    private val playerViews get() = listOf(tvSongName, playButton.parent as View, seekBar, positionView.parent as View)
    private var queueOpen = false
    private var returningFromQueue = false
    private var facePalette: FaceOptions.Palette? = null
    private var keepVisible = false
    private var isUserSeeking = false
    private var playerExitAnimation: ValueAnimator? = null
    val isVisible get() = playerOverlay.visibility == View.VISIBLE
    val isQueueOpen get() = queueOpen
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
        val large = largeScreen
        if (queueOpen) {
            // The transport card changes the panel padding to fit its controls. The queue has a
            // header instead, so give it its own balanced padding; the card path restores its
            // padding through placeTransportCard when the queue closes.
            val hPad = dp(if (large) 20 else 16)
            val vPad = dp(if (large) 12 else 8)
            playerPanel.setPadding(hPad, vPad, hPad, vPad)
            inlinePlayer?.let {
                fitInlineQueue(shape, overlay, it)
                playerPanel.layoutParams = overlay
                return
            }
            val edge = dp(8)
            val height = minOf(dp(if (large) 500 else 400),
                (shape.height * if (shape.curved) .74f else .83f).toInt()
            ).coerceAtLeast(1)
            val idealWidth = minOf(dp(if (large) 520 else 420), shape.width - edge * 2).coerceAtLeast(1)
            val top = shape.safeTop((shape.cy - height / 2f).toInt(), height, idealWidth, edge)
            overlay.width = minOf(idealWidth, shape.bandWidth(top.toFloat(), (top + height).toFloat(), edge)).coerceAtLeast(1)
            overlay.height = height
            overlay.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            overlay.topMargin = top
            overlay.bottomMargin = 0
            playerPanel.layoutParams = overlay
            return
        }
        overlay.height = FrameLayout.LayoutParams.WRAP_CONTENT
        val left = findViewById<View>(R.id.clock_exit)
        val stop = findViewById<View>(R.id.clock_stop)
        val topBand = screenShape.clockTopControlBand(smallClock = true)
        val alignEdges = alignPortraitEdges(shape)
        val circleInset = dp(TOP_ACTION_CIRCLE_INSET_DP)
        val compact = shape.height < dp(330)
        val roomy = large && !compact
        val widePortrait = useWidePortraitCard() && shape.height > dp(460)
        val maxWidth = if (alignEdges) shape.width - 2 * (topBand.safeInset + circleInset) else shape.width
        val cardWidth = when {
            roomy -> if (widePortrait) 400 else 360
            widePortrait -> 320
            else -> 280
        }
        overlay.width = minOf(dp(cardWidth), shape.width - dp(16), maxWidth)
            .coerceAtLeast(1)
        val progress = findViewById<View>(R.id.sb_music_progress)
        val progressParams = progress.layoutParams as LinearLayout.LayoutParams
        progressParams.height = dp(when { roomy -> 34; compact -> 22; else -> 28 })
        progressParams.topMargin = dp(when { roomy -> 13; compact -> 7; else -> 11 })
        progress.layoutParams = progressParams
        val showProgress = progress.visibility == View.VISIBLE
        shape.placeTransportCard(playerPanel, playButton, overlay, topBand.bottom + dp(4), compact,
            anchor = if (shape.mode == ScreenMode.SQUARE || showProgress) TransportCardAnchor.BOTTOM else TransportCardAnchor.CENTER,
            bottomSpace = dp(if (roomy) 18 else 14),
            bottomPadding = if (showProgress) dp(when { roomy -> 18; compact -> 10; else -> 14 }) else null,
            large = roomy)
        playerPanel.layoutParams = overlay
        // Use the fitted card as the reference for the portrait button gutters.
        screenShape.fitClockTopControls(left, stop,
            band = topBand, cardWidth = overlay.width.takeIf { alignEdges }, circleInset = circleInset,
            inwardOffset = dp(PORTRAIT_TOP_ACTION_INSET_DP))
    }

    private fun fitInlineQueue(shape: ScreenOutline, params: FrameLayout.LayoutParams, anchor: View) {
        val gravity = (anchor.layoutParams as FrameLayout.LayoutParams).gravity
        val horizontalGravity = GravityCompat.getAbsoluteGravity(gravity, ViewCompat.getLayoutDirection(anchor)) and
            Gravity.HORIZONTAL_GRAVITY_MASK
        val fromRight = horizontalGravity == Gravity.RIGHT
        val fromBottom = gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
        val anchorLocation = IntArray(2)
        val screenLocation = IntArray(2)
        anchor.getLocationInWindow(anchorLocation)
        host.screenShape.getLocationInWindow(screenLocation)
        val x = anchorLocation[0] - screenLocation[0]
        val y = anchorLocation[1] - screenLocation[1]
        val large = largeScreen
        val edge = dp(8)
        val height = minOf(dp(if (large) 500 else 400), (shape.height * .72f).toInt()).coerceAtLeast(1)
        val preferredTop = if (fromBottom) y + anchor.height - height else y
        val desiredWidth = maxOf(dp(if (large) 340 else 300), anchor.width + dp(if (large) 32 else 24))
            .coerceAtMost(minOf(dp(if (large) 520 else 420), shape.width))
        val top = shape.safeTop(preferredTop, height, minOf(desiredWidth, dp(200)), edge)
        val available = shape.bandWidth(top.toFloat(), (top + height).toFloat(), edge)
        val width = minOf(desiredWidth, available).coerceAtLeast(1)
        val safeLeft = (shape.width - available + 1) / 2
        val preferredLeft = if (fromRight) x + anchor.width - width else x
        val left = preferredLeft.coerceIn(safeLeft, (shape.width - safeLeft - width).coerceAtLeast(safeLeft))
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setMargins(left, top, 0, 0)
        params.width = width
        params.height = height
        playerPanel.pivotX = if (fromRight) width.toFloat() else 0f
        playerPanel.pivotY = if (fromBottom) height.toFloat() else 0f
    }

    init {
        // 面板本身吃掉点击，点面板外面才算"点空白"
        playerPanel.isClickable = true
        tvSongName.setOnClickListener { openQueue() }
        tvSongName.isFocusable = true
        if (largeScreen) {
            tvSongName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
            findViewById<TextView>(R.id.clock_queue_title).setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        }
        if (inlinePlayer != null) queueBack.contentDescription = host.getString(R.string.clock_queue_close)
        queueBack.setOnClickListener { handleBack() }
        queueLike.setOnClickListener { MeService.me?.toGo("like") }
        queueList.layoutManager = LinearLayoutManager(host)
        queueList.adapter = queueAdapter
        queueList.itemAnimator = null
        queueList.isNestedScrollingEnabled = false
        queueList.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        queueList.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        queueList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                val last = (view.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                if (queueOpen && last >= 0 && last + 3 >= queueAdapter.itemCount) PlayQueueStore.loadMore()
            }
        })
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
                    onSeekPreview(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                handler.removeCallbacks(overlayAutoHideRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val target = seekBar?.progress ?: 0
                onSeekPreview(target)
                seekMusicTo(target)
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
                onSeekPreview(seekBar.progress)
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

    fun openQueue() {
        if (queueOpen || playerExitAnimation != null || inlinePlayer?.isShown == false) return
        val visibleBefore = isVisible
        if (visibleBefore) animateQueueChange()
        queueOpen = true
        playerViews.forEach { it.visibility = View.GONE }
        findViewById<View>(R.id.clock_exit).visibility = View.GONE
        findViewById<View>(R.id.clock_stop).visibility = View.GONE
        queue.visibility = View.VISIBLE
        queue.animate().cancel()
        if (visibleBefore) {
            queue.alpha = 0f
            queue.animate().alpha(1f).setDuration(200L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        } else {
            queue.alpha = 1f
        }
        applyColors()
        handler.removeCallbacks(overlayAutoHideRunnable)
        PlayQueueStore.addListener(queueListener)
        PlayQueueStore.setActive(true)
        refreshQueue()
        if (visibleBefore) fit() else show()
        if (!queue.isInTouchMode) queueBack.requestFocus()
    }

    fun handleBack(): Boolean {
        if (!queueOpen) return false
        if (inlinePlayer != null) {
            hide()
            return true
        }
        animateQueueChange()
        closeQueue()
        returningFromQueue = true
        refresh()
        returningFromQueue = false
        fit()
        if (!tvSongName.isInTouchMode) tvSongName.requestFocus()
        scheduleOverlayAutoHide()
        return true
    }

    private fun animateQueueChange() {
        TransitionManager.endTransitions(playerOverlay)
        val transition = TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
            .addTransition(ChangeBounds().addTarget(playerPanel))
            // Do not add queue to Fade: a TransitionManager fade on the queue container leaves
            // the RecyclerView rows invisible on Android 5.x after the panel grows.
            .addTransition(Fade().addTarget(tvSongName).addTarget(playButton.parent as View))
            .setDuration(240L)
        TransitionManager.beginDelayedTransition(playerOverlay, transition)
    }

    private fun closeQueue() {
        if (!queueOpen) return
        queueOpen = false
        PlayQueueStore.removeListener(queueListener)
        PlayQueueStore.setActive(false)
        queue.animate().cancel()
        queue.alpha = 1f
        queue.visibility = View.GONE
        queueEmpty.setEmptyVisible(false)
        applyColors()
        tvSongName.visibility = View.VISIBLE
        (playButton.parent as View).visibility = View.VISIBLE
        findViewById<View>(R.id.clock_exit).visibility = View.VISIBLE
        findViewById<View>(R.id.clock_stop).visibility = View.VISIBLE
    }

    private fun refreshQueue() {
        val rows = PlayQueueStore.items()
        queueAdapter.submit(rows, PlayQueueStore.first)
        val loading = PlayQueueStore.loading
        val unavailable = PlayQueueStore.unavailable
        queueList.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        queueEmpty.setEmptyVisible(rows.isEmpty() && !loading && !unavailable)
        queueStatus.visibility = if (rows.isEmpty() && (loading || unavailable)) View.VISIBLE else View.GONE
        queueStatus.text = if (loading) "正在加载…" else "暂时无法读取播放列表"
        val canLike = MeService.me?.isMediaIdle() == false
        queueLike.isEnabled = canLike
        queueLike.alpha = if (canLike) 1f else .4f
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
        if (!wasVisible) {
            if (inlinePlayer == null) {
                playerPanel.revealTransportCard()
            } else {
                val target = playerPanel.layoutParams
                playerPanel.alpha = 0f
                playerPanel.scaleX = (inlinePlayer.width.toFloat() / target.width).coerceIn(.5f, 1f)
                playerPanel.scaleY = (inlinePlayer.height.toFloat() / target.height).coerceIn(.35f, 1f)
                playerPanel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).setDuration(240L).start()
            }
        }
        if (inlinePlayer == null) {
            scheduleOverlayAutoHide()
            scheduleRefresh()
        }
    }

    fun hide() {
        if (keepVisible) return
        handler.removeCallbacks(overlayAutoHideRunnable)
        if (playerOverlay.visibility != View.VISIBLE || playerExitAnimation != null) return
        TransitionManager.endTransitions(playerOverlay)
        if (playerPanel.visibility == View.VISIBLE) {
            val exit = playerPanel.dismissTransportCard(shiftDown = inlinePlayer == null) { finishHidingPlayerOverlay() }
            playerExitAnimation = exit
            exit.start()
        } else finishHidingPlayerOverlay()
    }

    private fun finishHidingPlayerOverlay() {
        playerExitAnimation = null
        playerOverlay.alpha = 0f
        playerOverlay.visibility = View.GONE
        closeQueue()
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
        if (overlayVisible && !isUserSeeking && !keepVisible && !queueOpen) {
            handler.postDelayed(overlayAutoHideRunnable, OVERLAY_AUTO_HIDE_MILLIS)
        }
    }

    // 播放面板可能盖住表盘字幕，用同一行标题显示回复，不干扰播放列表。
    fun refreshCaption() {
        if (isVisible && !queueOpen) refreshTitle()
    }

    private fun refreshTitle() {
        val title = XiaozhiCaption.currentLine ?: MeService.me.mediaPanelTitle(host.getString(R.string.clock_idle_title))
        setTextIfChanged(tvSongName, title)
    }

    private fun refresh() {
        if (queueOpen) return
        val service = MeService.me
        updateMusicProgress(service?.getPlaybackPosition(), service?.getPlaybackDuration() ?: 0)
        refreshTitle()
        val showPause = service?.shouldShowPauseIcon() == true
        if (playButton.isSelected != showPause) {
            playButton.isSelected = showPause
            // Use a direct vector so scaled selector children cannot inherit stale bounds.
            playButton.setImageResource(if (showPause) R.drawable.console_round_pause else R.drawable.console_round_play_arrow)
        }
        maybeShowQueueHint(tvSongName, service?.isMediaPlaying() == true)
        playButton.contentDescription = if (playButton.isSelected) "暂停" else "播放"
    }

    fun useFacePalette(palette: FaceOptions.Palette) {
        if (facePalette == palette) return
        facePalette = palette
        applyColors()
    }

    private fun applyColors() {
        val palette = facePalette
        val panelColor = palette?.card ?: host.smallClockPanelColor()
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
        val panelAlpha = when {
            queueOpen && inlinePlayer != null -> 255
            queueOpen -> 250
            palette != null -> 219
            else -> 242
        }
        val panelFill = ColorUtils.setAlphaComponent(panelColor, panelAlpha)
        val panelBackground = host.materialShape(panelFill, 28)
        val outlineColor = ColorUtils.blendARGB(panelColor, palette?.muted ?: host.colorRole(attr.colorOutline), .28f)
        panelBackground.setStroke(dp(1).toFloat(), outlineColor)

        tvSongName.setTextColor(songColor)
        ViewCompat.setBackground(tvSongName, host.materialStateLayer(Color.TRANSPARENT, songColor, 12))
        findViewById<TextView>(R.id.clock_queue_title).setTextColor(songColor)
        queueStatus.setTextColor(timeColor)
        queueEmpty.setHintColor(timeColor)
        listOf(queueBack, queueLike).forEach {
            it.styleIcon(secondaryFill, secondaryInk, 4)
            it.enlargeTransportGlyph(9)
        }
        queueAdapter.setPalette(songColor, secondaryFill, secondaryInk)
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
                id == R.id.btn_prev || id == R.id.btn_next -> if (largeScreen) 14 else 10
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
        if (overlayVisible && !queueOpen && playerExitAnimation == null && ViewCompat.isLaidOut(playerPanel) && !returningFromQueue) {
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
