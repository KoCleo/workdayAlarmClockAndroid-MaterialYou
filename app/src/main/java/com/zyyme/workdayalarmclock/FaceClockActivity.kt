package com.zyyme.workdayalarmclock

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.util.TypedValue
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiCaption

class FaceClockActivity : CountdownActivity() {
    companion object {
        private const val STYLE = "face_style"
        internal var visible: FaceClockActivity? = null
            private set

        internal fun intent(context: Context, style: ClockStyle) =
            Intent(context, FaceClockActivity::class.java).putExtra(STYLE, style.name)
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var backdrop: GlassBackdrop
    private val songCover = SongCover(this, ::refreshBackdrop)
    private var glass = false
    private lateinit var face: FaceClockView
    private lateinit var lyrics: ClockLyricView
    private var lyricsEnabled = false
    private lateinit var playbackOverlay: ClockPlayerOverlay
    private var style = ClockStyle.DYNAMIC
    private var alarm = false
    private var resumed = false
    private var sound: SoundPool? = null
    private var sample = 0
    private var sampleLoaded = false
    private val clockTicker = object : ClockTicker(handler) {
        override fun onTick(time: Long, initial: Boolean) {
            face.updateTime(time)
            if (!initial && sampleLoaded) sound?.play(sample, .24f, .24f, 0, 0, 1f)
        }
    }
    private val xiaozhiCaptionListener: () -> Unit = {
        runOnUiThread {
            if (resumed) {
                refreshLyricsBar()
                playbackOverlay.refreshCaption()
            }
        }
    }
    private val lyricTick = object : Runnable {
        override fun run() {
            if (!resumed) return
            refreshLyricsBar()
            val playingWithLyrics = MeService.me?.let { it.isMediaPlaying() && it.hasLyrics() } == true
            handler.postDelayed(this, if (playingWithLyrics) 250L else 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        style = ClockStyle.fromName(savedInstanceState?.getString(STYLE))?.takeIf { it.isExtraFace } ?: intentStyle()
        alarm = savedInstanceState?.getBoolean(DeskActivity.EXTRA_ALARM_MODE)
            ?: intent.getBooleanExtra(DeskActivity.EXTRA_ALARM_MODE, false)
        if (MeService.me == null) startService(Intent(this, MeService::class.java))
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        if (alarm) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        val frame = FrameLayout(this)
        backdrop = GlassBackdrop(this)
        frame.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        face = FaceClockView(this)
        frame.addView(face, FrameLayout.LayoutParams(-1, -1))
        lyrics = ClockLyricView(this).apply {
            id = R.id.face_lyrics
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            visibility = View.INVISIBLE
        }
        frame.addView(lyrics, FrameLayout.LayoutParams(1, 1))
        val controls = layoutInflater.inflate(R.layout.clock_player_overlay, frame, false) as FrameLayout
        frame.addView(controls)
        setContentView(frame)
        playbackOverlay = ClockPlayerOverlay(this, controls,
            alignPortraitEdges = ::isPortraitWindow,
            useWidePortraitCard = { isPortraitWindow(screenShape.geometry) },
            onExit = { leave(toConsole = true) }, onStopPlayback = ::endAlarm,
            onVisibilityChanged = ::refreshLyricsBar,
            onSeekPreview = { position ->
                MeService.me?.previewSeekPosition(position)
                refreshLyricsBar()
            })
        bindGestures()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        style = intentStyle()
        alarm = intent.getBooleanExtra(DeskActivity.EXTRA_ALARM_MODE, false)
        if (alarm) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        if (resumed) {
            applyOptions()
            if (alarm) playbackOverlay.show(keepVisible = true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STYLE, style.name)
        outState.putBoolean(DeskActivity.EXTRA_ALARM_MODE, alarm)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        visible = this
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        MeService.me?.restoreForeground()
        if (!alarm) {
            MeService.me?.requestNextWakeRefresh()
            MeUpdater.resumePendingInstall(this)
        }
        com.zyyme.workdayalarmclock.camera.AmbientBrightnessController.applyLatestTo(window)
        applyOptions()
        lyricsEnabled = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS)
        MeService.me?.syncLyricsSetting()
        XiaozhiCaption.addListener(xiaozhiCaptionListener)
        lyricTick.run()
        fullscreen()
        if (alarm) playbackOverlay.show(keepVisible = true)
    }

    override fun onPause() {
        resumed = false
        XiaozhiCaption.removeListener(xiaozhiCaptionListener)
        songCover.clear()
        backdrop.clear()
        clockTicker.stop()
        handler.removeCallbacks(lyricTick)
        playbackOverlay.dismissImmediately()
        releaseSound()
        super.onPause()
    }

    override fun onStop() {
        if (visible === this) visible = null
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) fullscreen()
    }

    override fun onScreenOutlineChanged() {
        if (!::face.isInitialized) return
        face.updateOutline(screenShape.geometry)
        fitLyrics()
        playbackOverlay.fit()
    }

    override fun onBackPressed() {
        if (::playbackOverlay.isInitialized && playbackOverlay.handleBack()) return
        if (!alarm && playbackOverlay.isVisible) playbackOverlay.hide()
        else leave(toConsole = false)
    }

    internal fun endAlarm() {
        if (!alarm) return
        alarm = false
        if (::playbackOverlay.isInitialized) playbackOverlay.resumeAutoHide()
    }

    private fun isPortraitWindow(shape: ScreenOutline): Boolean =
        shape.height > shape.width || (shape.mode == ScreenMode.SQUARE && isPortraitDisplay())

    private fun intentStyle() = ClockStyle.fromName(intent.getStringExtra(STYLE))?.takeIf { it.isExtraFace } ?: ClockStyle.DYNAMIC

    private fun applyOptions() {
        val orientation = if (FaceOptions.enabled(this, style, FaceOptions.LANDSCAPE))
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (requestedOrientation != orientation) requestedOrientation = orientation
        if (FaceOptions.enabled(this, style, FaceOptions.AWAKE)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val palette = FaceOptions.palette(this, style)
        face.configure(style, palette)
        glass = palette.glass
        onSongCoverChanged()
        refreshBackdrop()
        lyrics.setTextColor(palette.ink)
        playbackOverlay.useFacePalette(palette)
        val ticking = style == ClockStyle.ANALOG && FaceOptions.enabled(this, style, FaceOptions.TICK)
        if (ticking && sound == null) loadSound() else if (!ticking) releaseSound()
        clockTicker.interval = if (ticking || FaceOptions.enabled(this, style, FaceOptions.SECONDS) ||
            FaceOptions.choice(this, style, FaceOptions.OLED) != 0) 1000L else 60_000L
        clockTicker.start()
    }

    internal fun onSongCoverChanged() {
        if (resumed) songCover.sync(style == ClockStyle.DYNAMIC)
    }

    private fun refreshBackdrop() {
        val cover = songCover.bitmap
        face.hasCover = cover != null
        backdrop.show(glass, cover)
    }

    internal fun refreshLyricsBar() {
        if (!resumed || !::lyrics.isInitialized) return
        val service = MeService.me
        val caption = XiaozhiCaption.currentLine
        val frame = if (caption == null && lyricsEnabled && service != null) {
            service.getCurrentLyricFrame(service.getPlaybackPosition())
        } else null
        val line = caption ?: frame?.text.orEmpty().substringBefore('\n')
        lyrics.showLine(line, frame)
        val hasLine = line.isNotEmpty()
        val target = if (hasLine && !playbackOverlay.isVisible) View.VISIBLE else View.INVISIBLE
        if (lyrics.visibility != target) lyrics.visibility = target
        val reserveLyricBand = caption != null || (lyricsEnabled && service?.shouldShowLyrics() == true)
        face.setLyricBandTop(if (reserveLyricBand) (lyrics.layoutParams as FrameLayout.LayoutParams).topMargin else null)
    }

    private fun fitLyrics() {
        val shape = screenShape.geometry
        val height = (lyrics.lineHeight + dp(5)).coerceAtMost(shape.height)
        val edge = dp(8)
        val desiredWidth = minOf(dp(280), (shape.width * .69f).toInt())
        val top = shape.safeTop(shape.height - height - edge, height, desiredWidth, edge)
        val width = minOf(desiredWidth, shape.bandWidth(top.toFloat(), (top + height).toFloat(), edge))
        lyrics.layoutParams = FrameLayout.LayoutParams(width.coerceAtLeast(1), height,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = top }
        refreshLyricsBar()
    }

    @Suppress("DEPRECATION")
    private fun loadSound() {
        val pool = SoundPool(1, AudioManager.STREAM_MUSIC, 0)
        sound = pool
        pool.setOnLoadCompleteListener { owner, id, status ->
            if (sound === owner && sample == id) sampleLoaded = status == 0
        }
        sample = pool.load(this, R.raw.face_tick, 1)
    }

    private fun releaseSound() {
        sound?.release()
        sound = null
        sampleLoaded = false
    }

    private fun fullscreen() {
        if (Build.VERSION.SDK_INT >= 19) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    private fun bindGestures() {
        face.setOnClickListener { playbackOverlay.show(keepVisible = alarm) }
        face.isFocusable = true
        ViewCompat.replaceAccessibilityAction(face, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            "打开表盘设置") { _, _ -> openFaceSettings(); true }
        val gesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean = face.performClick()
            override fun onFling(first: MotionEvent, last: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (!isClockMenuSwipe(first, last)) return false
                openFaceSettings()
                return true
            }
        })
        face.setOnTouchListener { _, event -> gesture.onTouchEvent(event) }
    }

    private fun openFaceSettings() = ClockStyleSettingsActivity.open(this, style)

    private fun leave(toConsole: Boolean) {
        val previous = intent.getStringExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE)
        if (!toConsole && !previous.isNullOrBlank()) {
            if (!HomeLauncherActivity.revealPreviousTask(this, previous) &&
                !HomeLauncherActivity.returnToPreviousApp(this, previous)) moveTaskToBack(true)
        } else {
            MainActivity.returnToConsole(this)
        }
    }
}
