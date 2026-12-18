package com.zyyme.workdayalarmclock

import android.app.Activity
import com.google.android.material.color.DynamicColors
import com.google.android.material.R.attr
import androidx.core.content.res.ResourcesCompat
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Animatable
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.zyyme.workdayalarmclock.applist.AppListActivity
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
import kotlin.math.roundToInt

/**
 * 大屏时钟模式
 * 触屏音箱桌面时钟模式
 */
class DeskActivity : ScreenShapeActivity() {
    companion object {
        @Volatile
        var me: DeskActivity? = null

        const val EXTRA_ALARM_MODE = "deskAlarmMode"


        private const val HOUR_MILLIS = 60L * 60L * 1000L
        private const val CONFIRM_LONG_PRESS_DELAY_MS = 900L

    }

    private val handler = Handler(Looper.getMainLooper())
    private var returnPackage: String? = null
    private val fullscreenRestoreRunnable = Runnable {
        if (!isFinishing) setFullscreen()
    }
    @Volatile var isActivityStarted = false
    private var slotValues = IntArray(4)

    private lateinit var wallpaperView: ImageView
    private lateinit var wallpaperVideoView: CenterCropVideoSurfaceView
    private var wallpaperPlayer: MediaPlayer? = null
    private var wallpaperSurfaceReady = false
    private var videoWallpaperFile: File? = null
    private lateinit var framebufferOverlay: ImageView
    private lateinit var overlayContainer: View
    private lateinit var transport: FrameLayout
    private lateinit var lyricsHost: FrameLayout
    private var showTopControls = false
    private lateinit var maskView: View
    private lateinit var grid: LinearLayout
    private lateinit var timePanel: LinearLayout
    private lateinit var playerPanel: LinearLayout
    private lateinit var queueOverlay: ClockPlayerOverlay
    lateinit var lyricsView: TextView
    private lateinit var todoView: TextView
    private lateinit var pinnedAppsView: HorizontalScrollView
    private lateinit var pinnedAppsRow: LinearLayout
    /** 当前已经画出来的置顶应用，没变化就不重建，避免每次回到桌面都闪一下 */
    private var pinnedAppsKey: List<String>? = null
    private var pinnedAppsLoadGeneration = 0
    private lateinit var timeView: TextView
    private lateinit var dateView: TextView
    private val clockInkBounds = android.graphics.Rect()
    private lateinit var echoRowView: View
    private lateinit var echoView: TextView
    private lateinit var progressView: SeekBar
    private lateinit var positionView: TextView
    private lateinit var durationView: TextView
    private lateinit var controlsView: View
    private lateinit var progressTimesView: View
    private lateinit var prevButton: ImageButton
    private lateinit var playButton: ImageButton
    private lateinit var nextButton: ImageButton
    private lateinit var alarmStopButton: Button

    private var wallpaperBitmap: Bitmap? = null
    private var useLightWallpaperText = true
    private var wallpaperToneGeneration = 0
    private var sampledVideoWallpaper: File? = null
    private var sampledVideoTone: Boolean? = null
    private var framebufferBitmap: Bitmap? = null
    private lateinit var framebufferVideoView: FramebufferVideoSurfaceView
    private lateinit var framebufferVideoContainer: FrameLayout
    private var framebufferStreaming = false
    private val hideTransportRunnable = Runnable { setTopControlsVisible(false) }
    private val wallpaperQueue = ClockWallpaperQueue.forStyle(ClockStyle.DESK)
    private var isUserSeeking = false
    private var systemNavigationDialogCount = 0
    private var confirmKeyDownCode = 0
    private var confirmKeyLongPressTriggered = false
    private val confirmKeyLongPressRunnable = Runnable {
        if (confirmKeyDownCode == 0 || confirmKeyLongPressTriggered) return@Runnable
        confirmKeyLongPressTriggered = true
        showDeskMenu()
    }

    // 小智：DPAD Center 双击唤醒（长按仍是菜单）
    private val xiaozhiClickGate = DoubleClickGate(300L)
    private var xiaozhiPressConsumed = false
    private var pendingCenterClickRunnable: Runnable? = null
    private val xiaozhiCaptionListener: () -> Unit = {
        handler.post {
            if (XiaozhiCaption.active && loadLyricsPosition() == LYRICS_NONE && ::echoView.isInitialized) {
                // 用户把歌词条关掉了，退化成信息条显示
                echoView.text = XiaozhiCaption.text
            } else {
                applyLyricsBarText(MeService.me?.getPlaybackPosition())
            }
        }
    }
    private var lyricsRefreshScheduled = false
    private var lyricsEnabled = false
    var alarmMode = false
    var isKeepScreenOn = false

    private var timeFormat = SimpleDateFormat("h:mm:ss", Locale.CHINA)
    private val dateFormat = SimpleDateFormat("M月d日 E", Locale.CHINA)
    private val weatherDateFormat = SimpleDateFormat("M月d日 E", Locale.CHINA)

    private val refreshRunnable = object : Runnable {
        override fun run() {
            val service = MeService.me
            val position = service?.getPlaybackPosition()
            if (lyricsEnabled && position != null) {
                applyLyricsBarText(position)
                handler.postDelayed(this, 250L)
            } else {
                lyricsRefreshScheduled = false
                applyLyricsBarText(position)
            }
        }
    }

    private fun ensureLyricsRefresh(position: Int?) {
        if (position != null && lyricsEnabled) {
            if (!lyricsRefreshScheduled) {
                lyricsRefreshScheduled = true
                handler.post(refreshRunnable)
            }
        } else {
            if (lyricsRefreshScheduled) {
                lyricsRefreshScheduled = false
                handler.removeCallbacks(refreshRunnable)
            }
            // 没有在播放时也要刷新，天气预警信息才能按“有字就显示”的逻辑显示/收起
            applyLyricsBarText(position)
        }
    }

    /**
     * 歌词条的内容：这首歌有歌词就优先展示歌词，遇到空标记时保留上一句，
     * 只有这首歌完全没有歌词时才显示天气预警信息。
     * 双语歌词在服务解析歌词文本时已经用换行拼接；单语歌词保持原样。
     */
    private fun lyricsBarText(position: Int?): String {
        if (XiaozhiCaption.active) return XiaozhiCaption.text
        val service = MeService.me ?: return ""
        if (lyricsEnabled && service.hasLyrics()) {
            return service.getCurrentLyric(position).orEmpty()
        }
        return service.weatherAlText
    }

    private fun applyLyricsBarText(position: Int?) {
        val text = lyricsBarText(position)
        if (lyricsView.text.toString() != text) lyricsView.text = text
        // 常驻占位与否只看这首歌有没有歌词，跟当前这句有没有字无关，所以主动刷新一次布局
        updateLyricsLayout()
    }

    private val nonLyricsRefreshRunnable = object : Runnable {
        override fun run() {
            val now = Date()
            val service = MeService.me
            // 保留天气请求对服务启动时 writer 尚未就绪的重试；壁纸轮换由整点任务单独调度。
            service?.requestWeatherIfNeeded()
            service?.requestTodoIfNeeded()
            setTextIfChanged(timeView, timeFormat.format(now))
            val weather = service?.weatherText.orEmpty()
            val date = if (weather.isEmpty()) {
                dateFormat.format(now)
            } else {
                "${weatherDateFormat.format(now)} $weather"
            }
            setTextIfChanged(dateView, date)
            setTextIfChanged(echoView, service.mediaPanelTitle(getString(R.string.clock_idle_title)))
            val position = service?.getPlaybackPosition()
            ensureLyricsRefresh(position)
            val playing = service?.isMediaPlaying() == true
            updateProgress(position, service?.getPlaybackDuration() ?: 0, playing)
            if (!alarmMode && !queueOverlay.isVisible) ClockPlayerOverlay.maybeShowQueueHint(echoView, playing)
            handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L)
        }
    }

    private val hourlyUpdateRunnable = object : Runnable {
        override fun run() {
            if (isActivityStarted && isScreenInteractive()) {
                MeService.me?.requestWeatherIfNeeded()
                MeService.me?.requestTodoIfNeeded()
                advanceAutoWallpaper()
            }
            scheduleHourlyUpdates()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        me = this
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        MeSettings.ensureFlagsLoaded(this)
        returnPackage = intent.getStringExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE)

        if (MeService.me == null) {
            startService(Intent(this, MeService::class.java))
        }
        showAboveLockScreen()

        setFullscreen()
        setContentView(R.layout.activity_desk)
        bindViews()
        configureClockFormat()
        loadSlotSettings()
        bindActions()
        applyMask()
        applyTextStyle()
        lyricsEnabled = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS)

        grid.post {
            loadWallpaper()
            sizePanels()
            applyConfiguredLayout()
                handleIntent(intent)

            // 计算一下实际的宽和高存起来
            val content = findViewById<View>(android.R.id.content)
            MeService.me?.fbinfoX = content.width
            MeService.me?.fbinfoY = content.height
        }
        scheduleHourlyUpdates()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            returnPackage = intent.getStringExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE)
            grid.post { handleIntent(intent) }
        }
        restoreFullscreenAfterTransition()
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        (wallpaperView.drawable as? Animatable)?.start()
        handler.post(nonLyricsRefreshRunnable)
        startVideoWallpaper()
        setFramebufferStreaming(FramebufferFrameRenderer.isStreaming())
        FramebufferFrameRenderer.requestLatestFrame()
    }

    override fun onStop() {
        isActivityStarted = false
        (wallpaperView.drawable as? Animatable)?.stop()
        handler.removeCallbacks(nonLyricsRefreshRunnable)
        handler.removeCallbacks(refreshRunnable)
        lyricsRefreshScheduled = false
        if (::queueOverlay.isInitialized) queueOverlay.dismissImmediately()
        setTopControlsVisible(false)
        releaseWallpaperPlayer()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        MeService.me?.restoreForeground()
        // NEXTWAKE 闹钟可能被系统清掉，每次恢复都补一次唤醒检查，Go 会去重并重新下发。
        // 闹钟响铃拉起这个界面时不能再补，否则可能重复触发响铃
        val alarmLaunch = alarmMode || intent.getBooleanExtra(EXTRA_ALARM_MODE, false)
        if (!alarmLaunch) MeService.me?.requestNextWakeRefresh()
        lyricsEnabled = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS)
        todoView.text = MeService.me?.todoText.orEmpty()
        configureClockFormat()
        loadSlotSettings()
        applyMask()
        applyTextStyle()
        // 从应用列表回来时置顶可能变了
        refreshPinnedApps()
        updatePlaybackButton(MeService.me?.shouldShowPauseIcon() == true)
        grid.post {
            sizePanels()
            applyConfiguredLayout()
            if (alarmMode) showAlarmControls(true) else setTopControlsVisible(false)
        }
        MeService.me?.syncLyricsSetting()
        MeService.me?.requestWeatherIfNeeded()
        MeService.me?.requestTodoIfNeeded()
        scheduleHourlyUpdates()
        applyDefaultKeepScreenOn()
        restoreFullscreenAfterTransition()
        AmbientBrightnessController.applyLatestTo(window)
        XiaozhiCaption.addListener(xiaozhiCaptionListener)
        if (XiaozhiCaption.active) xiaozhiCaptionListener.invoke()
    }

    fun showEcho(message: String) {
        runOnUiThread {
            if (::echoView.isInitialized) echoView.text = message
        }
    }

    /**
     * 天气预警信息变了，歌词条要重新按“有字就显示”的逻辑展开或收起。
     */
    fun refreshLyricsBar() {
        runOnUiThread {
            if (!::lyricsView.isInitialized) return@runOnUiThread
            applyLyricsBarText(MeService.me?.getPlaybackPosition())
        }
    }

    fun updateTodoText(message: String) {
        runOnUiThread {
            if (::todoView.isInitialized && todoView.text.toString() != message) {
                todoView.text = message
                todoView.scrollTo(0, 0)
            }
        }
    }

    private fun bindViews() {
        wallpaperView = findViewById(R.id.desk_wallpaper)
        wallpaperVideoView = findViewById(R.id.desk_wallpaper_video)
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
        framebufferOverlay = findViewById(R.id.desk_framebuffer)
        framebufferVideoContainer = findViewById(R.id.desk_framebuffer_video)
        framebufferVideoView = findViewById(R.id.desk_framebuffer_texture)
        setupFramebufferVideoView()
        overlayContainer = findViewById(R.id.desk_overlay_container)
        transport = findViewById(R.id.desk_transport)
        lyricsHost = findViewById(R.id.desk_lyrics_host)
        maskView = findViewById(R.id.desk_mask)
        grid = findViewById(R.id.desk_grid)
        timePanel = findViewById(R.id.desk_time_panel)
        playerPanel = findViewById(R.id.desk_player_panel)
        lyricsView = findViewById(R.id.desk_lyrics)
        todoView = findViewById(R.id.desk_todo)
        todoView.movementMethod = ScrollingMovementMethod()
        pinnedAppsView = findViewById(R.id.desk_pinned_apps)
        pinnedAppsRow = findViewById(R.id.desk_pinned_apps_row)
        // 确认键在 desk 上是播放控制，图标只走触摸，不参与按键焦点（滚动容器默认会抢焦点，只能在代码里关）
        pinnedAppsView.isFocusable = false
        lyricsView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateLyricsLayout()
            }
        })
        timeView = findViewById<TextView>(R.id.desk_time).apply { typeface = ResourcesCompat.getFont(this@DeskActivity, R.font.zyymeclock) }
        dateView = findViewById(R.id.desk_date)
        timePanel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignDateToTime() }
        echoRowView = findViewById(R.id.desk_echo_row)
        echoView = findViewById(R.id.desk_echo)
        val root = findViewById<androidx.constraintlayout.widget.ConstraintLayout>(R.id.desk_root)
        val queueRoot = layoutInflater.inflate(R.layout.clock_player_overlay, root, false) as FrameLayout
        root.addView(queueRoot)
        queueOverlay = ClockPlayerOverlay(this, queueRoot, alignPortraitEdges = { false },
            useWidePortraitCard = { false }, onExit = {}, inlinePlayer = playerPanel,
            onSeekPreview = { position ->
                MeService.me?.previewSeekPosition(position)
                refreshLyricsBar()
            })
        echoView.setOnClickListener { if (!alarmMode) queueOverlay.openQueue() }
        echoView.isFocusable = true
        progressView = findViewById(R.id.desk_progress)
        positionView = findViewById(R.id.desk_position)
        durationView = findViewById(R.id.desk_duration)
        controlsView = findViewById(R.id.desk_controls)
        progressTimesView = findViewById(R.id.desk_progress_times)
        prevButton = findViewById(R.id.desk_prev)
        playButton = findViewById(R.id.desk_play)
        nextButton = findViewById(R.id.desk_next)
        alarmStopButton = findViewById(R.id.desk_alarm_stop)
    }

    private fun bindActions() {
        framebufferOverlay.setOnClickListener { setTopControlsVisible(true) }
        findViewById<View>(R.id.desk_exit).setOnClickListener { returnToMain(toConsole = true) }
        findViewById<View>(R.id.desk_stop).setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_STOP)
            scheduleTransportHide()
        }
        prevButton.setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            scheduleTransportHide()
        }
        playButton.setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            scheduleTransportHide()
        }
        nextButton.setOnClickListener {
            MeService.me?.keyHandleAction(2147483645)
            scheduleTransportHide()
        }
        alarmStopButton.setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_STOP)
            showAlarmControls(false)
        }

        progressView.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    positionView.text = formatMusicTime(progress)
                    MeService.me?.previewSeekPosition(progress)
                    refreshLyricsBar()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                handler.removeCallbacks(hideTransportRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val target = seekBar?.progress ?: 0
                MeService.me?.previewSeekPosition(target)
                MeService.me?.seekPlaybackTo(target)
                refreshLyricsBar()
                isUserSeeking = false
                scheduleTransportHide()
            }
        })
        progressView.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_UP) {
                MeService.me?.previewSeekPosition(progressView.progress)
                MeService.me?.seekPlaybackTo(progressView.progress)
                refreshLyricsBar()
                isUserSeeking = false
                scheduleTransportHide()
                true
            } else {
                isUserSeeking = true
                handler.removeCallbacks(hideTransportRunnable)
                false
            }
        }

        todoView.setOnClickListener {
            todoView.text = "正在刷新..."
            todoView.scrollTo(0, 0)
            MeService.me?.refreshTodoNow()
        }

        val longClickListener = View.OnLongClickListener {
            showDeskMenu()
            true
        }
        val menuTrigger = findViewById<View>(R.id.desk_menu_trigger)
        val menuGestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean = menuTrigger.performClick()

            override fun onLongPress(e: MotionEvent) { menuTrigger.performLongClick() }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (MeSettings.xiaozhiEnabled) XiaozhiAssistant.start() else lockScreenIfPermitted()
                return true
            }
        })
        menuTrigger.setOnClickListener { setTopControlsVisible(!showTopControls) }
        menuTrigger.isFocusable = true
        menuTrigger.setOnLongClickListener(longClickListener)
        menuTrigger.setOnTouchListener { _, event ->
            menuGestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun openAppList() {
        startActivity(Intent(this, AppListActivity::class.java).apply {
            putExtra(HomeLauncherActivity.EXTRA_RETURN_PACKAGE, returnPackage)
        })
    }

    private fun showDeskMenu() {
        setTopControlsVisible(false)
        ClockStyleSettingsActivity.open(this, ClockStyle.DESK, light = !useLightWallpaperText)
    }

    private fun returnToMain(toConsole: Boolean = false) {
        if (!toConsole && !returnPackage.isNullOrBlank()) {
            if (!HomeLauncherActivity.revealPreviousTask(this, returnPackage) &&
                !HomeLauncherActivity.returnToPreviousApp(this, returnPackage)) moveTaskToBack(true)
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
    }

    private fun loadSlotSettings() {
        slotValues = loadDeskSlots(this)
    }

    private fun applyConfiguredLayout() {
        if (alarmMode) return
        removeFromParent(timePanel)
        removeFromParent(playerPanel)
        removeFromParent(lyricsView)
        removeFromParent(todoView)
        removeFromParent(pinnedAppsView)

        applyLyricsLayout()

        slotValues.forEachIndexed { slot, content ->
            when (content) {
                CONTENT_TIME -> addPanelToSlot(timePanel, slot, true)
                CONTENT_PLAYER -> addPlayerToSlot(slot)
                CONTENT_TODO -> addPanelToSlot(todoView, slot)
                CONTENT_PINNED_APPS -> addPinnedAppsToSlot(slot)
            }
        }
    }


    private class PinnedApp(val packageName: String, val name: String, val icon: Drawable)

    /**
     * 置顶应用小组件：大小跟着内容走（图标和名称区域是固定大小的），贴着所在的角，
     * 最宽占满这个角的格子，再多就横向滑动。
     */
    private fun addPinnedAppsToSlot(slot: Int) {
        slotFrames()[slot].addView(
            pinnedAppsView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                panelGravity(slot)
            )
        )
    }

    /**
     * 直接读应用列表的置顶记录，不另外维护一份列表。
     */
    private fun refreshPinnedApps() {
        if (CONTENT_PINNED_APPS !in slotValues) return
        val generation = ++pinnedAppsLoadGeneration
        val pinned = getSharedPreferences(StartupAppHelper.PREFS_NAME, MODE_PRIVATE)
            .getStringSet(StartupAppHelper.KEY_PINNED_APPS, emptySet())
            .orEmpty()
            .toSet()
        // 读图标比较慢，放到后台线程
        Thread {
            val apps = try {
                loadPinnedApps(pinned)
            } catch (_: Exception) {
                emptyList<PinnedApp>()
            }
            handler.post {
                if (generation == pinnedAppsLoadGeneration && !isFinishing) showPinnedApps(apps)
            }
        }.start()
    }

    private fun loadPinnedApps(pinned: Set<String>): List<PinnedApp> {
        if (pinned.isEmpty()) return emptyList()
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        // 和应用列表一样按名称排序；打开时是按包名打开的，所以同一个包只留一个入口
        return packageManager.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName in pinned }
            .map { it to it.loadLabel(packageManager).toString() }
            .sortedBy { it.second }
            .distinctBy { it.first.activityInfo.packageName }
            .map { (info, name) ->
                val icon = try {
                    info.loadIcon(packageManager)
                } catch (_: RuntimeException) {
                    packageManager.defaultActivityIcon
                }
                PinnedApp(info.activityInfo.packageName, name, icon)
            }
    }

    private fun showPinnedApps(apps: List<PinnedApp>) {
        val key = apps.map { "${it.packageName}\n${it.name}" }
        if (key == pinnedAppsKey) return
        pinnedAppsKey = key

        pinnedAppsRow.removeAllViews()
        val appListLongClickListener = View.OnLongClickListener {
            openAppList()
            true
        }
        if (apps.isEmpty()) {
            val padding = (resources.displayMetrics.density * 8f).toInt()
            pinnedAppsRow.addView(TextView(this).apply {
                text = "应用列表里还没有置顶应用"
                textSize = 14f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setPadding(padding, padding, padding, padding)
                setOnClickListener { openAppList() }
                setOnLongClickListener(appListLongClickListener)
                isFocusable = false
            })
        } else {
            val inflater = LayoutInflater.from(this)
            apps.forEach { app ->
                val item = inflater.inflate(R.layout.item_desk_pinned_app, pinnedAppsRow, false)
                item.findViewById<ImageView>(R.id.desk_pinned_app_icon).setImageDrawable(app.icon)
                item.findViewById<TextView>(R.id.desk_pinned_app_name).text = app.name
                item.contentDescription = app.name
                item.setOnClickListener { openPinnedApp(app.packageName) }
                item.setOnLongClickListener(appListLongClickListener)
                pinnedAppsRow.addView(item)
            }
        }
        pinnedAppsView.scrollTo(0, 0)
        applyPinnedAppsTextStyle()
    }

    private fun openPinnedApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "应用无法打开", Toast.LENGTH_SHORT).show()
            // 多半是被卸载了，重新读一遍
            refreshPinnedApps()
            return
        }
        try {
            startActivity(launchIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "应用打开失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyPinnedAppsTextStyle() {
        if (!::pinnedAppsRow.isInitialized) return
        val light = useLightWallpaperText || framebufferStreaming
        val color = if (light) Color.WHITE else Color.BLACK
        for (index in 0 until pinnedAppsRow.childCount) {
            val child = pinnedAppsRow.getChildAt(index)
            val label = child as? TextView
                ?: child.findViewById<TextView>(R.id.desk_pinned_app_name)
                ?: continue
            label.setTextColor(color)
            if (light) {
                label.setShadowLayer(4f, 1f, 1f, Color.argb(210, 0, 0, 0))
            } else {
                label.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
    }

    private fun addPanelToSlot(panel: View, slot: Int, alignTime: Boolean = false) {
        val width = ((grid.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) -
            grid.paddingLeft - grid.paddingRight).coerceAtLeast(2) / 2
        val height = if (alignTime) {
            val usableHeight = (screenShape.geometry.height - grid.paddingTop - grid.paddingBottom)
                .takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            minOf(dp(184), (usableHeight * .40f).toInt()).coerceAtLeast(1)
        } else minOf(dp(160), (resources.displayMetrics.heightPixels * .30f).toInt())
        val horizontalGravity = if (slot % 2 == 0) Gravity.START else Gravity.END
        val gravity = panelGravity(slot)
        if (alignTime) {
            timePanel.gravity = horizontalGravity or Gravity.BOTTOM
            timeView.gravity = horizontalGravity or Gravity.BOTTOM
            dateView.gravity = horizontalGravity or (if (slot >= 2) Gravity.BOTTOM else Gravity.TOP)
        } else if (panel === todoView) {
            todoView.gravity = horizontalGravity or (if (slot < 2) Gravity.TOP else Gravity.BOTTOM)
        }
        panel.setPadding(0, 0, 0, 0)
        slotFrames()[slot].addView(panel, FrameLayout.LayoutParams(width, height, gravity))
    }

    private fun panelGravity(slot: Int): Int {
        val horizontalGravity = if (slot % 2 == 0) Gravity.START else Gravity.END
        return horizontalGravity or (if (slot < 2) Gravity.TOP else Gravity.BOTTOM)
    }

    private fun loadLyricsPosition(): Int =
        MeSettings.getInt(this, MeSettings.KEY_DESK_LYRICS_POSITION, LYRICS_ADAPTIVE)

    private fun applyLyricsLayout() {
        val position = loadLyricsPosition()
        if (position == LYRICS_NONE) {
            lyricsView.visibility = View.GONE
            return
        }
        val upperSlotOccupied = slotValues[0] != CONTENT_NONE || slotValues[1] != CONTENT_NONE
        val shape = screenShape.geometry
        val lineHeight = lyricsView.lineHeight * lyricsView.maxLines + lyricsView.paddingTop + lyricsView.paddingBottom
        val preferredTop = if (upperSlotOccupied) (shape.height - lineHeight) / 2 else dp(12)
        val desiredWidth = minOf((shape.rx * 1.2f).toInt(), dp(220))
        val top = shape.safeTop(preferredTop, lineHeight, desiredWidth, dp(6))
        val inset = if (shape.curved) maxOf(dp(8), screenShape.horizontalBandInset(top, lineHeight, dp(6))) else dp(24)
        val params = FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = top
            leftMargin = inset
            rightMargin = inset
        }
        if (lyricsView.parent != lyricsHost) lyricsHost.addView(lyricsView, params) else lyricsView.layoutParams = params
        updateLyricsLayout()
    }

    private fun updateLyricsLayout() {
        if (!::lyricsHost.isInitialized || !::lyricsView.isInitialized) return
        val target = if (loadLyricsPosition() != LYRICS_NONE && lyricsView.text.isNotEmpty()) View.VISIBLE else View.GONE
        if (lyricsView.visibility != target) lyricsView.visibility = target
    }

    private fun slotFrames(): List<FrameLayout> = listOf(
        findViewById(R.id.desk_top_left),
        findViewById(R.id.desk_top_right),
        findViewById(R.id.desk_bottom_left),
        findViewById(R.id.desk_bottom_right)
    )

    private fun removeFromParent(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    override fun onScreenOutlineChanged() {
        if (::queueOverlay.isInitialized && queueOverlay.isQueueOpen) {
            OneShotPreDrawListener.add(grid) {
                if (queueOverlay.isQueueOpen) queueOverlay.fit()
            }
        }
        sizePanels()
        if (alarmMode) showAlarmControls(true) else {
            applyConfiguredLayout()
            setTopControlsVisible(showTopControls)
        }
    }

    private fun sizePanels() {
        val shape = screenShape.geometry
        if (shape.width <= 0) return
        val height = shape.height
        val width = shape.width
        var top = dp(12)
        var bottom = (height * .09f).toInt()
        var horizontal = (width * .04f).toInt().coerceIn(dp(12), dp(32))
        if (shape.curved) {
            top = shape.safeTop(top, (height * .23f).toInt(), (width * .72f).toInt(), dp(5))
            val edge = shape.safeTop(height - bottom - dp(48), dp(48), (width * .72f).toInt(), dp(5))
            bottom = (height - edge - dp(48)).coerceAtLeast(0)
            horizontal = maxOf(horizontal, screenShape.horizontalBandInset(top, (height - top - bottom).coerceAtLeast(0), dp(5)))
        }
        val controlsEnd = screenShape.fitClockTopControls(findViewById(R.id.desk_exit), findViewById(R.id.desk_stop))
        if (slotValues.take(2).any { it != CONTENT_NONE }) top = maxOf(top, controlsEnd + dp(4))
        grid.setSafePadding(horizontal, top, horizontal, bottom)
    }

    fun showAlarmControls(enabled: Boolean) {
        if (enabled && ::queueOverlay.isInitialized && queueOverlay.isVisible) queueOverlay.dismissImmediately()
        alarmMode = enabled
        echoRowView.visibility = if (enabled) View.GONE else View.VISIBLE
        controlsView.visibility = if (enabled) View.GONE else View.VISIBLE
        progressView.visibility = View.GONE
        progressTimesView.visibility = View.GONE
        alarmStopButton.visibility = if (enabled) View.VISIBLE else View.GONE

        removeFromParent(playerPanel)
        if (enabled) {
            val width = (resources.displayMetrics.widthPixels * 0.4f).toInt()
            val height = (resources.displayMetrics.heightPixels * 0.32f).toInt()
            val configuredPlayerSlot = slotValues.indexOf(CONTENT_PLAYER)
            val alarmSlot = if (configuredPlayerSlot >= 0) configuredPlayerSlot else 3
            playerPanel.animate().cancel()
            playerPanel.alpha = 1f
            playerPanel.translationY = 0f
            playerPanel.scaleX = 1f
            playerPanel.scaleY = 1f
            playerPanel.setPadding(0, 0, 0, 0)
            val shape = screenShape.geometry
            if (shape.curved) {
                val lp = FrameLayout.LayoutParams(-2, -2)
                shape.fitCard(lp, shape.height - dp(68), dp(52), dp(210), minOf(shape.width / 2, dp(145)), dp(8))
                // An independent host keeps the alarm control present while the normal transport is hidden.
                findViewById<FrameLayout>(R.id.desk_alarm_host).addView(playerPanel, lp)
            } else slotFrames()[alarmSlot].addView(
                playerPanel,
                FrameLayout.LayoutParams(width, height, panelGravity(alarmSlot))
            )
        } else {
            applyConfiguredLayout()
        }
        setTopControlsVisible(false)
    }

    private fun handleIntent(source: Intent) {
        if (source.getBooleanExtra("keepOn", false)) {
            applyKeepScreenOnState(true)
        }
        if (source.getBooleanExtra(EXTRA_ALARM_MODE, false)) {
            showAlarmControls(true)
        }
    }

    private fun applyDefaultKeepScreenOn() {
        if (!alarmMode) applyKeepScreenOnState(MeSettings.isEnabled(this, MeSettings.KEY_DESK_KEEP_SCREEN_ON))
    }

    private fun applyKeepScreenOnState(enabled: Boolean) {
        isKeepScreenOn = enabled
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun scheduleHourlyUpdates() {
        handler.removeCallbacks(hourlyUpdateRunnable)
        val remainder = System.currentTimeMillis() % HOUR_MILLIS
        val delay = (HOUR_MILLIS - remainder).coerceAtLeast(1000L)
        handler.postDelayed(hourlyUpdateRunnable, delay)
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
        loadWallpaper()
    }

    private fun loadWallpaper() {
        (wallpaperView.drawable as? Animatable)?.stop()
        wallpaperToneGeneration++
        releaseWallpaperPlayer()
        videoWallpaperFile = null
        wallpaperVideoView.visibility = View.GONE
        wallpaperView.visibility = View.VISIBLE
        val auto = wallpaperQueue.current()
        val custom = auto ?: savedClockWallpaper(filesDir)
        if (custom.extension.equals("mp4", ignoreCase = true)) {
            videoWallpaperFile = custom
            wallpaperView.setImageDrawable(null)
            wallpaperBitmap?.let { if (!it.isRecycled) it.recycle() }
            wallpaperBitmap = null
            wallpaperVideoView.visibility = if (FramebufferFrameRenderer.isStreaming()) View.GONE else View.VISIBLE
            startVideoWallpaper()
            sampleVideoWallpaperTone(custom)
            return
        }
        loadImageWallpaper(custom, auto != null)
    }

    private fun loadImageWallpaper(custom: File, fallbackToSaved: Boolean) {
        val width = wallpaperView.width.coerceAtLeast(resources.displayMetrics.widthPixels)
        val height = wallpaperView.height.coerceAtLeast(resources.displayMetrics.heightPixels)
        if (Build.VERSION.SDK_INT >= 28 && custom.extension.equals("gif", ignoreCase = true)) {
            val drawable = decodeAnimatedClockWallpaper(custom, width, height)
            if (drawable != null) {
                val lightText = decodeSampledFileSafely(custom, width, height)?.let { bitmap ->
                    try { DeskWallpaperTone.prefersLightText(bitmap, width, height) }
                    finally { bitmap.recycle() }
                } ?: true
                wallpaperView.setImageDrawable(drawable)
                wallpaperView.visibility = View.VISIBLE
                wallpaperBitmap?.recycle()
                wallpaperBitmap = null
                if (isActivityStarted) (drawable as Animatable).start()
                applyWallpaperTone(lightText)
                return
            }
        }
        try {
            val customBitmap = decodeSampledFileSafely(custom, width, height)
                ?: if (fallbackToSaved) {
                    decodeSampledFileSafely(File(filesDir, "desk.jpg"), width, height)
                } else {
                    null
                }
            val bitmap = customBitmap ?: decodeSampledResource(R.drawable.desk, width, height)
            if (bitmap != null) {
                val old = wallpaperBitmap
                wallpaperBitmap = bitmap
                wallpaperView.setImageBitmap(bitmap)
                // The bundled dark artwork uses light clock text; its bright accents skew auto sampling.
                applyWallpaperTone(customBitmap == null || DeskWallpaperTone.prefersLightText(bitmap, width, height))
                if (old != null && old !== bitmap && !old.isRecycled) old.recycle()
            }
        } catch (e: Exception) {
            applyWallpaperTone(true)
            Toast.makeText(this, "壁纸读取失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun applyWallpaperTone(lightText: Boolean) {
        if (useLightWallpaperText == lightText) return
        useLightWallpaperText = lightText
        applyMask()
        applyTextStyle()
    }

    private fun sampleVideoWallpaperTone(file: File) {
        if (sampledVideoWallpaper == file && sampledVideoTone != null) {
            applyWallpaperTone(sampledVideoTone == true)
            return
        }
        applyWallpaperTone(true)
        val generation = wallpaperToneGeneration
        val width = wallpaperView.width.coerceAtLeast(resources.displayMetrics.widthPixels)
        val height = wallpaperView.height.coerceAtLeast(resources.displayMetrics.heightPixels)
        Thread({
            val tone = runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(file.absolutePath)
                    val frame = reader.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    frame?.let {
                        try { DeskWallpaperTone.prefersLightText(it, width, height) }
                        finally { it.recycle() }
                    } ?: true
                } finally {
                    reader.release()
                }
            }.getOrDefault(true)
            handler.post {
                if (generation != wallpaperToneGeneration || videoWallpaperFile != file || isFinishing) return@post
                sampledVideoWallpaper = file
                sampledVideoTone = tone
                applyWallpaperTone(tone)
            }
        }, "desk-wallpaper-tone").start()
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
            // 按要求在结束时回到起点，seek 完成后继续播放。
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
        releaseWallpaperPlayer()
        videoWallpaperFile = null
        wallpaperVideoView.visibility = View.GONE
        loadImageWallpaper(File(filesDir, "desk.jpg"), false)
        Toast.makeText(this, "视频壁纸播放失败", Toast.LENGTH_LONG).show()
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

    internal fun showFramebufferFrame(bitmap: Bitmap): Bitmap? {
        if (FramebufferVideoRenderer.isActive()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        if (isFinishing) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        val previous = framebufferBitmap
        framebufferBitmap = bitmap
        framebufferOverlay.setImageBitmap(bitmap)
        framebufferOverlay.visibility = View.VISIBLE
        return previous
    }

    internal fun setFramebufferStreaming(active: Boolean) {
        val changed = framebufferStreaming != active
        framebufferStreaming = active
        if (changed) {
            applyMask()
            applyTextStyle()
        }
        handler.removeCallbacks(hideTransportRunnable)
        findViewById<View>(R.id.desk_readability_gradient)?.visibility = if (active) View.GONE else View.VISIBLE
        if (active) {
            releaseWallpaperPlayer()
            wallpaperVideoView.visibility = View.GONE
            framebufferOverlay.visibility = View.VISIBLE
            if (FramebufferVideoRenderer.isActive()) showFramebufferVideoView()
            if (alarmMode) {
                overlayContainer.visibility = View.VISIBLE
            } else {
                setTopControlsVisible(true)
            }
        } else {
            hideFramebufferVideoView()
            setTopControlsVisible(showTopControls)
            startVideoWallpaper()
        }
    }

    private fun setupFramebufferVideoView() {
        framebufferVideoView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                FramebufferVideoRenderer.onSurfaceCreated(holder, framebufferVideoView)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                FramebufferVideoRenderer.onSurfaceDestroyed(holder, framebufferVideoView)
            }
        })
    }

    internal fun showFramebufferVideoView() {
        if (isFinishing || !::framebufferVideoContainer.isInitialized) return
        framebufferVideoContainer.visibility = View.VISIBLE
        if (framebufferVideoView.parent == null) {
            // 重新挂回容器，让 SurfaceView 重建 Surface 并在回调里挂上解码器。
            framebufferVideoContainer.addView(
                framebufferVideoView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply { gravity = Gravity.CENTER }
            )
        }
        framebufferVideoView.post {
            val holder = framebufferVideoView.holder
            if (FramebufferVideoRenderer.isActive() && holder.surface.isValid) {
                FramebufferVideoRenderer.onSurfaceCreated(holder, framebufferVideoView)
            }
        }
    }

    internal fun hideFramebufferVideoView() {
        if (!::framebufferVideoContainer.isInitialized) return
        if (framebufferVideoView.parent === framebufferVideoContainer) {
            framebufferVideoContainer.removeView(framebufferVideoView)
        }
        framebufferVideoContainer.visibility = View.GONE
    }

    private fun setTopControlsVisible(visible: Boolean) {
        if (!::transport.isInitialized) return
        showTopControls = visible && !alarmMode
        overlayContainer.visibility = if (!framebufferStreaming || showTopControls || alarmMode) View.VISIBLE else View.GONE
        transport.visibility = if (showTopControls) View.VISIBLE else View.GONE
        scheduleTransportHide()
    }

    private fun addPlayerToSlot(slot: Int) {
        val shape = screenShape.geometry
        // The control row uses weighted cells, so even a very narrow curved slot keeps all three buttons.
        val compact = shape.height in 1 until dp(330) || shape.width in 1 until dp(420)
        val large = !compact && resources.configuration.smallestScreenWidthDp >= 480
        val available = (shape.width - grid.paddingLeft - grid.paddingRight).takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val width = minOf(available / 2, dp(if (large) 220 else 174)).coerceAtLeast(1)
        val controls = controlsView as LinearLayout
        val controlHeight = dp(if (compact) 34 else if (large) 62 else 52)
        for (index in 0 until controls.childCount) {
            val button = controls.getChildAt(index)
            val height = if (button === playButton) controlHeight else dp(if (compact) 30 else if (large) 50 else 42)
            button.layoutParams = LinearLayout.LayoutParams(0, height, if (button === playButton) 1.2f else 1f)
        }
        controls.layoutParams = (controls.layoutParams as LinearLayout.LayoutParams).apply {
            height = controlHeight
            topMargin = dp(if (compact) 4 else if (large) 10 else 8)
        }
        echoRowView.layoutParams = echoRowView.layoutParams.apply {
            height = dp(if (compact) 19 else if (large) 32 else 26)
        }
        echoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (large) 18f else 14f)
        listOf(positionView, durationView).forEach {
            it.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (large) 13f else 11f)
        }
        // End the visible track near the outside edges of the previous/next glyphs.
        val sideCellWidth = width / 3.2f
        val trackInset = (sideCellWidth * .24f).toInt()
        progressView.setPadding(trackInset, 0, trackInset, 0)
        progressView.layoutParams = (progressView.layoutParams as LinearLayout.LayoutParams).apply {
            height = dp(if (compact) 14 else if (large) 28 else 22)
            topMargin = dp(if (compact) 2 else if (large) 6 else 4)
        }
        progressTimesView.setPadding(trackInset, 0, trackInset, 0)
        playerPanel.setPadding(0, 0, 0, 0)
        playerPanel.isClickable = false
        slotFrames()[slot].addView(playerPanel, FrameLayout.LayoutParams(width, -2, panelGravity(slot)))
    }

    private fun scheduleTransportHide() {
        handler.removeCallbacks(hideTransportRunnable)
        if (showTopControls && !isUserSeeking) handler.postDelayed(hideTransportRunnable, 10_000L)
    }

    internal fun hideFramebufferFrame() {
        setFramebufferStreaming(false)
        if (::framebufferOverlay.isInitialized) {
            framebufferOverlay.setImageDrawable(null)
            framebufferOverlay.visibility = View.GONE
        }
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
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, width, height)
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeSampledResource(resourceId: Int, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resourceId, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, width, height)
        }
        return BitmapFactory.decodeResource(resources, resourceId, options)
    }

    private fun calculateSampleSize(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Int {
        var sample = 1
        while (sourceWidth / (sample * 2) >= width && sourceHeight / (sample * 2) >= height) {
            sample *= 2
        }
        return sample
    }

    private fun applyMask() {
        val useDarkScrim = useLightWallpaperText || framebufferStreaming
        val protectedEdge = 0x55141619
        val root = findViewById<View>(R.id.desk_root)
        val gradient = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(protectedEdge, Color.TRANSPARENT, protectedEdge))
        findViewById<View>(R.id.desk_readability_gradient).apply {
            @Suppress("DEPRECATION")
            setBackgroundDrawable(gradient)
            visibility = if (useDarkScrim && !framebufferStreaming) View.VISIBLE else View.GONE
        }
        root.setBackgroundColor(0xFF141619.toInt())
        maskView.setBackgroundColor(0x40141619)
        maskView.visibility = if (MeSettings.isEnabled(this, MeSettings.KEY_DESK_MASK)) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun applyTextStyle() {
        val light = useLightWallpaperText || framebufferStreaming
        val color = if (light) Color.WHITE else Color.BLACK
        listOf(timeView, dateView, lyricsView, todoView).forEach { it.setTextColor(color) }
        todoView.setShadowLayer(if (light) dp(3).toFloat() else 0f, 0f, dp(1).toFloat(), 0xE0000000.toInt())
        val bright = 0xFFF4F4F4.toInt()
        val dark = 0xFF181818.toInt()
        val onSurface = if (light) bright else dark
        val buttonInk = if (light) dark else bright
        if (::queueOverlay.isInitialized) {
            val card = if (light) 0xFF242628.toInt() else 0xFFF0F1ED.toInt()
            val muted = if (light) 0xFFBDC1BC.toInt() else 0xFF50554E.toInt()
            queueOverlay.useFacePalette(FaceOptions.Palette(buttonInk, card, onSurface, muted, onSurface))
        }
        // Inline controls sit directly on the wallpaper; only the alarm keeps its own button surface.
        ViewCompat.setBackground(playerPanel, null)
        listOf(echoView, positionView, durationView).forEach { it.setTextColor(onSurface) }
        listOf(prevButton, nextButton).forEach {
            it.styleIcon(Color.TRANSPARENT, onSurface)
            it.enlargeTransportGlyph(4)
        }
        playButton.styleIcon(onSurface, buttonInk)
        playButton.enlargeTransportGlyph(7)
        listOf(R.id.desk_exit, R.id.desk_stop).forEach { id ->
            findViewById<ImageView>(id).styleIcon(onSurface, buttonInk, 4)
        }
        (progressView as WaveSeekBar).apply {
            activeColor = onSurface
            trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(onSurface, 128)
        }
        applyPinnedAppsTextStyle()
    }

    fun updatePlaybackButton(showPause: Boolean) {
        runOnUiThread {
            if (::playButton.isInitialized) {
                if (playButton.isSelected != showPause) {
                    playButton.isSelected = showPause
                    // Use a direct vector to keep the glyph centered on older Android versions.
                    playButton.setImageResource(if (showPause) R.drawable.console_round_pause else R.drawable.console_round_play_arrow)
                }
                val description = if (showPause) "暂停" else "播放"
                if (playButton.contentDescription?.toString() != description) {
                    playButton.contentDescription = description
                }
            }
        }
    }

    private fun configureClockFormat() {
        val showSeconds = MeSettings.isEnabled(this, MeSettings.KEY_SHOW_SECONDS)
        val hour = if (MeSettings.isEnabled(this, MeSettings.KEY_T24, true)) "HH:mm" else "h:mm"
        timeFormat = SimpleDateFormat(if (showSeconds) "$hour:ss" else hour, Locale.CHINA)
    }

    private fun lockScreenIfPermitted() {
        val devicePolicyManager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminComponent = ComponentName(this, MeDeviceAdminReceiver::class.java)
        if (!devicePolicyManager.isAdminActive(adminComponent)) return
        try {
            devicePolicyManager.lockNow()
        } catch (_: Exception) {
            // Double-tap lock is intentionally silent when the device rejects the request.
        }
    }

    private fun updateProgress(position: Int?, duration: Int, playing: Boolean) {
        val hasDuration = !alarmMode && duration > 0
        val showTrack = !alarmMode && (playing || hasDuration)
        val canSeek = hasDuration && position != null
        progressView.visibility = if (showTrack) View.VISIBLE else View.GONE
        progressTimesView.visibility = if (hasDuration) View.VISIBLE else View.GONE
        progressView.isEnabled = canSeek
        if (!canSeek && isUserSeeking) {
            isUserSeeking = false
            scheduleTransportHide()
        }
        if (!hasDuration) {
            if (progressView.max != 0) progressView.max = 0
            if (progressView.progress != 0) progressView.progress = 0
            return
        }
        if (progressView.max != duration) progressView.max = duration
        if (!isUserSeeking && position != null) {
            val progress = position.coerceIn(0, duration)
            if (progressView.progress != progress) {
                progressView.progress = progress
                progressView.invalidate()
            }
            setTextIfChanged(positionView, formatMusicTime(progress))
        }
        setTextIfChanged(durationView, formatMusicTime(duration))
    }

    private fun alignDateToTime() {
        val timeLine = timeView.layout ?: return
        val dateLine = dateView.layout ?: return
        if (timeLine.lineCount == 0 || dateLine.lineCount == 0) return
        val time = timeView.text.toString()
        timeView.paint.getTextBounds(time, 0, time.length, clockInkBounds)
        val timeStart = timeView.left + timeView.compoundPaddingLeft + timeLine.getLineLeft(0) + clockInkBounds.left
        val timeWidth = clockInkBounds.width()
        val date = dateView.text.toString()
        dateView.paint.getTextBounds(date, 0, date.length, clockInkBounds)
        val dateStart = dateView.left + dateView.compoundPaddingLeft + dateLine.getLineLeft(0) + clockInkBounds.left
        // Use the actual glyph edges: the clock font has different side bearings from the date font.
        val maxStart = (timePanel.width - maxOf(timeWidth, clockInkBounds.width())).coerceAtLeast(0)
        val sharedStart = timeStart.coerceIn(0f, maxStart.toFloat())
        timeView.translationX = sharedStart - timeStart
        dateView.translationX = sharedStart - dateStart
    }

    private fun setTextIfChanged(view: TextView, text: String) {
        if (view.text.toString() == text) return
        view.text = text
        if (view === timeView || view === dateView) timePanel.post { alignDateToTime() }
    }

    private fun formatMusicTime(millis: Int): String {
        val totalSeconds = millis.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.CHINA, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.CHINA, "%d:%02d", minutes, seconds)
        }
    }

    private fun showAboveLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun hideSystemBars(targetWindow: Window) {
        targetWindow.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        WindowCompat.setDecorFitsSystemWindows(targetWindow, false)
        WindowInsetsControllerCompat(targetWindow, targetWindow.decorView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }


    private fun setFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars(window)
    }

    private fun restoreFullscreenAfterTransition() {
        setFullscreen()
        window.decorView.removeCallbacks(fullscreenRestoreRunnable)
        window.decorView.post(fullscreenRestoreRunnable)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) setFullscreen()
    }

    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (systemNavigationDialogCount > 0) return super.dispatchKeyEvent(event)
        if (::queueOverlay.isInitialized && queueOverlay.isQueueOpen) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                    return super.dispatchKeyEvent(event)
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0 && confirmKeyDownCode == 0) {
                        // 小智启用时先判双击：第二击直接唤醒，不排菜单也不排队单击
                        if (MeSettings.xiaozhiEnabled &&
                            xiaozhiClickGate.onDown(
                                System.currentTimeMillis(),
                                true
                            ) == DoubleClickGate.DownResult.DOUBLE
                        ) {
                            resetConfirmKeyLongPress()
                            xiaozhiPressConsumed = true
                            MeService.me?.print2LogView("双击 唤醒小智")
                            XiaozhiAssistant.start()
                            return true
                        }
                        confirmKeyDownCode = event.keyCode
                        confirmKeyLongPressTriggered = false
                        handler.postDelayed(
                            confirmKeyLongPressRunnable,
                            CONFIRM_LONG_PRESS_DELAY_MS
                        )
                    }
                    return if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                        true
                    } else {
                        super.dispatchKeyEvent(event)
                    }
                }
                KeyEvent.ACTION_UP -> {
                    if (xiaozhiPressConsumed) {
                        xiaozhiPressConsumed = false
                        return true
                    }
                    if (confirmKeyDownCode == event.keyCode) {
                        handler.removeCallbacks(confirmKeyLongPressRunnable)
                        val wasLongPress = confirmKeyLongPressTriggered
                        resetConfirmKeyLongPress()
                        if (wasLongPress) return true
                        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                            if (MeSettings.xiaozhiEnabled) {
                                when (xiaozhiClickGate.onUp(
                                    System.currentTimeMillis(),
                                    true,
                                    false
                                )) {
                                    DoubleClickGate.UpResult.DEFER -> {
                                        val runnable = Runnable {
                                            pendingCenterClickRunnable = null
                                            if (xiaozhiClickGate.consumeSingle()) {
                                                MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER)
                                            }
                                        }
                                        pendingCenterClickRunnable = runnable
                                        handler.postDelayed(runnable, 300L)
                                        return true
                                    }
                                    else -> return true
                                }
                            }
                            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER)
                            return true
                        }
                    }
                    return super.dispatchKeyEvent(event)
                }
            }
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (MeService.me?.keyHandle(event.keyCode, true, event.repeatCount) == true) return true
            KeyEvent.ACTION_UP -> if (MeService.me?.keyHandle(event.keyCode, false, event.repeatCount) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun resetConfirmKeyLongPress() {
        handler.removeCallbacks(confirmKeyLongPressRunnable)
        pendingCenterClickRunnable?.let { handler.removeCallbacks(it) }
        pendingCenterClickRunnable = null
        xiaozhiClickGate.reset()
        confirmKeyDownCode = 0
        confirmKeyLongPressTriggered = false
    }

    override fun onBackPressed() {
        if (::queueOverlay.isInitialized && queueOverlay.handleBack()) return
        if (showTopControls) {
            setTopControlsVisible(false)
            return
        }
        if (!returnPackage.isNullOrBlank()) {
            if (!HomeLauncherActivity.revealPreviousTask(this, returnPackage) &&
                !HomeLauncherActivity.returnToPreviousApp(this, returnPackage)) moveTaskToBack(true)
            return
        }

        if (MeSettings.isEnabled(this, MeSettings.KEY_CLOCK)) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        isActivityStarted = false
        wallpaperToneGeneration++
        releaseWallpaperPlayer()
        XiaozhiCaption.removeListener(xiaozhiCaptionListener)
        window.decorView.removeCallbacks(fullscreenRestoreRunnable)
        resetConfirmKeyLongPress()
        handler.removeCallbacks(refreshRunnable)
        handler.removeCallbacks(nonLyricsRefreshRunnable)
        handler.removeCallbacks(hourlyUpdateRunnable)
        handler.removeCallbacks(hideTransportRunnable)
        hideFramebufferFrame()
        wallpaperBitmap?.let { if (!it.isRecycled) it.recycle() }
        wallpaperBitmap = null
        if (me === this) me = null
        super.onDestroy()
    }
}
