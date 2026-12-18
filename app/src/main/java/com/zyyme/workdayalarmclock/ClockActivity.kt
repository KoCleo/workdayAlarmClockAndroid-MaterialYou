package com.zyyme.workdayalarmclock

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Animatable
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.session.MediaSessionCompat
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.R.attr
import com.google.android.material.color.DynamicColors
import com.zyyme.workdayalarmclock.camera.AmbientBrightnessController
import com.zyyme.workdayalarmclock.camera.FramebufferBitmapReaper
import com.zyyme.workdayalarmclock.camera.FramebufferFrameRenderer
import com.zyyme.workdayalarmclock.camera.FramebufferVideoRenderer
import com.zyyme.workdayalarmclock.xiaozhi.DoubleClickGate
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiAssistant
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiCaption

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 时钟
 */
class ClockActivity : ScreenShapeActivity() {
    companion object {
        @Volatile
        var me: ClockActivity? = null

        private const val HOUR_MILLIS = 60L * 60L * 1000L



    }

    var mediaSessionCompat: MediaSessionCompat? = null
    var mediaComponentName: ComponentName? = null
    @Volatile var isActivityStarted = false

    private var timeHandler: Handler = Handler()
    private var runnable: Runnable? = null
    private var timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    var isKeepScreenOn = false

    private var showMsgUntil = 0L
    private var lightTheme = false
    private var showSeconds = false

    /** 小智对话状态/字幕变化时立刻刷一下顶部条 */
    private val xiaozhiCaptionListener: () -> Unit = {
        runOnUiThread {
            val top = findViewById<TextView>(R.id.tv_top)
            val text = if (XiaozhiCaption.active) XiaozhiCaption.text else ""
            if (top.text.toString() != text) top.text = text
            updateLyricVisibility(top)
        }
    }

    private var returnPackage: String? = null

    private var showLyrics = false
    private var isVerticalLayout = false
    private fun isPortraitWindow(shape: ScreenOutline): Boolean =
        shape.height > shape.width || (shape.mode == ScreenMode.SQUARE && shape.height == shape.width)

    private var isRoundScreen = false

    private lateinit var playbackOverlay: ClockPlayerOverlay

    private var badgeMode = false
    private var badgeLightInk = true
    private var badgeToneGeneration = 0


    private var contentWidth = 0
    private var contentHeight = 0


    private lateinit var wallpaperView: ImageView
    private lateinit var wallpaperVideoView: CenterCropVideoSurfaceView
    private var wallpaperPlayer: MediaPlayer? = null
    private var wallpaperSurfaceReady = false
    private var videoWallpaperFile: File? = null
    private lateinit var wallpaperMaskView: View
    /** 当前是否真的有一张壁纸在显示（图片或视频），决定压暗遮罩要不要出来 */
    private var wallpaperLoaded = false
    private var wallpaperBitmap: Bitmap? = null
    private var framebufferOverlay: ImageView? = null
    private var framebufferBitmap: Bitmap? = null
    private var framebufferVideoView: FramebufferVideoSurfaceView? = null
    private var framebufferVideoContainer: FrameLayout? = null
    private val wallpaperQueue = ClockWallpaperQueue.forStyle(ClockStyle.FOREST)
    private val hourlyWallpaperRunnable = object : Runnable {
        override fun run() {
            if (isActivityStarted && isScreenInteractive()) {
                advanceAutoWallpaper()
            }
            scheduleHourlyWallpaperUpdates()
        }
    }

    fun showMsg(msg: String) {
        runOnUiThread {
            showMsgUntil = SystemClock.elapsedRealtime() + 3000
            findViewById<TextView>(R.id.tv_date).apply {
                text = msg
                visibility = View.VISIBLE
            }
        }
    }

    /**
     * 顶部歌词条的内容：这首歌有歌词就优先展示歌词，遇到空标记时保留上一句，
     * 只有这首歌完全没有歌词时才显示天气预警信息。
     */
    private fun lyricsBarText(position: Int?): String {
        if (XiaozhiCaption.active) return XiaozhiCaption.text
        val service = MeService.me ?: return ""
        if (showLyrics && service.hasLyrics()) {
            return service.getCurrentLyric(position).orEmpty()
        }
        return service.weatherAlText
    }

    internal fun refreshLyricsBar(position: Int? = MeService.me?.getPlaybackPosition()) {
        if (!::playbackOverlay.isInitialized) return
        val label = findViewById<TextView>(R.id.tv_top)
        setTextIfChanged(label, lyricsBarText(position))
        updateLyricVisibility(label)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        me = this
        MeSettings.ensureFlagsLoaded(this)
        lightTheme = MeSettings.isEnabled(this, MeSettings.KEY_WHITE)
        if (lightTheme) setTheme(R.style.Theme_Workday_Material_Light)
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        returnPackage = intent.getStringExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE)

        // 启动Go服务 如果App以特殊方式启动
        if (MeService.me == null) {
            startService(Intent(this, MeService::class.java))
        }

        // 可以显示在锁屏上
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        // 横屏flag 会根据重力自动选择时钟模式的横屏方向
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE && MeSettings.isEnabled(this, MeSettings.KEY_LANDSCAPE)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }


        setFullscreen()

        setContentView(R.layout.activity_clock)
//        mediaButtonReceiverInit()

        wallpaperView = findViewById(R.id.clock_wallpaper)
        wallpaperMaskView = findViewById(R.id.clock_wallpaper_mask)
        wallpaperVideoView = findViewById(R.id.clock_wallpaper_video)
        wallpaperVideoView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                wallpaperSurfaceReady = true
                startVideoWallpaper()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                wallpaperSurfaceReady = false
                releaseWallpaperPlayer()
            }
        })
        val tvTop = findViewById<TextView>(R.id.tv_top)
        val tvTime = findViewById<TextView>(R.id.tv_time)
        val tvDate = findViewById<TextView>(R.id.tv_date)
        val circularMusicProgress = findViewById<CircularMusicProgressView>(R.id.circular_music_progress)
        showLyrics = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS)
        badgeMode = MeSettings.isEnabled(this, MeSettings.KEY_BADGE_MODE)
        // Fit the lyric line to the horizontal chord at its actual height after each layout.
        listOf(tvTop, tvDate).forEach { label ->
            label.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitClockLabel(label) }
        }
        val tvMinutes = findViewById<TextView>(R.id.tv_minutes)
        val tvColon = findViewById<TextView>(R.id.tv_colon)
        tvColon.text = ":"
        val clockFont = ResourcesCompat.getFont(this, R.font.zyymeclock)
        listOf(tvTime, tvMinutes, tvColon).forEach { it.typeface = clockFont }

        // 播放器浮层、菜单和全屏手势
        playbackOverlay = ClockPlayerOverlay(this, findViewById(R.id.player_overlay),
            alignPortraitEdges = ::isPortraitWindow, useWidePortraitCard = { isVerticalLayout },
            onExit = { leaveClock(toConsole = true) }, onVisibilityChanged = ::updateBadgeChrome,
            onSeekPreview = { position ->
                MeService.me?.previewSeekPosition(position)
                refreshLyricsBar(MeService.me?.getPlaybackPosition())
            })
        setupClockGestures()
        // 亮/暗色按存下来的设置自己上色，跟主题的夜间模式解耦
        applyClockThemeColors()
        // 初次进入时应用保持亮屏设置
        if (MeSettings.isEnabled(this, MeSettings.KEY_DESK_KEEP_SCREEN_ON)) {
            applyKeepScreenOn(true)
        }

        applyClockTimeFormat()
        val rootLayout = findViewById<LinearLayout>(R.id.root_layout)
        rootLayout.post {
            // 延迟进行字体大小调整  初始化完后延时执行
            setFullScreenClock()
            // 保持亮屏flag
            if (intent.getBooleanExtra("keepOn", false)) {
                Log.d("intent", "收到keepOn")
                isKeepScreenOn = true
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // 清空
            intent.replaceExtras(Intent())

            // 计算一下实际的宽和高存起来
            MeService.me?.fbinfoX = rootLayout.width
            MeService.me?.fbinfoY = rootLayout.height
        }



        // 歌词播放时提高刷新频率，其余情况仍按秒刷新
        runnable = object : Runnable {
            override fun run() {
                val now = timeFormat.format(Date()).split(':')
                setTextIfChanged(tvTime, now[0])
                setTextIfChanged(tvMinutes, now[1])
                val spokenTime = "${now[0]}:${now[1]}"
                val digits = findViewById<View>(R.id.clock_digits)
                if (digits.contentDescription != spokenTime) digits.contentDescription = spokenTime
                val service = MeService.me
                val millis = service?.getPlaybackPosition()
                val duration = service?.getPlaybackDuration() ?: 0
                circularMusicProgress.setProgress(millis, duration)
                refreshLyricsBar(millis)
                if (SystemClock.elapsedRealtime() >= showMsgUntil) {
                    setTextIfChanged(tvDate, if (showSeconds) "${now[2]} 秒" else "")
                    tvDate.visibility = if (showSeconds && !badgeMode) View.VISIBLE else View.INVISIBLE
                }
                if (showLyrics && millis != null && service?.hasLyrics() == true) {
                    timeHandler.postDelayed(this, 250)
                } else {
                    timeHandler.postDelayed(this, 1000 - System.currentTimeMillis() % 1000)
                }
            }
        }

    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            returnPackage = intent.getStringExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE)
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        (wallpaperView.drawable as? Animatable)?.start()
        runnable?.let { timeHandler.post(it) }
        startVideoWallpaper()
        FramebufferFrameRenderer.requestLatestFrame()
    }

    override fun onStop() {
        confirmKey = KeyEvent.KEYCODE_UNKNOWN
        confirmClickGate.reset()
        timeHandler.removeCallbacks(confirmLongPress)
        timeHandler.removeCallbacks(confirmSingle)
        isActivityStarted = false
        (wallpaperView.drawable as? Animatable)?.stop()
        runnable?.let { timeHandler.removeCallbacks(it) }
        if (::playbackOverlay.isInitialized) playbackOverlay.dismissImmediately()
        releaseWallpaperPlayer()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        MeService.me?.restoreForeground()
        // NEXTWAKE 闹钟可能被系统清掉，每次恢复都补一次唤醒检查，Go 会去重并重新下发。
        // 闹钟响铃拉起这个界面时不能再补（keepOn 只有 ALARM 才会带），否则可能重复触发响铃
        val alarmLaunch = intent.getBooleanExtra("keepOn", false)
        if (!alarmLaunch) MeService.me?.requestNextWakeRefresh()
        showLyrics = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS)
        MeService.me?.syncLyricsSetting()
        setFullscreen()
        AmbientBrightnessController.applyLatestTo(window)
        XiaozhiCaption.addListener(xiaozhiCaptionListener)
        if (lightTheme != MeSettings.isEnabled(this, MeSettings.KEY_WHITE)) {
            recreate()
            return
        }
        val manualOrientation = MeSettings.getInt(this, ClockStyleSettingsActivity.CLOCK_ORIENTATION,
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        if (!MeSettings.isEnabled(this, MeSettings.KEY_LANDSCAPE) &&
            manualOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED && requestedOrientation != manualOrientation) {
            requestedOrientation = manualOrientation
        }
        onScreenOutlineChanged()
        applyClockTimeFormat()
        applyKeepScreenOn(MeSettings.isEnabled(this, MeSettings.KEY_DESK_KEEP_SCREEN_ON))
        val newBadgeMode = MeSettings.isEnabled(this, MeSettings.KEY_BADGE_MODE)
        if (badgeMode != newBadgeMode) {
            badgeMode = newBadgeMode
            onScreenOutlineChanged()
        }
        wallpaperView.post {
            loadClockWallpaper()
            scheduleHourlyWallpaperUpdates()
        }
    }

    override fun onBackPressed() {
        if (::playbackOverlay.isInitialized && playbackOverlay.handleBack()) return
        if (::playbackOverlay.isInitialized && playbackOverlay.isVisible) {
            playbackOverlay.hide()
            return
        }
        leaveClock()
    }

    /** 返回：有来源App就回来源，否则回main控制台 */
    private fun leaveClock(toConsole: Boolean = false) {
        if (!toConsole && !returnPackage.isNullOrBlank()) {
            if (!HomeLauncherActivity.revealPreviousTask(this, returnPackage) &&
                !HomeLauncherActivity.returnToPreviousApp(this, returnPackage)) moveTaskToBack(true)
            return
        }
        val intent: Intent = Intent(this, MainActivity::class.java)
        // 清除任务栈并创建新任务
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
    }

    private fun setFullScreenClock() {
        loadClockWallpaper()
        scheduleHourlyWallpaperUpdates()
        onScreenOutlineChanged()
    }

    override fun onScreenOutlineChanged() {
        val root = findViewById<LinearLayout>(R.id.root_layout)
        contentWidth = root.width
        contentHeight = root.height
        if (contentWidth <= 0 || contentHeight <= 0) return
        val shape = screenShape.geometry
        isRoundScreen = shape.mode == ScreenMode.ROUND
        val portraitDigits = if (shape.mode == ScreenMode.SQUARE) isPortraitWindow(shape)
            else contentHeight > contentWidth * 1.15f
        isVerticalLayout = !badgeMode && !isRoundScreen && (portraitDigits ||
            MeSettings.isEnabled(this, MeSettings.KEY_VERTICAL))
        val digits = findViewById<LinearLayout>(R.id.clock_digits)
        digits.orientation = if (isVerticalLayout) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        // Keep the custom font and emphasize only the hours in either orientation.
        findViewById<TextView>(R.id.tv_time).apply {
            paint.isFakeBoldText = true
            invalidate()
        }
        findViewById<View>(R.id.tv_colon).visibility = if (isVerticalLayout) View.GONE else View.VISIBLE
        val lyrics = findViewById<TextView>(R.id.tv_top)
        val date = findViewById<View>(R.id.tv_date)
        val balance = findViewById<View>(R.id.clock_label_balance)
        val lyricsHeight = maxOf(dp(32), lyrics.lineHeight + dp(6))
        val labelSpace = lyricsHeight + date.layoutParams.height
        val narrowLyrics = isPortraitWindow(shape) || isVerticalLayout
        val lyricsWidth = if (narrowLyrics) minOf(dp(220), (contentWidth * .72f).toInt()) else -1
        if (lyrics.layoutParams.height != lyricsHeight || lyrics.layoutParams.width != lyricsWidth) {
            lyrics.layoutParams = lyrics.layoutParams.apply { height = lyricsHeight; width = lyricsWidth }
        }
        if (balance.layoutParams.height != labelSpace) balance.layoutParams = balance.layoutParams.apply { height = labelSpace }
        listOf(lyrics, date).forEach(::fitClockLabel)
        root.gravity = if (badgeMode) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
        val oldBalanceVisibility = balance.visibility
        val balanceVisibility = if (badgeMode) View.GONE else View.VISIBLE
        if (oldBalanceVisibility != balanceVisibility) balance.visibility = balanceVisibility
        val size = if (badgeMode) minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 30f,
            resources.displayMetrics), contentWidth * .16f) else clockDigitSize(root, shape, isVerticalLayout, labelSpace)
        val shrink = MeSettings.getInt(this, MeSettings.KEY_CLOCK_SHRINK, 0).coerceIn(0, 10)
        val digitSize = if (badgeMode) size else size * (2f / (2f + shrink * .6f))
        listOf(R.id.tv_time, R.id.tv_colon, R.id.tv_minutes).forEach { id ->
            findViewById<TextView>(id).setTextSize(TypedValue.COMPLEX_UNIT_PX, digitSize)
        }
        val minute = findViewById<TextView>(R.id.tv_minutes)
        (minute.layoutParams as LinearLayout.LayoutParams).also {
            it.topMargin = if (isVerticalLayout) -(digitSize * .24f).toInt() else 0
            minute.layoutParams = it
        }
        val digitsHeight = findViewById<TextView>(R.id.tv_time).lineHeight + dp(2)
        val safeTop = if (badgeMode) shape.safeTop(dp(12), digitsHeight,
            (size * 3.7f).toInt(), dp(5)) else 0
        root.setSafePadding(dp(16), safeTop, dp(16), 0)
        updateBadgeChrome()
        applyClockThemeColors()
        playbackOverlay.fit()
        applyClockTimeFormat()
    }

    private fun fitClockLabel(label: View) {
        val shape = screenShape.geometry
        val inset = if (shape.curved && label.width > 0) {
            val safeInset = screenShape.horizontalBandInset(label.top, label.height, dp(6))
            val side = minOf(label.left, shape.width - label.right)
            (safeInset - side).coerceIn(0, (label.width - 1) / 2)
        } else 0
        label.setSafePadding(inset, 0, inset, 0)
    }

    /** Fit the clock font using its actual advance/line metrics, not a fixed fraction of the window width. */
    private fun clockDigitSize(root: LinearLayout, shape: ScreenOutline, stacked: Boolean, labelSpace: Int): Float {
        val hourPaint = android.text.TextPaint(findViewById<TextView>(R.id.tv_time).paint)
        val minutePaint = android.text.TextPaint(findViewById<TextView>(R.id.tv_minutes).paint)
        val colonPaint = android.text.TextPaint(findViewById<TextView>(R.id.tv_colon).paint)
        val metrics = android.graphics.Paint.FontMetricsInt()
        // The matching spacer above and the two label rows below keep the digits centered.
        val center = contentHeight / 2f
        val maxWidth = contentWidth - root.paddingLeft - root.paddingRight
        val maxHeight = (contentHeight - labelSpace * 2).coerceAtLeast(contentHeight / 2)
        fun pairWidth(paint: android.text.TextPaint): Float = ('0'..'9').maxOf { digit ->
            paint.measureText(digit.toString())
        } * 2f
        fun lineHeight(paint: android.text.TextPaint): Int {
            paint.getFontMetricsInt(metrics)
            return metrics.descent - metrics.ascent
        }
        fun fits(size: Float): Boolean {
            hourPaint.textSize = size
            minutePaint.textSize = size
            colonPaint.textSize = size
            val firstHeight = lineHeight(hourPaint)
            val lastHeight = lineHeight(minutePaint)
            val hourWidth = pairWidth(hourPaint) + size * .045f
            val minuteWidth = pairWidth(minutePaint)
            val overlap = if (stacked) (size * .24f).toInt() else 0
            val height = if (stacked) firstHeight + lastHeight - overlap else
                maxOf(firstHeight, lastHeight, lineHeight(colonPaint))
            if (height > maxHeight) return false
            val top = center - height / 2f
            val bottom = center + height / 2f
            fun bandFits(width: Float, start: Float, end: Float): Boolean = width + dp(2) <= maxWidth &&
                width <= shape.bandWidth(start - dp(2), end + dp(2), dp(7))
            return if (stacked) {
                bandFits(hourWidth, top, top + firstHeight) && bandFits(minuteWidth, bottom - lastHeight, bottom)
            } else {
                bandFits(hourWidth + colonPaint.measureText(":") + minuteWidth, top, bottom)
            }
        }
        var lower = 1
        var upper = maxOf(contentWidth, contentHeight)
        while (lower < upper) {
            val candidate = (lower + upper + 1) / 2
            if (fits(candidate.toFloat())) lower = candidate else upper = candidate - 1
        }
        return lower.toFloat()
    }

    private fun updateBadgeChrome() {
        val digits = findViewById<View>(R.id.clock_digits)
        // The badge time shares the top band with the transient controls.
        digits.visibility = if (badgeMode && playbackOverlay.isVisible) View.INVISIBLE else View.VISIBLE
        val progress = findViewById<CircularMusicProgressView>(R.id.circular_music_progress)
        progress.visibility = if (!badgeMode && isRoundScreen) View.VISIBLE else View.GONE
        if (badgeMode && SystemClock.elapsedRealtime() >= showMsgUntil) {
            findViewById<View>(R.id.tv_date).visibility = View.INVISIBLE
        }
        updateLyricVisibility()
        applyWallpaperMaskVisibility()
    }

    private fun applyWallpaperMaskVisibility() {
        val target = if (wallpaperLoaded && !badgeMode) View.VISIBLE else View.GONE
        if (wallpaperMaskView.visibility != target) wallpaperMaskView.visibility = target
    }

    private fun onClockTapped() = playbackOverlay.show()

    private fun updateLyricVisibility(view: TextView = findViewById(R.id.tv_top)) {
        val visible = view.text.isNotEmpty() && !(badgeMode && playbackOverlay.isVisible)
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    private fun openClockMenu() {
        playbackOverlay.hide()
        ClockStyleSettingsActivity.open(this, ClockStyle.FOREST)
    }

    private fun applyClockThemeColors() {
        val surface = colorRole(attr.colorSurface)
        val accent = smallClockAccent()
        val onSurface = colorRole(attr.colorOnSurface)
        val variant = colorRole(attr.colorOnSurfaceVariant)
        window.setBackgroundDrawable(ColorDrawable(surface))
        findViewById<TextView>(R.id.tv_time).setTextColor(onSurface)
        findViewById<TextView>(R.id.tv_minutes).setTextColor(accent)
        findViewById<TextView>(R.id.tv_colon).setTextColor(androidx.core.graphics.ColorUtils.blendARGB(surface, accent, .60f))
        findViewById<TextView>(R.id.tv_top).setTextColor(colorRole(attr.colorSecondary))
        findViewById<TextView>(R.id.tv_date).setTextColor(variant)
        applyBadgeTimeInk()
    }

    private fun applyClockTimeFormat() {
        showSeconds = MeSettings.isEnabled(this, MeSettings.KEY_SHOW_SECONDS)
        val use24 = MeSettings.isEnabled(this, MeSettings.KEY_T24, true)
        timeFormat = SimpleDateFormat(if (use24) "HH:mm:ss" else "h:mm:ss", Locale.getDefault())
    }

    private fun applyKeepScreenOn(enabled: Boolean) {
        isKeepScreenOn = enabled
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // ---------------- 整屏手势 ----------------

    private fun setupClockGestures() {
        val touchLayer = findViewById<View>(R.id.clock_touch_layer)
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // 小智启用时把单击延后到"确认不是双击"再执行，给双击唤醒让路；
                // 未启用时保持原来的零延迟
                if (MeSettings.xiaozhiEnabled) return false
                touchLayer.performClick()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!MeSettings.xiaozhiEnabled) return false
                touchLayer.performClick()
                return true
            }

            /** 双击：唤醒小智（会话中则打断重听） */
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val handled = XiaozhiAssistant.start()
                if (handled) MeService.me?.print2LogView("双击时间区 唤醒小智")
                return handled
            }

            /** 长按：熄屏 */
            override fun onLongPress(e: MotionEvent?) {
                lockScreen()
            }

            /** 上滑：打开菜单 */
            override fun onFling(
                e1: MotionEvent,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val diffY = e2.y - e1.y
                if (diffY < -100 && velocityY < -100) {
                    openClockMenu()
                    return true
                }
                return false
            }
        })
        touchLayer.setOnClickListener { onClockTapped() }
        touchLayer.isFocusable = true
        touchLayer.setOnTouchListener { _, event ->
            // 始终消费，保证所有事件都喂给 GestureDetector（双击才判得出来）
            detector.onTouchEvent(event)
            true
        }
    }

    private fun lockScreen() {
        val devicePolicyManager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminComponentName = ComponentName(this, MeDeviceAdminReceiver::class.java)
        if (devicePolicyManager.isAdminActive(adminComponentName)) {
            try {
                devicePolicyManager.lockNow()
            } catch (e: Exception) {
                showMsg("锁屏失败: ${e.message}")
            }
        }
    }

    // ---------------- 设置壁纸（和 DeskActivity 同一套文件） ----------------

    private fun scheduleHourlyWallpaperUpdates() {
        timeHandler.removeCallbacks(hourlyWallpaperRunnable)
        val remainder = System.currentTimeMillis() % HOUR_MILLIS
        val delay = (HOUR_MILLIS - remainder).coerceAtLeast(1000L)
        timeHandler.postDelayed(hourlyWallpaperRunnable, delay)
    }

    private fun isScreenInteractive(): Boolean {
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            powerManager.isInteractive
        } else {
            powerManager.isScreenOn
        }
    }

    private fun advanceAutoWallpaper() {
        wallpaperQueue.advance()
        loadClockWallpaper()
    }

    private fun loadClockWallpaper() {
        if (isFinishing) return
        hideClockWallpaper()
        val auto = wallpaperQueue.current()
        val selected = auto ?: savedClockWallpaper(filesDir)
        if (selected.extension.equals("mp4", ignoreCase = true)) {
            videoWallpaperFile = selected
            wallpaperVideoView.visibility = if (FramebufferFrameRenderer.isStreaming()) View.GONE else View.VISIBLE
            wallpaperLoaded = true
            applyWallpaperMaskVisibility()
            if (badgeMode) sampleBadgeVideoTone(selected)
            startVideoWallpaper()
            return
        }
        loadImageWallpaper(selected, auto != null)
    }

    private fun loadImageWallpaper(selected: File, fallbackToSaved: Boolean) {
        val width = wallpaperView.width.coerceAtLeast(resources.displayMetrics.widthPixels)
        val height = wallpaperView.height.coerceAtLeast(resources.displayMetrics.heightPixels)
        if (Build.VERSION.SDK_INT >= 28 && selected.extension.equals("gif", ignoreCase = true)) {
            val drawable = decodeAnimatedClockWallpaper(selected, width, height)
            if (drawable != null) {
                val lightText = decodeSampledFileSafely(selected, width, height)?.let { bitmap ->
                    try { DeskWallpaperTone.prefersLightText(bitmap, width, height, badgeBandFraction()) }
                    finally { bitmap.recycle() }
                } ?: true
                wallpaperView.setImageDrawable(drawable)
                wallpaperView.visibility = View.VISIBLE
                wallpaperBitmap?.recycle()
                wallpaperBitmap = null
                if (isActivityStarted) (drawable as Animatable).start()
                wallpaperLoaded = true
                if (badgeMode) {
                    badgeLightInk = lightText
                    applyBadgeTimeInk()
                }
                applyWallpaperMaskVisibility()
                return
            }
        }
        val bitmap = decodeSampledFileSafely(selected, width, height)
            ?: if (fallbackToSaved) {
                decodeSampledFileSafely(File(filesDir, "desk.jpg"), width, height)
            } else {
                null
            }

        if (bitmap == null) {
            hideClockWallpaper()
            return
        }

        val old = wallpaperBitmap
        wallpaperBitmap = bitmap
        wallpaperView.setImageBitmap(bitmap)
        wallpaperView.visibility = View.VISIBLE
        wallpaperLoaded = true
        if (badgeMode) {
            badgeLightInk = DeskWallpaperTone.prefersLightText(bitmap, width, height, badgeBandFraction())
            applyBadgeTimeInk()
        }
        applyWallpaperMaskVisibility()
        if (old != null && old !== bitmap && !old.isRecycled) old.recycle()
    }

    private fun applyBadgeTimeInk() {
        if (!badgeMode) return
        val ink = if (!wallpaperLoaded) colorRole(attr.colorOnSurface)
            else if (badgeLightInk) Color.WHITE else 0xFF303030.toInt()
        listOf(R.id.tv_time, R.id.tv_colon, R.id.tv_minutes, R.id.tv_date, R.id.tv_top).forEach {
            findViewById<TextView>(it).setTextColor(ink)
        }
    }

    private fun badgeBandFraction(): Double =
        (findViewById<View>(R.id.root_layout).paddingTop + dp(16)).toDouble() / contentHeight.coerceAtLeast(1)

    private fun sampleBadgeVideoTone(file: File) {
        val generation = badgeToneGeneration
        val width = wallpaperView.width.coerceAtLeast(resources.displayMetrics.widthPixels)
        val height = wallpaperView.height.coerceAtLeast(resources.displayMetrics.heightPixels)
        val band = badgeBandFraction()
        badgeLightInk = true
        applyBadgeTimeInk()
        Thread({
            val light = runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(file.absolutePath)
                    reader.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frame ->
                        try { DeskWallpaperTone.prefersLightText(frame, width, height, band) }
                        finally { frame.recycle() }
                    } ?: true
                } finally { reader.release() }
            }.getOrDefault(true)
            timeHandler.post {
                if (generation == badgeToneGeneration && badgeMode && !isFinishing) {
                    badgeLightInk = light
                    applyBadgeTimeInk()
                }
            }
        }, "badge-wallpaper-tone").start()
    }

    private fun hideClockWallpaper() {
        (wallpaperView.drawable as? Animatable)?.stop()
        badgeToneGeneration++
        releaseWallpaperPlayer()
        videoWallpaperFile = null
        wallpaperLoaded = false
        wallpaperVideoView.visibility = View.GONE
        wallpaperView.visibility = View.GONE
        wallpaperMaskView.visibility = View.GONE
        wallpaperView.setImageDrawable(null)
        wallpaperBitmap?.let { if (!it.isRecycled) it.recycle() }
        wallpaperBitmap = null
        applyBadgeTimeInk()
    }

    private fun startVideoWallpaper() {
        val file = videoWallpaperFile ?: return
        if (!isActivityStarted || isFinishing || FramebufferFrameRenderer.isStreaming()) return
        wallpaperVideoView.visibility = View.VISIBLE
        if (!wallpaperSurfaceReady || wallpaperPlayer != null) return
        try {
            val player = MediaPlayer()
            wallpaperPlayer = player
            player.setDisplay(wallpaperVideoView.holder)
            player.setVolume(0f, 0f)
            player.setOnVideoSizeChangedListener { _, width, height ->
                updateVideoWallpaperSize(width, height)
            }
            player.setOnPreparedListener {
                if (wallpaperPlayer === it && isActivityStarted) {
                    it.setVolume(0f, 0f)
                    updateVideoWallpaperSize(it.videoWidth, it.videoHeight)
                    it.start()
                }
            }
            player.setOnCompletionListener { it.seekTo(0) }
            player.setOnSeekCompleteListener {
                if (wallpaperPlayer === it && isActivityStarted) it.start()
            }
            player.setOnErrorListener { _, _, _ ->
                onVideoWallpaperFailed()
                true
            }
            player.setDataSource(file.absolutePath)
            player.prepareAsync()
        } catch (_: Exception) {
            onVideoWallpaperFailed()
        }
    }

    private fun updateVideoWallpaperSize(videoWidth: Int, videoHeight: Int) {
        wallpaperVideoView.setVideoSize(videoWidth, videoHeight)
    }

    private fun onVideoWallpaperFailed() {
        hideClockWallpaper()
        loadImageWallpaper(File(filesDir, "desk.jpg"), false)
        showMsg("视频壁纸播放失败")
    }

    private fun releaseWallpaperPlayer() {
        wallpaperPlayer?.apply {
            setOnPreparedListener(null)
            setOnCompletionListener(null)
            setOnSeekCompleteListener(null)
            setOnErrorListener(null)
            setOnVideoSizeChangedListener(null)
            release()
        }
        wallpaperPlayer = null
    }

    internal fun setFramebufferStreaming(active: Boolean) {
        if (active) {
            releaseWallpaperPlayer()
            wallpaperVideoView.visibility = View.GONE
            if (FramebufferVideoRenderer.isActive()) showFramebufferVideoView()
        } else {
            hideFramebufferVideoView()
            startVideoWallpaper()
        }
    }

    internal fun showFramebufferVideoView() {
        if (isFinishing) return
        val content = findViewById<FrameLayout>(android.R.id.content)
        // 黑色留边由外层容器负责，SurfaceView 只负责画面本身。
        val container = framebufferVideoContainer ?: FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            content.addView(this)
        }.also { framebufferVideoContainer = it }
        val view = framebufferVideoView ?: FramebufferVideoSurfaceView(this).apply {
            val self = this
            contentDescription = "电脑屏幕串流"
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { gravity = android.view.Gravity.CENTER }
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    FramebufferVideoRenderer.onSurfaceCreated(holder, self)
                }

                override fun surfaceChanged(
                    holder: SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int
                ) = Unit

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    FramebufferVideoRenderer.onSurfaceDestroyed(holder, self)
                }
            })
            container.addView(this)
        }
        framebufferVideoView = view
        container.visibility = View.VISIBLE
        view.visibility = View.VISIBLE
        view.post {
            val holder = view.holder
            if (FramebufferVideoRenderer.isActive() && holder.surface.isValid) {
                FramebufferVideoRenderer.onSurfaceCreated(holder, view)
            }
        }
    }

    internal fun hideFramebufferVideoView() {
        val container = framebufferVideoContainer
        framebufferVideoContainer = null
        framebufferVideoView = null
        (container?.parent as? android.view.ViewGroup)?.removeView(container)
    }

    internal fun showFramebufferFrame(bitmap: Bitmap): Bitmap? {
        if (FramebufferVideoRenderer.isActive()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        if (isFinishing) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        val content = findViewById<FrameLayout>(android.R.id.content)
        val overlay = framebufferOverlay ?: ImageView(this).apply {
            contentDescription = "电脑屏幕串流"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            content.addView(this)
        }.also { framebufferOverlay = it }
        val previous = framebufferBitmap
        framebufferBitmap = bitmap
        overlay.setImageBitmap(bitmap)
        return previous
    }

    internal fun hideFramebufferFrame() {
        hideFramebufferVideoView()
        framebufferOverlay?.let { overlay ->
            (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
            overlay.setImageDrawable(null)
        }
        framebufferOverlay = null
        val previous = framebufferBitmap
        framebufferBitmap = null
        FramebufferBitmapReaper.retire(previous)
    }

    private fun decodeSampledFileSafely(file: File, width: Int, height: Int): Bitmap? {
        return if (file.exists() && file.length() > 0L) {
            try {
                decodeSampledFile(file, width, height)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }

    private fun decodeSampledFile(file: File, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, width, height)
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun calculateSampleSize(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Int {
        var sample = 1
        while (sourceWidth / (sample * 2) >= width && sourceHeight / (sample * 2) >= height) {
            sample *= 2
        }
        return sample
    }

    private fun setTextIfChanged(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }

    private fun setFullscreen() {
        // 这个音箱刚需overscan，为了这个特殊处理一下
        if (Build.MODEL == "HPN_XH") {
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        } else {
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION         // 添加此行以隐藏导航栏
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)


            // 新版Android
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // false时按钮会显示到挖孔的区域
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).let { controller ->
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onDestroy() {
        isActivityStarted = false
        XiaozhiCaption.removeListener(xiaozhiCaptionListener)
//        mediaButtonReceiverDestroy()
        // 时间计时器回收
        timeHandler.removeCallbacks(hourlyWallpaperRunnable)
        if (runnable != null) {
            timeHandler.removeCallbacks(runnable!!)
        }
        hideFramebufferFrame()
        if (::wallpaperView.isInitialized) hideClockWallpaper()
//        stopService(Intent(this, MeService::class.java))
//        Toast.makeText(this, "${this.getString(R.string.app_name)} 在后台运行", Toast.LENGTH_SHORT).show()
        me = null
        super.onDestroy()
    }

    private val confirmClickGate = DoubleClickGate()
    private var confirmKey = KeyEvent.KEYCODE_UNKNOWN
    private val confirmSingle = Runnable {
        if (confirmClickGate.consumeSingle()) MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER)
    }
    private val confirmLongPress = Runnable {
        confirmKey = KeyEvent.KEYCODE_UNKNOWN
        confirmClickGate.reset()
        openClockMenu()
    }

    private fun handleClockConfirm(event: KeyEvent): Boolean {
        val aiEnabled = MeSettings.xiaozhiEnabled
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                timeHandler.removeCallbacks(confirmSingle)
                if (confirmClickGate.onDown(event.eventTime, aiEnabled) == DoubleClickGate.DownResult.DOUBLE) {
                    XiaozhiAssistant.start()
                } else {
                    confirmKey = event.keyCode
                    timeHandler.postDelayed(confirmLongPress, 900L)
                }
            }
            KeyEvent.ACTION_UP -> if (confirmKey == event.keyCode) {
                confirmKey = KeyEvent.KEYCODE_UNKNOWN
                timeHandler.removeCallbacks(confirmLongPress)
                if (!event.isCanceled) {
                    when (confirmClickGate.onUp(event.eventTime, aiEnabled, false)) {
                        DoubleClickGate.UpResult.IMMEDIATE -> MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER)
                        DoubleClickGate.UpResult.DEFER -> timeHandler.postDelayed(confirmSingle, 300L)
                        DoubleClickGate.UpResult.IGNORE -> Unit
                    }
                }
            }
        }
        return true
    }

    override fun dispatchKeyEvent(keyEvent: KeyEvent?): Boolean {
        if (keyEvent != null && (keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyEvent.keyCode == KeyEvent.KEYCODE_ENTER) && !KeyBindings.capturing &&
            (confirmKey != KeyEvent.KEYCODE_UNKNOWN || KeyBindings.actionOf(keyEvent.keyCode) == null) &&
            (confirmKey != KeyEvent.KEYCODE_UNKNOWN || !playbackOverlay.isVisible)) {
            return handleClockConfirm(keyEvent)
        }
        when (keyEvent?.action) {
            KeyEvent.ACTION_DOWN -> {
                if (MeService.me?.keyHandle(keyEvent.keyCode, true, keyEvent.repeatCount) == true) {
                    return true
                }
            }
            KeyEvent.ACTION_UP -> {
                if (MeService.me?.keyHandle(keyEvent.keyCode, false, keyEvent.repeatCount) == true) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(keyEvent)
    }

    /**
     * 初始化媒体按键监听
     * 是的，除了写个监听器还要超麻烦的初始化
     */
    private fun mediaButtonReceiverInit() {
        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        mediaComponentName = ComponentName(packageName, MeMediaButtonReceiver::class.java.name).apply {
            packageManager.setComponentEnabledSetting(
                this,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP
            )
            // Android 5.0
            if (Build.VERSION.SDK_INT >= 21) {
                mediaSessionCompat =
                    MediaSessionCompat(this@ClockActivity, "WorkdayAlarmClock", this, null).apply {
                        //指明支持的按键信息类型
                        setFlags(
                            MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
                        )

                        setCallback(object : MediaSessionCompat.Callback() {
                            override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
                                MeMediaButtonReceiver().onReceive(this@ClockActivity, mediaButtonEvent)
                                return true
                            }
                        }, Handler(Looper.getMainLooper()))
                        isActive = true
                    }

            } else {
                audioManager.registerMediaButtonEventReceiver(this)
            }
        }

    }

    /**
     * 销毁媒体按键监听
     */
    private fun mediaButtonReceiverDestroy() {
        val audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager ?: return
        // Android 5.0
        if (Build.VERSION.SDK_INT >= 21) {
            mediaSessionCompat?.let {
                it.setCallback(null)
                it.release()
            }
        } else {
            mediaComponentName?.let {
                audioManager.unregisterMediaButtonEventReceiver(it)
            }

        }
    }
}
