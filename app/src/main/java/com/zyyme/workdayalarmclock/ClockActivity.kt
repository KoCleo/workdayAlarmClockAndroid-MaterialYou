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
import android.provider.MediaStore
import android.provider.OpenableColumns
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
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import androidx.core.view.ViewCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.R.attr
import com.google.android.material.color.DynamicColors
import com.zyyme.workdayalarmclock.applist.AppListActivity
import com.zyyme.workdayalarmclock.camera.AmbientBrightnessController
import com.zyyme.workdayalarmclock.camera.FramebufferBitmapReaper
import com.zyyme.workdayalarmclock.camera.FramebufferFrameRenderer
import com.zyyme.workdayalarmclock.camera.FramebufferVideoRenderer
import com.zyyme.workdayalarmclock.xiaozhi.DoubleClickGate
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiAssistant
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiCaption

import java.io.File
import java.io.FileOutputStream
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

        private const val REQUEST_PICK_WALLPAPER = 201
        private const val REQUEST_CROP_WALLPAPER = 202

        /** 播放器遮罩无操作自动收起 */
        private const val TOP_ACTION_CIRCLE_INSET_DP = 5
        private const val PORTRAIT_TOP_ACTION_INSET_DP = 12
        private const val OVERLAY_AUTO_HIDE_MILLIS = 10_000L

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

    private var isUserSeeking = false

    // 播放器遮罩
    private lateinit var playerOverlay: FrameLayout
    private var playerExitAnimation: android.animation.ValueAnimator? = null
    private lateinit var playerPanel: LinearLayout
    private lateinit var tvSongName: TextView
    private lateinit var playButton: ImageView
    /** 时间层和播放器共用这一个计时器，超时一起收 */
    private val overlayAutoHideRunnable = Runnable { hideTransientUi() }

    private var badgeMode = false
    private var badgeLightInk = true
    private var badgeToneGeneration = 0

    private var screenReverseFlag = false

    private var contentWidth = 0
    private var contentHeight = 0

    private var pendingWallpaperUri: Uri? = null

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
    private val autoWallpaperDirectory = File("/sdcard/zyymeWallpaper")
    private var autoWallpaperFiles = emptyList<File>()
    private var autoWallpaperIndex = -1
    private var currentAutoWallpaper: File? = null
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
     * 顶部歌词条的内容：这首歌有歌词就一直走歌词（当前这句没字就空着），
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

    /**
     * 这首歌有歌词（哪怕当前这句没字），或者有天气预警信息时，顶部歌词条才占位。
     */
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
        setupPlayerOverlay()
        setupClockGestures()
        // 亮/暗色按存下来的设置自己上色，跟主题的夜间模式解耦
        applyClockThemeColors()
        // 初次进入时应用保持亮屏设置
        if (MeSettings.isEnabled(this, MeSettings.KEY_DESK_KEEP_SCREEN_ON)) {
            applyKeepScreenOn(true)
        }

        val musicSeekBar = findViewById<SeekBar>(R.id.sb_music_progress)
        val tvMusicPosition = findViewById<TextView>(R.id.tv_music_position)
        val tvMusicDuration = findViewById<TextView>(R.id.tv_music_duration)
        musicSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    tvMusicPosition.text = formatMusicTime(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                timeHandler.removeCallbacks(overlayAutoHideRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seekMusicTo(seekBar?.progress ?: 0)
                isUserSeeking = false
                scheduleOverlayAutoHide()
            }
        })
        musicSeekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                isUserSeeking = true
                timeHandler.removeCallbacks(overlayAutoHideRunnable)
                tvMusicPosition.text = formatMusicTime(musicSeekBar.progress)
                false
            } else if (event.action == KeyEvent.ACTION_UP && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                seekMusicTo(musicSeekBar.progress)
                isUserSeeking = false
                scheduleOverlayAutoHide()
                true
            } else {
                false
            }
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
                updateMusicProgress(musicSeekBar, tvMusicPosition, tvMusicDuration, millis, duration)
                circularMusicProgress.setProgress(millis, duration)
                if (playerOverlay.visibility == View.VISIBLE) updatePlayerOverlay()
                val lyric = lyricsBarText(millis)
                setTextIfChanged(tvTop, lyric)
                updateLyricVisibility(tvTop)
                if (SystemClock.elapsedRealtime() >= showMsgUntil) {
                    setTextIfChanged(tvDate, if (showSeconds) "${now[2]} 秒" else "")
                    tvDate.visibility = if (showSeconds && !badgeMode) View.VISIBLE else View.INVISIBLE
                }
                if (showLyrics && millis != null && service?.hasLyrics() == true &&
                    playerOverlay.visibility != View.VISIBLE) {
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
        runnable?.let { timeHandler.removeCallbacks(it) }
        if (::playerOverlay.isInitialized) TransitionManager.endTransitions(playerOverlay)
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
        if (::playerOverlay.isInitialized && playerOverlay.visibility == View.VISIBLE) {
            hideTransientUi()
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
        listOf(R.id.tv_time, R.id.tv_colon, R.id.tv_minutes).forEach { id ->
            findViewById<TextView>(id).setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        }
        val minute = findViewById<TextView>(R.id.tv_minutes)
        (minute.layoutParams as LinearLayout.LayoutParams).also {
            it.topMargin = if (isVerticalLayout) -(size * .24f).toInt() else 0
            minute.layoutParams = it
        }
        val digitsHeight = findViewById<TextView>(R.id.tv_time).lineHeight + dp(2)
        val safeTop = if (badgeMode) shape.safeTop(dp(12), digitsHeight,
            (size * 3.7f).toInt(), dp(5)) else 0
        root.setSafePadding(dp(16), safeTop, dp(16), 0)
        updateBadgeChrome()
        applyClockThemeColors()
        fitPlayerPanel()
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

    private fun fitPlayerPanel() {
        val shape = screenShape.geometry
        if (shape.width <= 0 || shape.height <= 0) return
        val overlay = playerPanel.layoutParams as FrameLayout.LayoutParams
        val left = findViewById<View>(R.id.clock_exit)
        val stop = findViewById<View>(R.id.clock_stop)
        val right = findViewById<View>(R.id.clock_menu)
        val landscape = shape.width > shape.height
        val topBand = screenShape.clockTopControlBand(smallClock = true)
        val alignEdges = isPortraitWindow(shape)
        val circleInset = dp(TOP_ACTION_CIRCLE_INSET_DP)
        val compact = shape.height < dp(330)
        val widePortrait = isVerticalLayout && contentHeight > dp(460)
        val maxWidth = if (alignEdges) shape.width - 2 * (topBand.safeInset + circleInset) else shape.width
        overlay.width = minOf(dp(if (widePortrait) 320 else 280), contentWidth - dp(16), maxWidth)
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
        screenShape.fitClockTopControls(left, stop, right, groupStopWithMenu = landscape,
            band = topBand, cardWidth = overlay.width.takeIf { alignEdges }, circleInset = circleInset,
            inwardOffset = dp(PORTRAIT_TOP_ACTION_INSET_DP))
    }

    // ---------------- 播放器遮罩 ----------------

    private fun setupPlayerOverlay() {
        playerOverlay = findViewById(R.id.player_overlay)
        playerPanel = findViewById(R.id.player_panel)
        // 面板本身吃掉点击，点面板外面才算"点空白"
        playerPanel.isClickable = true
        tvSongName = findViewById(R.id.tv_song_name)
        playButton = findViewById(R.id.btn_play)
        playerOverlay.setOnClickListener { hideTransientUi() }
        findViewById<View>(R.id.overlay_scrim).setOnClickListener {
            if (playerExitAnimation != null) showPlayerOverlay() else hideTransientUi()
        }
        bindPlayerButton(R.id.btn_prev, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        bindPlayerButton(R.id.btn_play, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        bindPlayerButton(R.id.btn_next, 2147483645)
        bindPlayerButton(R.id.clock_stop, KeyEvent.KEYCODE_MEDIA_STOP)
        findViewById<View>(R.id.clock_exit).setOnClickListener { leaveClock(toConsole = true) }
        findViewById<View>(R.id.clock_menu).setOnClickListener { openClockMenu() }
    }

    private fun bindPlayerButton(id: Int, keyCode: Int) {
        findViewById<View>(id).setOnClickListener {
            MeService.me?.keyHandleAction(keyCode)
            scheduleOverlayAutoHide()
        }
    }

    private fun showPlayerOverlay() {
        if (!::playerOverlay.isInitialized) return
        updatePlayerOverlay()
        val wasVisible = playerOverlay.visibility == View.VISIBLE && playerExitAnimation == null
        playerExitAnimation?.cancel()
        playerExitAnimation = null
        playerOverlay.alpha = 1f
        playerOverlay.visibility = View.VISIBLE
        updateBadgeChrome()
        fitPlayerPanel()
        if (!wasVisible) playerPanel.revealTransportCard()
        updateLyricVisibility()
        scheduleOverlayAutoHide()
    }

    private fun hideTransientUi() = hidePlayerOverlay()

    private fun updateBadgeChrome() {
        val digits = findViewById<View>(R.id.clock_digits)
        // The badge time shares the top band with the transient controls.
        digits.visibility = if (badgeMode && playerOverlay.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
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

    private fun onClockTapped() = showPlayerOverlay()

    private fun hidePlayerOverlay() {
        if (!::playerOverlay.isInitialized) return
        timeHandler.removeCallbacks(overlayAutoHideRunnable)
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
        updateBadgeChrome()
    }

    private fun updateLyricVisibility(view: TextView = findViewById(R.id.tv_top)) {
        val cardVisible = playerOverlay.visibility == View.VISIBLE && playerPanel.visibility == View.VISIBLE
        val visible = view.text.isNotEmpty() && !cardVisible
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    private fun scheduleOverlayAutoHide() {
        if (!::playerOverlay.isInitialized) return
        timeHandler.removeCallbacks(overlayAutoHideRunnable)
        val overlayVisible = playerOverlay.visibility == View.VISIBLE
        if (overlayVisible && !isUserSeeking) {
            timeHandler.postDelayed(overlayAutoHideRunnable, OVERLAY_AUTO_HIDE_MILLIS)
        }
    }

    private fun updatePlayerOverlay() {
        val service = MeService.me
        setTextIfChanged(tvSongName, service.mediaPanelTitle(getString(R.string.clock_idle_title)))
        val showPause = service?.shouldShowPauseIcon() == true
        if (playButton.isSelected != showPause) {
            playButton.isSelected = showPause
            // Use a direct vector so scaled selector children cannot inherit stale bounds.
            playButton.setImageResource(if (showPause) R.drawable.console_round_pause else R.drawable.console_round_play_arrow)
        }
        playButton.contentDescription = if (playButton.isSelected) "暂停" else "播放"
    }

    private fun openClockMenu() {
        hideTransientUi()
        val navigation = "快捷入口"
        val display = "时钟与显示"
        val wallpaper = "壁纸"
        fun setting(label: String, key: String, default: Boolean = false, detail: String? = null) = MaterialMenuEntry(
            0, display, label, detail = detail, checked = MeSettings.isEnabled(this, key, default), settingKey = key)
        val rows = mutableListOf(
            MaterialMenuEntry(2, navigation, "应用列表"),
            MaterialMenuEntry(3, display, "旋转屏幕"),
            setting("亮色主题", MeSettings.KEY_WHITE),
            setting("显示歌词", MeSettings.KEY_LYRICS),
            setting("显示秒", MeSettings.KEY_SHOW_SECONDS),
            setting("24 小时制", MeSettings.KEY_T24, true),
            setting("保持亮屏", MeSettings.KEY_DESK_KEEP_SCREEN_ON),
            setting("电子徽章模式", MeSettings.KEY_BADGE_MODE, detail = "全屏展示背景图片／视频。"),
            MaterialMenuEntry(4, wallpaper, "设置壁纸"),
        )
        if (listAutoWallpaperFiles().size > 1) rows += MaterialMenuEntry(5, wallpaper, "下一张壁纸")
        MaterialMenuActivity.open(this, "小屏时钟菜单", rows, lightTheme)
    }

    private fun applyClockThemeColors() {
        val surface = colorRole(attr.colorSurface)
        val primary = colorRole(attr.colorPrimary)
        val onSurface = colorRole(attr.colorOnSurface)
        val buttonColor = ContextCompat.getColor(this, R.color.small_clock_button)
        val songColor = ContextCompat.getColor(this, R.color.small_clock_song_title)
        val buttonInk = ContextCompat.getColor(this, R.color.small_clock_button_ink)
        val variant = colorRole(attr.colorOnSurfaceVariant)
        window.setBackgroundDrawable(ColorDrawable(surface))
        findViewById<TextView>(R.id.tv_time).setTextColor(onSurface)
        findViewById<TextView>(R.id.tv_minutes).setTextColor(primary)
        findViewById<TextView>(R.id.tv_colon).setTextColor(androidx.core.graphics.ColorUtils.blendARGB(surface, primary, .46f))
        findViewById<TextView>(R.id.tv_top).setTextColor(primary)
        findViewById<TextView>(R.id.tv_date).setTextColor(variant)
        applyBadgeTimeInk()
        tvSongName.setTextColor(songColor)
        findViewById<TextView>(R.id.tv_music_position).setTextColor(songColor)
        findViewById<TextView>(R.id.tv_music_duration).setTextColor(songColor)
        ViewCompat.setBackground(playerPanel, materialShape(ContextCompat.getColor(this, R.color.small_clock_player_surface), 28))
        findViewById<WaveSeekBar>(R.id.sb_music_progress).apply {
            activeColor = buttonColor
            trackColor = 0x80C4E69E.toInt()
        }
        listOf(R.id.clock_exit, R.id.clock_stop, R.id.clock_menu, R.id.btn_play, R.id.btn_prev, R.id.btn_next).forEach { id ->
            val icon = findViewById<ImageView>(id)
            val topAction = id == R.id.clock_exit || id == R.id.clock_stop || id == R.id.clock_menu
            icon.styleIcon(buttonColor, buttonInk, when {
                topAction -> TOP_ACTION_CIRCLE_INSET_DP
                id == R.id.btn_play -> 0
                else -> 3
            })
            icon.enlargeTransportGlyph(when {
                topAction -> 11
                id == R.id.btn_play -> 7
                else -> 8
            })
        }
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

    private fun rotateScreen() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT && !screenReverseFlag) {
            screenReverseFlag = true
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        } else if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && !screenReverseFlag) {
            screenReverseFlag = true
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        } else if (resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT && screenReverseFlag) {
            // 重载会自动 screenReverseFlag = false
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            // 重载会自动 screenReverseFlag = false
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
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

    private fun chooseWallpaper() {
        Toast.makeText(this, "将图片或MP4视频放到内置存储的zyymeWallpaper中可每小时随机轮换", Toast.LENGTH_LONG).show()
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            Intent.ACTION_OPEN_DOCUMENT
        } else {
            Intent.ACTION_GET_CONTENT
        }
        val intent = Intent(action).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            type = "*/*"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/mp4"))
            }
        }
        startActivityForResult(intent, REQUEST_PICK_WALLPAPER)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == MaterialMenuActivity.REQUEST) {
            if (resultCode == Activity.RESULT_OK) when (data?.getIntExtra(MaterialMenuActivity.ACTION, 0)) {
                2 -> startActivity(Intent(this, AppListActivity::class.java).apply {
                    putExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE, returnPackage)
                })
                3 -> rotateScreen()
                4 -> chooseWallpaper()
                5 -> advanceAutoWallpaper()
            }
            return
        }
        if (requestCode == REQUEST_PICK_WALLPAPER && resultCode == Activity.RESULT_OK) {
            val source = data?.data ?: return
            pendingWallpaperUri = source
            if (isMp4Wallpaper(source)) {
                saveWallpaperUri(source, isVideo = true)
            } else {
                val mimeType = contentResolver.getType(source)
                if (mimeType?.startsWith("video/") == true) {
                    Toast.makeText(this, "视频壁纸仅支持MP4格式", Toast.LENGTH_LONG).show()
                    pendingWallpaperUri = null
                    return
                }
                tryCropWallpaper(source)
            }
        } else if (requestCode == REQUEST_CROP_WALLPAPER && resultCode == Activity.RESULT_OK) {
            val cropped = File(cacheDir, "desk_crop.jpg")
            if (cropped.exists() && cropped.length() > 0L) {
                saveWallpaperFile(cropped)
            } else {
                pendingWallpaperUri?.let { saveWallpaperUri(it) }
            }
        }
    }

    private fun tryCropWallpaper(source: Uri) {
        val cropped = File(cacheDir, "desk_crop.jpg")
        if (cropped.exists()) cropped.delete()
        val output = FileProvider.getUriForFile(this, "$packageName.fileprovider", cropped)
        val cropIntent = Intent("com.android.camera.action.CROP").apply {
            setDataAndType(source, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            putExtra("crop", "true")
            putExtra("aspectX", resources.displayMetrics.widthPixels)
            putExtra("aspectY", resources.displayMetrics.heightPixels)
            putExtra("scale", true)
            putExtra("return-data", false)
            putExtra(MediaStore.EXTRA_OUTPUT, output)
            putExtra("outputFormat", "JPEG")
        }
        val handlers = packageManager.queryIntentActivities(cropIntent, 0)
        if (handlers.isEmpty()) {
            saveWallpaperUri(source)
            return
        }
        handlers.forEach {
            grantUriPermission(
                it.activityInfo.packageName,
                output,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        try {
            startActivityForResult(cropIntent, REQUEST_CROP_WALLPAPER)
        } catch (_: Exception) {
            saveWallpaperUri(source)
        }
    }

    private fun isMp4Wallpaper(source: Uri): Boolean {
        if (contentResolver.getType(source).equals("video/mp4", ignoreCase = true)) return true
        val displayName = try {
            contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        return (displayName ?: source.lastPathSegment).orEmpty().endsWith(".mp4", ignoreCase = true)
    }

    private fun saveWallpaperUri(source: Uri, isVideo: Boolean = false) {
        Thread {
            try {
                val target = File(filesDir, if (isVideo) "desk.mp4" else "desk.jpg")
                val temporary = File(filesDir, "${target.name}.tmp")
                val input = contentResolver.openInputStream(source)
                    ?: throw IllegalStateException("无法读取选择的壁纸")
                input.use {
                    FileOutputStream(temporary).use { output -> input.copyTo(output) }
                }
                check(temporary.renameTo(target)) { "无法保存壁纸" }
                File(filesDir, if (isVideo) "desk.jpg" else "desk.mp4").delete()
                timeHandler.post { onWallpaperSaved() }
            } catch (e: Exception) {
                timeHandler.post { Toast.makeText(this, "壁纸设置失败：${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun saveWallpaperFile(source: File) {
        Thread {
            try {
                val target = File(filesDir, "desk.jpg")
                source.inputStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                File(filesDir, "desk.mp4").delete()
                timeHandler.post { onWallpaperSaved() }
            } catch (e: Exception) {
                timeHandler.post { Toast.makeText(this, "壁纸设置失败：${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun onWallpaperSaved() {
        pendingWallpaperUri = null
        loadClockWallpaper()
        Toast.makeText(this, "壁纸已设置", Toast.LENGTH_SHORT).show()
    }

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

    private fun listAutoWallpaperFiles(): List<File> {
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

    private fun advanceAutoWallpaper() {
        val files = listAutoWallpaperFiles()
        if (files.isEmpty()) {
            autoWallpaperFiles = emptyList()
            autoWallpaperIndex = -1
            currentAutoWallpaper = null
            loadClockWallpaper()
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
        loadClockWallpaper()
    }

    private fun selectAutoWallpaper(): File? {
        val files = listAutoWallpaperFiles()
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

    private fun loadClockWallpaper() {
        if (isFinishing) return
        hideClockWallpaper()
        val auto = selectAutoWallpaper()
        val savedVideo = File(filesDir, "desk.mp4")
        val selected = auto ?: savedVideo.takeIf { it.isFile } ?: File(filesDir, "desk.jpg")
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

    private fun updateMusicProgress(
        seekBar: SeekBar,
        positionView: TextView,
        durationView: TextView,
        position: Int?,
        duration: Int
    ) {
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
                .addTarget(R.id.clock_exit).addTarget(R.id.clock_menu)
            val fade = Fade().addTarget(seekBar).addTarget(times)
            val reveal = TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
                .addTransition(bounds).addTransition(fade)
                .setDuration(240L)
                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            TransitionManager.beginDelayedTransition(playerOverlay, reveal)
        }
        seekBar.visibility = visibility
        times.visibility = visibility
        if (overlayVisible) fitPlayerPanel()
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
        timeHandler.removeCallbacks(overlayAutoHideRunnable)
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
            (confirmKey != KeyEvent.KEYCODE_UNKNOWN || playerOverlay.visibility != View.VISIBLE)) {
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
