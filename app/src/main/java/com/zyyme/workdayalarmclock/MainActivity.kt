package com.zyyme.workdayalarmclock

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.TimePickerDialog
import androidx.appcompat.app.AlertDialog
import com.google.android.material.color.DynamicColors
import com.google.android.material.R.attr
import com.google.android.material.textfield.TextInputLayout
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.*
import android.provider.Settings
import android.support.v4.media.session.MediaSessionCompat
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw
import androidx.core.widget.TextViewCompat
import android.widget.FrameLayout
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import com.google.android.material.materialswitch.MaterialSwitch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.core.app.ActivityCompat
import kotlin.system.exitProcess
import androidx.core.net.toUri
import com.zyyme.workdayalarmclock.applist.AppListActivity
import com.zyyme.workdayalarmclock.camera.AmbientBrightnessController
import com.zyyme.workdayalarmclock.camera.LightSensorScreenController
import com.zyyme.workdayalarmclock.notification.MeNotificationListenerService
import com.zyyme.workdayalarmclock.wake.WakeWordDefaults
import com.zyyme.workdayalarmclock.xiaozhi.DoubleClickGate
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiAssistant
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiDeviceInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean


class MainActivity : ScreenShapeActivity() {
    companion object {
        var print2LogViewHandler: Handler? = null
        var me: MainActivity? = null
        var startService = true
        private const val MENU_EXIT = 1
        private const val OPEN_WEB = 2
        private const val OPEN_CLOCK = 3
        private const val OPEN_APPLIST = 4
        private const val OPEN_DEVICE_ADMIN = 5
        private const val OPEN_ACCESSIBILITY_SETTINGS = 6
        private const val OPEN_NOTIFICATION_FORWARD_URL = 7
        private const val TOGGLE_CAMERA_SERVER = 8
        private const val EDIT_CAMERA_PASSWORD = 9
        private const val OPEN_DEVELOPER_OPTIONS = 10
        private const val CONFIG_CAMERA_AUTO_BRIGHTNESS = 11
        private const val TOGGLE_HOME_LAUNCHER = 12
        private const val OPEN_TODO_URL = 13
        private const val SELECT_CLOCK_STYLE = 14
        private const val TOGGLE_COMPUTER_SPEAKER = 15
        private const val MENU_CHECK_UPDATE = 16
        private const val CONFIG_XIAOZHI = 17
        private const val CONFIG_KEY_BINDING = 18
        private const val MENU_PLAY_PAUSE = 23
        private const val MENU_FAST_FORWARD = 19
        private const val MENU_STOP_PLAYBACK = 20
        private const val MENU_PREVIOUS_TRACK = 21
        private const val MENU_NEXT_TRACK = 22
        private const val OPEN_HELP = 24
        private const val TOGGLE_WOMIC_MIC = 25
        private const val MENU_SETTING_START = 100
        private const val REQUEST_MEDIA_SERVER_PERMISSIONS = 102
        private const val REQUEST_AMBIENT_CAMERA_PERMISSION = 103
        private const val REQUEST_XIAOZHI_PERMISSIONS = 104
        private const val REQUEST_XIAOZHI_CAMERA_PERMISSION = 105
        private const val REQUEST_WOMIC_MIC_PERMISSION = 106
        private const val REQUEST_WOMIC_BLUETOOTH_PERMISSION = 107
        private const val LOG_REFRESH_DELAY_MILLIS = 250L
        private const val DPAD_CENTER_LONG_PRESS_DELAY_MS = 900L
        fun returnToConsole(clock: android.app.Activity) {
            // Reuse the console underneath the clock. Boot and launcher shortcuts may start a clock alone.
            clock.startActivity(Intent(clock, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_RETURN_TO_CONSOLE, true)
            })
            clock.finish()
        }

        private const val EXTRA_RETURN_TO_CONSOLE = "returnToConsole"
        private const val CONSOLE_IDLE_RETURN_MILLIS = 20_000L
    }

    var mediaSessionCompat: MediaSessionCompat? = null
    var mediaComponentName: ComponentName? = null
    var isActivityVisible = false
    @Volatile var isActivityStarted = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleReturnHandler = Handler(Looper.getMainLooper())
    private val idleReturnRunnable = Runnable {
        if (!isActivityVisible || isFinishing) return@Runnable
        if (!MeSettings.isEnabled(this, MeSettings.KEY_AUTO_BACK_CLOCK)) return@Runnable
        // 控制台 20 秒无操作：回到表盘（和服务的自动返回时钟走同一个入口）
        val intent = MeSettings.createClockIntent(this)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        intent.putExtra("clockMode", true)
        startActivity(intent)
    }
    private val logRefreshPending = AtomicBoolean(false)
    private lateinit var logView: ConsoleLogView
    private lateinit var logScrollView: ScrollView
    private lateinit var playButton: ImageView
    private var openAmbientDialogAfterPermission = false
    /** 等麦克风权限的开关，授权回来后自动置为开 */
    private var pendingXiaozhiEnableSwitch: MaterialSwitch? = null
    /** 等麦克风权限的 WoMic麦克风 开关 */
    private var pendingWomicMicEnableSwitch: MaterialSwitch? = null
    /** 等蓝牙权限的「蓝牙连接服务」开关，授权回来后自动置为开 */
    private var pendingWomicBluetoothSwitch: MaterialSwitch? = null
    /** 等摄像头权限的「允许拍照」开关，授权回来后自动置为开 */
    private var pendingXiaozhiPhotoSwitch: MaterialSwitch? = null
    private var dpadPassthrough = false
    private var dpadCenterLongPressTriggered = false
    private val dpadCenterLongPressRunnable = Runnable {
        if (dpadPassthrough || dpadCenterLongPressTriggered) return@Runnable
        dpadCenterLongPressTriggered = true
        dpadPassthrough = true
        // 进菜单就别再挂着双击/待执行单击的状态
        xiaozhiClickGate.reset()
        pendingCenterClickRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCenterClickRunnable = null
        showSettingsMenu()
    }

    // 小智：DPAD Center 双击唤醒（长按仍是设置菜单）；菜单打开时不参与
    private val xiaozhiClickGate = DoubleClickGate(300L)
    private var xiaozhiPressConsumed = false
    private var pendingCenterClickRunnable: Runnable? = null

    private var displayedLogStart = 0L

    private val refreshLogView = Runnable {
        // 控制台更新节流
        logRefreshPending.set(false)
        if (!isActivityVisible || !::logView.isInitialized) return@Runnable

        val (latestLog, logStart) = synchronized(MeService.logBuilder) {
            MeService.logBuilder.toString() to MeService.logStartOffset
        }
        if (displayedLogStart != logStart || logView.logText != latestLog) {
            refreshConsoleAddress()
            val followBottom = !logScrollView.canScrollVertically(1)
            displayedLogStart = logStart
            logView.setLogText(latestLog)
            if (followBottom) {
                logScrollView.post {
                    logScrollView.scrollTo(0,
                        (logView.height - logScrollView.height + logScrollView.paddingBottom).coerceAtLeast(0))
                }
            }
        }
    }

    // 时钟模式
    var useClockMode = false

    private data class SettingMenuItem(val key: String, val label: String, val detail: String? = null)

    private val settingsMenuItems = listOf(
        SettingMenuItem(MeSettings.KEY_START_ON_BOOT, "开机启动"),
        SettingMenuItem(MeSettings.KEY_NO_SCREEN, "无屏设备模式",
            "开启后单击电源键为唤醒小智或1键，小智唤醒会播放提示音。"),
        SettingMenuItem(MeSettings.KEY_CLOCK, "时钟模式","启动后自动进入时钟界面"),
        SettingMenuItem(MeSettings.KEY_AUTO_BACK_CLOCK, "自动返回时钟", "20秒无操作后自动进入时钟模式。"),
        SettingMenuItem(MeSettings.KEY_LANDSCAPE, "锁定横屏"),
        SettingMenuItem(MeSettings.KEY_VERTICAL, "强制竖屏布局"),
        SettingMenuItem(MeSettings.KEY_AP, "开机自启热点(辅助功能)"),
    )

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_RETURN_TO_CONSOLE, false) == true) {
            clockStyleDialog?.dismiss()
            closeSettingsMenu(animate = false)
        }
    }

    override fun onResume() {
        super.onResume()
        // 界面起来了，进程变成 TOP，这时候才能把服务转回前台
        MeService.me?.restoreForeground()
        // NEXTWAKE 闹钟可能被系统清掉，每次恢复都补一次唤醒检查，Go 会去重并重新下发
        MeService.me?.requestNextWakeRefresh()
        AmbientBrightnessController.applyLatestTo(window)
        isActivityVisible = true
        updatePlaybackButton(MeService.me?.shouldShowPauseIcon() == true)
        useClockMode = MeSettings.isEnabled(this, MeSettings.KEY_CLOCK) &&
                !MeSettings.isEnabled(this, MeSettings.KEY_NO_SCREEN)
        refreshConsoleAddress()
        show2LogView()
        // 授权「安装未知应用」后回到前台继续安装
        MeUpdater.resumePendingInstall(this)
        consoleMenu?.updateEntries(settingsMenuEntries())
        resetIdleReturn()
    }

    /** 控制台无操作计时：任何触摸/按键都重新计时。 */
    override fun onUserInteraction() {
        super.onUserInteraction()
        resetIdleReturn()
    }

    /** 日志区以外的任意短按都要取消日志复制菜单与选区。 */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ::logView.isInitialized) {
            val location = IntArray(2)
            logView.getLocationOnScreen(location)
            val insideLog = ev.rawX >= location[0] && ev.rawX < location[0] + logView.width &&
                    ev.rawY >= location[1] && ev.rawY < location[1] + logView.height
            if (!insideLog) {
                logView.cancelCopySelection()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** 弹窗/对话框持有焦点时暂停计时，回到控制台窗口后再重新计 20 秒。 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) resetIdleReturn() else idleReturnHandler.removeCallbacks(idleReturnRunnable)
    }

    private fun resetIdleReturn() {
        idleReturnHandler.removeCallbacks(idleReturnRunnable)
        if (!isActivityVisible || isFinishing) return
        idleReturnHandler.postDelayed(idleReturnRunnable, CONSOLE_IDLE_RETURN_MILLIS)
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
    }

    override fun onPause() {
        super.onPause()
        isActivityVisible = false
        idleReturnHandler.removeCallbacks(idleReturnRunnable)
        mainHandler.removeCallbacks(refreshLogView)
        logRefreshPending.set(false)
    }

    override fun onStop() {
        isActivityStarted = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        me = this
        UnsafeHttps.install()
        MeSettings.ensureFlagsLoaded(this)
        useClockMode = MeSettings.isEnabled(this, MeSettings.KEY_CLOCK) &&
                !MeSettings.isEnabled(this, MeSettings.KEY_NO_SCREEN)

        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)

        // am start -n com.zyyme.workdayalarmclock/.MainActivity -d http://...
        val amUrl = getIntent().getDataString();
        if (amUrl != null) {
            startService = false
            if (MeService.me == null) {
                startService(Intent(this, MeService::class.java))
            } else {
                print2LogView("服务已经在运行了")
            }
            print2LogView("收到外部播放链接 将不启动服务 放完自动退出\n" + amUrl)
            Thread(Runnable {
                while (MeService.me == null) {
                    print2LogView("等待服务启动...")
                    Thread.sleep(1000)
                }
                MeService.me!!.playUrl(amUrl!!, true)
            }).start()
        }

        // 启动服务 如果Activity不是重载的话
        if (amUrl == null && MeService.me == null) {
            startService(Intent(this, MeService::class.java))
            if (useClockMode && !intent.getBooleanExtra(EXTRA_RETURN_TO_CONSOLE, false)) {
                // 初次启动，切换到时钟模式 有clock文件的也切换      亮色主题（闹钟屏幕出线白色没那么明显）
                MeSettings.applyClockTheme(this)
                val intent = MeSettings.createClockIntent(this)
                intent.putExtra("clockMode", true)
                startActivity(intent)
            }
        }

        // Give the console header the top of the window while preserving the navigation bar.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        setContentView(R.layout.activity_main)
        logView = findViewById(R.id.logView)
        logScrollView = findViewById(R.id.scrollView)

        // 存储空间权限 Android11
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            Toast.makeText(this,"请允许权限\n用于本地音乐播放", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri()))
        } else if (Build.VERSION.SDK_INT < 30 && ActivityCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE ) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this,"请允许权限\n用于本地音乐播放", Toast.LENGTH_LONG).show()
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 101)
        }

        // 电池优化白名单：不关的话 Doze 会挂起后台网络、推迟闹钟
        if (savedInstanceState == null) {
            requestIgnoreBatteryOptimizationsIfNeeded()
        }

        // 检查二进制文件更新  lib不可写入 写入了重启也会恢复 于是没有热更新了
//        try {
//            val updateFile = File(Environment.getExternalStorageDirectory().absolutePath + "/libWorkdayAlarmClock.so")
//            if (updateFile.exists()) {
//                print2LogView("找到 /sdcard/libWorkdayAlarmClock.so 开始更新")
//                val libdir = File(applicationInfo.nativeLibraryDir)
//                if (!libdir.exists()) {
//                    libdir.mkdirs()
//                }
//                val inputStream: InputStream = FileInputStream(updateFile)
//                val outputFile = File(libdir, "libWorkdayAlarmClock.so")
//                val outputStream: OutputStream = FileOutputStream(outputFile)
//                val buffer = ByteArray(1024)
//                var length: Int
//                while (inputStream.read(buffer).also { length = it } > 0) {
//                    outputStream.write(buffer, 0, length)
//                }
//                outputStream.close()
//                inputStream.close()
//                print2LogView("更新完成")
//            } else {
//                print2LogView("没有找到 /sdcard/libWorkdayAlarmClock.so 不更新")
//            }
//        } catch (e: IOException) {
//            e.printStackTrace()
//            print2LogView(e.toString())
//        }

        findViewById<EditText>(R.id.shellInput).setOnEditorActionListener { _, actionId, event ->
            val fromKeyboard = event?.let {
                it.action == KeyEvent.ACTION_DOWN && (it.keyCode == KeyEvent.KEYCODE_ENTER ||
                    it.keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
            } == true
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEND || fromKeyboard) {
                shellOnEnter()
                true
            } else false
        }
        findViewById<TextInputLayout>(R.id.shell_field).apply {
            setEndIconOnClickListener { shellOnEnter() }
            findViewById<View>(com.google.android.material.R.id.text_input_end_icon)?.apply {
                val height = resources.getDimensionPixelSize(R.dimen.console_shell_height)
                minimumHeight = height
                layoutParams = layoutParams.apply { this.height = height }
            }
        }

        print2LogViewHandler = Handler(Looper.getMainLooper()) { msg ->
            print2LogView(msg.obj as String)
            true
        }

//        mediaButtonReceiverInit()

        // toolbar的控制按钮
        findViewById<ImageView>(R.id.iconPrev).setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        playButton = findViewById(R.id.iconPlay)
        playButton.setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
        findViewById<ImageView>(R.id.iconNext).setOnClickListener {
            MeService.me?.keyHandleAction(2147483645)
        }
        findViewById<ImageView>(R.id.iconStop).setOnClickListener {
            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_STOP)
        }
        val menuIcon = findViewById<ImageView>(R.id.iconMenu)
        menuIcon.setOnClickListener { showSettingsMenu() }
        val ink = colorRole(attr.colorOnSurface)
        val focusInk = colorRole(attr.colorPrimary)
        listOf(R.id.iconStop, R.id.iconPrev, R.id.iconPlay, R.id.iconNext, R.id.iconMenu).forEach { id ->
            findViewById<ImageView>(id).apply {
                styleIcon(Color.TRANSPARENT, ink, inset = 3, focusInk = focusInk)
            }
        }
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        toolbar.setOnClickListener {
            val intent = MeSettings.createClockIntent(this)
            startActivity(intent)
        }
        toolbar.setOnLongClickListener {
            val intent = Intent(this, AppListActivity::class.java)
            startActivity(intent)
            true
        }
        toolbar.setBackgroundColor(tonalSurface(.06f))
        toolbar.isFocusable = true
        if (Build.VERSION.SDK_INT >= 26) {
            toolbar.isKeyboardNavigationCluster = false
            toolbar.touchscreenBlocksFocus = false
        }
        toolbar.contentDescription = "${getString(R.string.app_name)}，打开时钟"
        findViewById<View>(R.id.curved_console_header).apply {
            setBackgroundColor(tonalSurface(.06f))
            setOnClickListener { toolbar.performClick() }
            setOnLongClickListener { toolbar.performLongClick() }
        }
        toolbar.post { if (!isFinishing) refreshConsoleAddress() }
        if (savedInstanceState?.containsKey("consoleMenuScroll") == true) {
            showSettingsMenu(animate = false)
            consoleMenu?.scrollY = savedInstanceState.getInt("consoleMenuScroll")
            if (savedInstanceState.getBoolean("clockStylePickerVisible")) openClockStylePicker()
        }
    }

    override fun onScreenOutlineChanged() {
        consoleMenu?.onScreenOutlineChanged()
        val shape = screenShape.geometry
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        val page = toolbar.parent as View
        val shell = findViewById<View>(R.id.shell_field)
        val curvedHeader = findViewById<FrameLayout>(R.id.curved_console_header)
        val actions = findViewById<LinearLayout>(R.id.console_actions)
        val useCurvedHeader = shape.curved
        val actionParent = if (useCurvedHeader) curvedHeader else toolbar
        if (actions.parent !== actionParent) {
            (actions.parent as ViewGroup).removeView(actions)
            if (useCurvedHeader) curvedHeader.addView(actions, FrameLayout.LayoutParams(-2, -2))
            else toolbar.addView(actions, Toolbar.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        }
        toolbar.visibility = if (useCurvedHeader) View.GONE else View.VISIBLE
        curvedHeader.visibility = if (useCurvedHeader) View.VISIBLE else View.GONE
        refreshConsoleAddress(refitCurvedHeader = false)
        val barHeight = if (useCurvedHeader) fitCurvedConsoleHeader(curvedHeader, actions) else dp(48)
        val top = if (useCurvedHeader) 0 else shape.safeTop(0, barHeight, minOf(shape.width - dp(12), dp(228)), dp(5))
        val shellHeight = resources.getDimensionPixelSize(R.dimen.console_shell_height)
        val shellBottomGap = dp(4)
        val shellTop = shape.safeTop(shape.height - shellBottomGap - shellHeight, shellHeight,
            minOf(dp(200), shape.width - dp(12)), dp(5))
        val bottom = (shape.height - shellTop - shellHeight - shellBottomGap).coerceAtLeast(0)
        page.setSafePadding(0, top, 0, bottom)
        toolbar.layoutParams = toolbar.layoutParams.apply { height = barHeight }
        val barInset = screenShape.horizontalBandInset(top, barHeight, if (shape.curved) dp(5) else 0)
        toolbar.setSafePadding(barInset, 0, barInset + dp(4), 0)
        toolbar.setContentInsetsRelative(dp(if (shape.curved) 4 else 16), dp(4))
        toolbar.setSubtitleTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        val shellInset = if (shape.curved) screenShape.horizontalBandInset(shellTop, shellHeight, dp(6)) else dp(12)
        shell.layoutParams = (shell.layoutParams as LinearLayout.LayoutParams).apply {
            leftMargin = shellInset
            rightMargin = shellInset
        }
        val logTop = (top + barHeight).coerceAtMost(shellTop)
        val logInset = maxOf(dp(12), screenShape.horizontalBandInset(logTop, shellTop - logTop, dp(6)))
        logScrollView.setSafePadding(logInset, dp(4), logInset, dp(4))
        val actionWidth = consoleToolbarActionWidth()
        val inlineCount = ((consoleToolbarTextAndActionsWidth(toolbar) - consoleTitleWidth()) / actionWidth)
            .coerceIn(1, 5)
        if (!useCurvedHeader) {
            fitConsoleActions(actionWidth, inlineCount)
            refreshConsoleAddress(refitCurvedHeader = false)
        }
    }

    private fun fitCurvedConsoleHeader(header: FrameLayout, actions: LinearLayout): Int {
        val shape = screenShape.geometry
        val edge = dp(5)
        val title = findViewById<TextView>(R.id.curved_console_title)
        val ip = findViewById<TextView>(R.id.curved_console_ip)
        fun textHeight(view: TextView) = view.lineHeight + dp(2)
        val titleHeight = textHeight(title)
        val titleWidth = consoleTitleWidth()
        val titleTop = shape.safeTop(dp(2), titleHeight, titleWidth.coerceAtMost((shape.rx * 2).toInt() - edge * 2), edge)
        title.layoutParams = (title.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = titleTop
            width = shape.bandWidth(titleTop.toFloat(), (titleTop + titleHeight).toFloat(), edge).coerceAtLeast(1)
            height = titleHeight
        }
        val ipHeight = textHeight(ip)
        val buttonHeight = dp(if (shape.height < dp(330)) 34 else 38)
        val rowStart = titleTop + titleHeight + dp(1)
        fun minimumRowWidth(buttonWidth: Int) = minOf((shape.rx * 1.68f).toInt(), buttonWidth * 5)
        fun safeRowTop(buttonWidth: Int) = shape.safeTop(rowStart, buttonHeight, minimumRowWidth(buttonWidth),
            edge, minimumTop = rowStart)
        val fullWidth = dp(40)
        // On a tight flat arc, keep all five controls close to the title without shrinking their height.
        val button = if (shape.mode == ScreenMode.FLAT && safeRowTop(fullWidth) - rowStart > dp(4)) dp(36) else fullWidth
        val rowTop = safeRowTop(button)
        val inset = screenShape.horizontalBandInset(rowTop, buttonHeight, edge)
        val rowWidth = shape.width - inset * 2
        val ipWidth = kotlin.math.ceil(ip.paint.measureText(ip.text.toString()).toDouble()).toInt() + dp(3)
        val showAddress = shape.mode != ScreenMode.ROUND && rowWidth >= button * 5 + dp(5) + ipWidth
        val count = (rowWidth / button).coerceIn(1, 5)
        ip.visibility = if (showAddress) View.VISIBLE else View.GONE
        val addressWidth = (rowWidth - button * count - dp(4)).coerceAtLeast(1)
        fitConsoleActions(button, count, buttonHeight)
        actions.layoutParams = (actions.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.TOP or if (showAddress) Gravity.RIGHT else Gravity.CENTER_HORIZONTAL
            topMargin = rowTop
            rightMargin = if (showAddress) inset else 0
        }
        ip.layoutParams = (ip.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            topMargin = rowTop + (buttonHeight - ipHeight) / 2
            leftMargin = inset
            width = addressWidth
            height = ipHeight
        }
        ip.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
        val height = rowTop + buttonHeight + dp(1)
        header.layoutParams = header.layoutParams.apply { this.height = height }
        return height
    }

    private fun fitConsoleActions(actionWidth: Int, inlineCount: Int, actionHeight: Int = actionWidth) {
        listOf(R.id.iconMenu, R.id.iconPlay, R.id.iconNext, R.id.iconPrev, R.id.iconStop).forEachIndexed { index, id ->
            findViewById<ImageView>(id).apply {
                val glyphInset = when {
                    id == R.id.iconMenu -> if (screenShape.geometry.mode == ScreenMode.FLAT) 7 else 10
                    screenShape.geometry.mode == ScreenMode.FLAT -> 4
                    else -> 8
                }
                enlargeTransportGlyph(glyphInset)
                layoutParams = layoutParams.apply { width = actionWidth; height = actionHeight }
                visibility = if (index < inlineCount) View.VISIBLE else View.GONE
            }
        }
    }

    private fun consoleTitleWidth(): Int {
        val title = findViewById<TextView>(R.id.curved_console_title)
        return kotlin.math.ceil(title.paint.measureText(title.text.toString()).toDouble()).toInt() + dp(4)
    }

    private fun consoleToolbarActionWidth(): Int = dp(if (screenShape.geometry.width < dp(380)) 40 else 44)

    private fun consoleToolbarTextAndActionsWidth(toolbar: Toolbar): Int =
        screenShape.geometry.width - toolbar.paddingLeft - toolbar.paddingRight -
            toolbar.contentInsetStart - toolbar.contentInsetEnd - toolbar.titleMarginStart - toolbar.titleMarginEnd

    private var consoleAddress = "—"
    private var addressRefreshPending = false
    private var lastAddressCheck = -5000L

    private fun refreshConsoleAddress(refitCurvedHeader: Boolean = true) {
        val service = MeService.me
        val now = android.os.SystemClock.elapsedRealtime()
        if (service != null && isActivityVisible && !addressRefreshPending && now - lastAddressCheck >= 5000L) {
            addressRefreshPending = true
            lastAddressCheck = now
            Thread {
                val address = runCatching { service.getIp() }.getOrNull()
                mainHandler.post {
                    addressRefreshPending = false
                    if (!address.isNullOrBlank() && address != consoleAddress && !isFinishing) {
                        consoleAddress = address
                        if (isActivityVisible) renderConsoleAddress(true)
                    }
                }
            }.start()
        }
        renderConsoleAddress(refitCurvedHeader)
    }

    private fun renderConsoleAddress(refitCurvedHeader: Boolean) {
        val toolbar = findViewById<Toolbar>(R.id.toolbar) ?: return
        val address = consoleAddress
        val shape = screenShape.geometry
        val headerWidth = consoleToolbarTextAndActionsWidth(toolbar)
        val titleWidth = consoleTitleWidth()
        val addressWidth = findViewById<TextView>(R.id.curved_console_ip)?.paint?.measureText(address) ?: 0f
        val subtitle = address.takeIf {
            shape.mode != ScreenMode.ROUND && headerWidth >= consoleToolbarActionWidth() * 5 +
                maxOf(titleWidth.toFloat(), addressWidth + dp(8))
        }
        if (toolbar.subtitle != subtitle) toolbar.subtitle = subtitle
        val ip = findViewById<TextView>(R.id.curved_console_ip) ?: return
        if (ip.text.toString() != address) {
            ip.text = address
            if (refitCurvedHeader && findViewById<View>(R.id.curved_console_header).visibility == View.VISIBLE && screenShape.geometry.width > 0) {
                onScreenOutlineChanged()
            }
        }
    }

    private var consoleMenu: MaterialMenuPage? = null
    internal val hasOpenConsoleMenu: Boolean get() = consoleMenu != null
    private var clockStyleDialog: AlertDialog? = null
    private var menuAnimator: ObjectAnimator? = null
    private var closingConsoleMenu = false

    private fun showSettingsMenu(animate: Boolean = true) {
        if (consoleMenu != null) return
        val console = screenShape.getChildAt(0) as ViewGroup
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(console.windowToken, 0)
        console.findFocus()?.clearFocus()
        console.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        ViewCompat.setImportantForAccessibility(console, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        val menu = MaterialMenuPage(this, "控制台菜单", { closeSettingsMenu() }, ::handleMenuAction, showScreenMode = true)
        consoleMenu = menu
        menu.updateEntries(settingsMenuEntries())
        // The menu covers the console even while its surface is fading in.
        menu.view.isClickable = true
        if (animate) {
            menu.view.alpha = 0f
            menu.view.translationX = menuSlideOffset()
        }
        screenShape.addView(menu.view, FrameLayout.LayoutParams(-1, -1))
        if (animate) animateConsoleMenu(menu.view, entering = true) { console.visibility = View.INVISIBLE }
        else console.visibility = View.INVISIBLE
    }

    private fun closeSettingsMenu(animate: Boolean = true) {
        val menu = consoleMenu ?: return
        if (closingConsoleMenu) return
        val console = screenShape.getChildAt(0) as ViewGroup
        console.visibility = View.VISIBLE
        if (animate) {
            closingConsoleMenu = true
            animateConsoleMenu(menu.view, entering = false) { finishClosingSettingsMenu(menu, console) }
        } else {
            menuAnimator?.cancel()
            finishClosingSettingsMenu(menu, console)
        }
    }

    private fun finishClosingSettingsMenu(menu: MaterialMenuPage, console: ViewGroup) {
        screenShape.removeView(menu.view)
        consoleMenu = null
        closingConsoleMenu = false
        console.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        ViewCompat.setImportantForAccessibility(console, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_AUTO)
        dpadPassthrough = false
        dpadCenterLongPressTriggered = false
        xiaozhiClickGate.reset()
        refreshConsoleAddress()
    }

    private fun menuSlideOffset(): Float =
        dp(12).toFloat() * if (ViewCompat.getLayoutDirection(screenShape) == ViewCompat.LAYOUT_DIRECTION_RTL) -1 else 1

    private fun animateConsoleMenu(view: View, entering: Boolean, onEnd: () -> Unit) {
        menuAnimator?.cancel()
        val animation = ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.ALPHA, if (entering) 1f else 0f),
            PropertyValuesHolder.ofFloat(View.TRANSLATION_X, if (entering) 0f else menuSlideOffset()))
        animation.duration = if (entering) 220L else 160L
        animation.interpolator = if (entering) DecelerateInterpolator() else AccelerateInterpolator()
        animation.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false
            override fun onAnimationCancel(animation: Animator) { canceled = true }
            override fun onAnimationEnd(animation: Animator) {
                menuAnimator = null
                if (!canceled) onEnd()
            }
        })
        menuAnimator = animation
        animation.start()
    }

    private fun settingsMenuEntries(): List<MaterialMenuEntry> {
        val enabled = MeSettings.getEnabledKeys(this, settingsMenuItems.map { it.key })
        val (startup, display) = "启动与运行" to "时钟与显示"
        val navigation = "快速入口"
        val system = "系统与权限"
        val network = "音频与网络"
        val maintenance = "维护"
        val rows = mutableListOf(
            MaterialMenuEntry(OPEN_CLOCK, navigation, "进入时钟模式"),
            MaterialMenuEntry(SELECT_CLOCK_STYLE, navigation, "时钟样式", ClockStyle.read(this).label),
            MaterialMenuEntry(OPEN_WEB, navigation, "进入控制台"),
            MaterialMenuEntry(OPEN_APPLIST, navigation, "打开应用列表"),
            MaterialMenuEntry(MENU_FAST_FORWARD, navigation, "播放快进"),
        )
        val compactPlayback = "播放控制"
        if (findViewById<View>(R.id.iconPlay).visibility != View.VISIBLE)
            rows += MaterialMenuEntry(MENU_PLAY_PAUSE, compactPlayback, "播放或暂停")
        if (findViewById<View>(R.id.iconPrev).visibility != View.VISIBLE)
            rows += MaterialMenuEntry(MENU_PREVIOUS_TRACK, compactPlayback, "上一首")
        if (findViewById<View>(R.id.iconNext).visibility != View.VISIBLE)
            rows += MaterialMenuEntry(MENU_NEXT_TRACK, compactPlayback, "下一首")
        if (findViewById<View>(R.id.iconStop).visibility != View.VISIBLE)
            rows += MaterialMenuEntry(MENU_STOP_PLAYBACK, compactPlayback, "停止播放")
        val startupKeys = setOf(MeSettings.KEY_START_ON_BOOT, MeSettings.KEY_NO_SCREEN, MeSettings.KEY_AP)
        settingsMenuItems.withIndex().sortedBy { (_, item) ->
            if (item.key in startupKeys) 0 else 1
        }.forEach { (index, item) ->
            val group = if (item.key in startupKeys) startup else display
            rows += MaterialMenuEntry(MENU_SETTING_START + index, group, item.label,
                detail = item.detail, checked = item.key in enabled, settingKey = item.key)
        }
        val cameraEnabled = MeSettings.isEnabled(this, MeSettings.KEY_CAMERA_SERVER)
        rows += listOf(
            MaterialMenuEntry(CONFIG_KEY_BINDING, system, "按键绑定"),
            MaterialMenuEntry(TOGGLE_HOME_LAUNCHER, system, "作为桌面", checked = isHomeLauncherEnabled()),
            MaterialMenuEntry(OPEN_DEVICE_ADMIN, system, "授权熄屏权限"),
            MaterialMenuEntry(OPEN_ACCESSIBILITY_SETTINGS, system, "辅助功能设置"),
            MaterialMenuEntry(OPEN_NOTIFICATION_FORWARD_URL, network, "通知转发设置"),
            MaterialMenuEntry(OPEN_TODO_URL, network, "待办接口 URL"),
            MaterialMenuEntry(TOGGLE_COMPUTER_SPEAKER, network, "作为电脑音箱",
                detail = "开启后允许使用 loopback（GitHub）连接设备播放电脑声音。",
                checked = MeSettings.isEnabled(this, MeSettings.KEY_COMPUTER_SPEAKER)),
            MaterialMenuEntry(TOGGLE_WOMIC_MIC, network, "WoMic麦克风",
                detail = "开启后允许电脑通过 WO Mic 协议使用设备麦克风。",
                checked = MeSettings.isWomicMicEnabled(this)),
            MaterialMenuEntry(TOGGLE_CAMERA_SERVER, network, "IP 摄像头", checked = cameraEnabled),
            MaterialMenuEntry(EDIT_CAMERA_PASSWORD, network, "IP 摄像头密码", enabled = cameraEnabled),
            MaterialMenuEntry(CONFIG_CAMERA_AUTO_BRIGHTNESS, network, "自动亮度",
                detail = "使用摄像头采集环境光并自动调整亮度。"),
            MaterialMenuEntry(CONFIG_XIAOZHI, network, "小智 AI", detail = if (MeSettings.xiaozhiEnabled) "已开启" else "已关闭"),
        )
        rows += MaterialMenuEntry(0, maintenance, "自动更新",
            detail = "开启后自动检查更新。已授权 Root 或无障碍与安装权限时可自动安装。",
            checked = MeSettings.isEnabled(this, MeSettings.KEY_AUTO_UPDATE), settingKey = MeSettings.KEY_AUTO_UPDATE)
        rows += MaterialMenuEntry(MENU_CHECK_UPDATE, maintenance,
            if (MeUpdater.hasUpdate) "立即更新" else "检查更新")
        rows += MaterialMenuEntry(OPEN_HELP, maintenance, "使用教程")
        rows += MaterialMenuEntry(OPEN_DEVELOPER_OPTIONS, maintenance, "开发者选项")
        rows += MaterialMenuEntry(MENU_EXIT, maintenance, "退出${getString(R.string.app_name)}")
        return rows
    }

    private fun handleMenuAction(action: Int) {
        if (closingConsoleMenu) return
        when (action) {
            MENU_EXIT -> exitApp()
            MENU_CHECK_UPDATE -> MeUpdater.checkAndUpdate(this)
            OPEN_HELP -> startActivity(Intent(this, WebActivity::class.java).apply {
                putExtra(WebActivity.EXTRA_URL, "https://code.zyyme.com/zanjie1999/workdayAlarmClockAndroid#%E5%8A%9F%E8%83%BD%E4%BB%8B%E7%BB%8D")
            })
            OPEN_WEB -> startActivity(Intent(this, WebActivity::class.java))
            OPEN_CLOCK -> {
                closeSettingsMenu(animate = false)
                startActivity(MeSettings.createClockIntent(this))
            }
            SELECT_CLOCK_STYLE -> openClockStylePicker()
            OPEN_APPLIST -> startActivity(Intent(this, AppListActivity::class.java))
            MENU_PLAY_PAUSE -> MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            MENU_FAST_FORWARD -> MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            MENU_STOP_PLAYBACK -> MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_STOP)
            MENU_PREVIOUS_TRACK -> MeService.me?.keyHandleAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            MENU_NEXT_TRACK -> MeService.me?.keyHandleAction(2147483645)
            CONFIG_KEY_BINDING -> showKeyBindingDialog()
            TOGGLE_HOME_LAUNCHER -> toggleHomeLauncher(isHomeLauncherEnabled())
            OPEN_DEVICE_ADMIN -> openDeviceAdminSettings()
            OPEN_ACCESSIBILITY_SETTINGS -> openAccessibilitySettings()
            OPEN_NOTIFICATION_FORWARD_URL -> showNotificationForwardSettingsDialog()
            OPEN_TODO_URL -> showTodoUrlDialog()
            TOGGLE_CAMERA_SERVER -> toggleCameraServer(MeSettings.isEnabled(this, MeSettings.KEY_CAMERA_SERVER))
            TOGGLE_WOMIC_MIC -> {
                // 勾选只是回显，点一下打开设置弹窗，不直接切换开关
                showWomicMicSettingsDialog()
            }
            TOGGLE_COMPUTER_SPEAKER -> {
                val enabled = !MeSettings.isEnabled(this, MeSettings.KEY_COMPUTER_SPEAKER)
                MeSettings.setEnabled(this, MeSettings.KEY_COMPUTER_SPEAKER, enabled)
                MeService.me?.syncCameraServerSetting()
            }
            EDIT_CAMERA_PASSWORD -> if (MeSettings.isEnabled(this, MeSettings.KEY_CAMERA_SERVER)) showCameraPasswordDialog()
            CONFIG_CAMERA_AUTO_BRIGHTNESS -> showCameraAutoBrightnessDialog()
            OPEN_DEVELOPER_OPTIONS -> openDeveloperOptions()
            CONFIG_XIAOZHI -> showXiaozhiSettingsDialog()
        }
        consoleMenu?.updateEntries(settingsMenuEntries())
    }

    private fun openClockStylePicker() {
        clockStyleDialog = showClockStylePicker(this, onSelected = { style ->
            style.select(this)
            consoleMenu?.updateEntries(settingsMenuEntries())
        }, onSettings = { style ->
            ClockStyleSettingsActivity.open(this, style)
        }).also { dialog -> dialog.setOnDismissListener { clockStyleDialog = null } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        consoleMenu?.let { outState.putInt("consoleMenuScroll", it.scrollY) }
        outState.putBoolean("clockStylePickerVisible", clockStyleDialog?.isShowing == true)
        super.onSaveInstanceState(outState)
    }

    private fun homeLauncherComponent() =
        ComponentName(packageName, "$packageName.HomeLauncherAlias")

    private fun isHomeLauncherEnabled(): Boolean {
        return packageManager.getComponentEnabledSetting(homeLauncherComponent()) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    private fun toggleHomeLauncher(currentlyChecked: Boolean) {
        val enabled = !currentlyChecked
        try {
            packageManager.setComponentEnabledSetting(
                homeLauncherComponent(),
                if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                },
                PackageManager.DONT_KILL_APP
            )
        } catch (_: Exception) {
            Toast.makeText(this, "桌面设置修改失败", Toast.LENGTH_LONG).show()
            return
        }

        if (enabled) {
            requestDefaultHomeSelection()
        } else {
            Toast.makeText(this, "已取消作为桌面", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestDefaultHomeSelection() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                if (roleManager.isRoleHeld(RoleManager.ROLE_HOME)) {
                    Toast.makeText(this, "当前已是默认桌面", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME))
                }
                return
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                return
            } catch (_: Exception) {
            }
        }

        Toast.makeText(this, "请按Home键并选择${getString(R.string.app_name)}作为桌面", Toast.LENGTH_LONG).show()
    }

    private fun openDeviceAdminSettings() {
        try {
            val devicePolicyManager = getSystemService(DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            if (devicePolicyManager == null) {
                Toast.makeText(this, "打开设备管理员设置失败", Toast.LENGTH_LONG).show()
                return
            }
            val adminComponentName = ComponentName(this, MeDeviceAdminReceiver::class.java)
            if (devicePolicyManager.isAdminActive(adminComponentName)) {
                try {
                    startActivity(Intent("android.settings.DEVICE_ADMIN_SETTINGS"))
                    Toast.makeText(this, "熄屏权限已授权", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        Toast.makeText(this, "请在安全设置中打开设备管理应用", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this, "打开设备管理员设置失败", Toast.LENGTH_LONG).show()
                    }
                }
                return
            }

            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponentName)
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "远程锁屏需要这个权限"
                )
            }
            startActivity(intent)
            Toast.makeText(this,"请激活设备管理员权限\n远程锁屏需要这个权限\n卸载app需要在这里卸载", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "打开设备管理员设置失败", Toast.LENGTH_LONG).show()
        }
    }

    private fun hasDeviceAdminPermission(): Boolean {
        val manager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return manager.isAdminActive(ComponentName(this, MeDeviceAdminReceiver::class.java))
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "请开启${getString(R.string.app_name)}辅助功能", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                Toast.makeText(this, "请在系统设置中开启辅助功能", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "打开辅助功能设置失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun toggleCameraServer(currentlyChecked: Boolean) {
        if (currentlyChecked) {
            MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_SERVER, false)
            MeService.me?.syncCameraServerSetting()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val missingPermissions = listOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO
            ).filter {
                ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missingPermissions.isEmpty()) {
                enableCameraServer()
                return
            }
            ActivityCompat.requestPermissions(
                this,
                missingPermissions.toTypedArray(),
                REQUEST_MEDIA_SERVER_PERMISSIONS
            )
            return
        }
        enableCameraServer()
    }

    private fun enableCameraServer() {
        MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_SERVER, true)
        MeService.me?.syncCameraServerSetting()
        consoleMenu?.updateEntries(settingsMenuEntries())
    }

    /** 小智总开关（设置弹窗里的那一个）：关掉时顺手结束正在进行的会话 */
    private fun applyXiaozhiEnabled(enabled: Boolean) {
        MeSettings.setEnabled(this, MeSettings.KEY_XIAOZHI, enabled)
        if (!enabled) XiaozhiAssistant.stop("设置里关闭")
        MeService.me?.syncXiaozhiSetting()
        XiaozhiAssistant.reloadConfig()
    }

    /** WoMic麦克风开关：落盘并让服务同步启停 WO Mic 兼容服务 */
    private fun applyWomicMicEnabled(enabled: Boolean) {
        MeSettings.setWomicMicEnabled(this, enabled)
        MeService.me?.syncWomicMicSetting()
        consoleMenu?.updateEntries(settingsMenuEntries())
    }

    /** 蓝牙连接服务开关：落盘并在总开关打开时同步启停 RFCOMM 监听 */
    private fun applyWomicBluetoothEnabled(enabled: Boolean) {
        MeSettings.setWomicBluetoothEnabled(this, enabled)
        if (MeSettings.isWomicMicEnabled(this)) {
            MeService.me?.syncWomicMicSetting()
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED

    private fun hasRecordAudioPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

    private fun hasCameraPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

    private fun TextView.applyDialogBodyTextSize() {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.dialog_body_text_size))
    }

    private fun showCameraPasswordDialog() {
        val input = EditText(this).apply {
            applyDialogBodyTextSize()
            hint = "视频：ip:8880/密码/1，声音：ip:8880/密码/aac"
            inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_URI or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(MeSettings.getCameraPassword(this@MainActivity))
            setSelection(text.length)
        }

        val dialog = workdayDialog(this)
            .setTitle("IP 摄像头密码")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = input.text.toString().trim().trim('/')
                if (password.any { it == '/' || it == '?' || it == '#' }) {
                    input.error = "密码不能包含 /、?、#"
                    return@setOnClickListener
                }
                MeSettings.setCameraPassword(this, password)
                MeService.me?.updateCameraPassword()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    @Suppress("DEPRECATION")
    private fun showCameraAutoBrightnessDialog() {
        // 摄像头自动亮度打开后会立即启动采样，因此在进入设置页时就请求摄像头权限。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            openAmbientDialogAfterPermission = true
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                REQUEST_AMBIENT_CAMERA_PERMISSION
            )
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            Toast.makeText(this, "请允许修改系统设置，用于调节系统亮度", Toast.LENGTH_LONG).show()
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        "package:$packageName".toUri()
                    )
                )
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        fun numberInput(defaultValue: String, currentValue: String, decimal: Boolean = false): EditText {
            return EditText(this).apply {
                applyDialogBodyTextSize()
                hint = defaultValue
                inputType = InputType.TYPE_CLASS_NUMBER or if (decimal) {
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
                } else {
                    0
                }
                if (currentValue != defaultValue) setText(currentValue)
                setSingleLine(true)
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
        }
        fun addNumberField(label: String, input: EditText) {
            container.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            })
            container.addView(input)
        }
        fun applyManualSystemBrightness(value: Int) {
            val brightness = value.coerceIn(0, 255)
            try {                Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, brightness)
            } catch (_: Exception) {
            }
            fun applyWindow(window: android.view.Window) {
                val attributes = window.attributes
                attributes.screenBrightness = brightness / 255f
                window.attributes = attributes
            }
            applyWindow(window)
            ClockActivity.me?.let { applyWindow(it.window) }
            DeskActivity.me?.let { applyWindow(it.window) }
        }
        fun addBrightnessField(label: String, seekBar: SeekBar) {
            val labelView = TextView(this).apply {
                textSize = 14f
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            fun updateLabel() {
                labelView.text = "$label：${seekBar.progress}"
            }
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    updateLabel()
                    if (fromUser) applyManualSystemBrightness(progress)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
            updateLabel()
            container.addView(labelView)
            container.addView(seekBar)
        }

        val enabledSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "启用自动亮度"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_CAMERA_AUTO_BRIGHTNESS)
        }
        // 没有环境光传感器硬件时不显示这两项
        var lightSensorFields: Pair<EditText, EditText>? = null
        if (LightSensorScreenController.hasLightSensor(this)) {
            val lightWakeLux = numberInput(
                "留空不启用",
                MeSettings.getString(this, MeSettings.KEY_LIGHT_SENSOR_WAKE_LUX, "")
            )
            addNumberField("环境光传感器亮屏lux", lightWakeLux)
            val lightCloseLux = numberInput(
                "留空不启用",
                MeSettings.getString(this, MeSettings.KEY_LIGHT_SENSOR_CLOSE_LUX, "")
            )
            addNumberField("环境光传感器熄屏lux", lightCloseLux)
            lightSensorFields = lightWakeLux to lightCloseLux
        }
        container.addView(enabledSwitch)
        val faceWakeSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "人脸检测触发亮屏/无人脸熄屏"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_CAMERA_FACE_WAKE)
            setOnCheckedChangeListener { _, checked ->
                MeService.me?.setAmbientPreviewFaceWakeEnabled(checked)
            }
        }
        container.addView(faceWakeSwitch)
        fun brightnessSeekBar(value: Int): SeekBar {
            return SeekBar(this).apply {
                max = 255
                progress = value.coerceIn(0, 255)
            }
        }
        val level1 = brightnessSeekBar(MeSettings.getInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_1, 8))
        val level2 = brightnessSeekBar(MeSettings.getInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_2, 32))
        val level3 = brightnessSeekBar(MeSettings.getInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_3, 96))
        val level4 = brightnessSeekBar(MeSettings.getInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_4, 255))
        addBrightnessField("档位1系统亮度 (0-255)", level1)
        addBrightnessField("档位2系统亮度 (0-255)", level2)
        addBrightnessField("档位3系统亮度 (0-255)", level3)
        addBrightnessField("档位4系统亮度 (0-255)", level4)
        val closeScreenSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "档位0关闭屏幕（禁用时设置亮度0）"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_CAMERA_CLOSE_SCREEN)
            setOnCheckedChangeListener { button, checked ->
                if (checked && !hasDeviceAdminPermission()) {
                    button.isChecked = false
                    openDeviceAdminSettings()
                }
            }
        }
        container.addView(closeScreenSwitch)
        val closeScreenLevel1Switch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "档位1关闭屏幕（禁用时设置上面的亮度）"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_CAMERA_CLOSE_SCREEN_LEVEL_1)
            setOnCheckedChangeListener { button, checked ->
                if (checked && !hasDeviceAdminPermission()) {
                    button.isChecked = false
                    openDeviceAdminSettings()
                }
            }
        }
        container.addView(closeScreenLevel1Switch)
        val closeScreenKeepScreenOnSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "保持亮屏时仍关闭屏幕"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_CAMERA_CLOSE_SCREEN_KEEP_SCREEN_ON)
            setOnCheckedChangeListener { button, checked ->
                if (checked && !hasDeviceAdminPermission()) {
                    button.isChecked = false
                    openDeviceAdminSettings()
                }
            }
        }
        container.addView(closeScreenKeepScreenOnSwitch)
        val wakeLevel = numberInput(
            "0",
            MeSettings.getInt(this, MeSettings.KEY_CAMERA_AUTO_WAKE_LEVEL, 0).toString()
        )
        addNumberField("自动亮屏档位 (0-4，0不开)", wakeLevel)
        val interval = numberInput(
            "0",
            MeSettings.getString(this, MeSettings.KEY_CAMERA_BRIGHTNESS_INTERVAL, "0"),
            true
        )
        addNumberField("检测间隔（分钟，可小数，0连续）", interval)
        fun timeInput(key: String): EditText {
            val parsed = ScreenTimer.parseTime(MeSettings.getString(this, key, ""))
            return EditText(this).apply {
                hint = "留空不启用"
                isFocusable = false
                isFocusableInTouchMode = false
                isCursorVisible = false
                isClickable = true
                setSingleLine(true)
                setText(if (parsed != null) ScreenTimer.formatTime(parsed) else "")
            }
        }
        val timerOnInput = timeInput(MeSettings.KEY_SCREEN_TIMER_ON)
        val timerOffInput = timeInput(MeSettings.KEY_SCREEN_TIMER_OFF)
        fun bindTimePicker(input: EditText) {
            input.setOnClickListener {
                val parsed = ScreenTimer.parseTime(input.text.toString())
                val now = java.util.Calendar.getInstance()
                val timePicker = android.widget.TimePicker(this).apply {
                    setIs24HourView(true)
                    val h = parsed?.div(100) ?: now.get(java.util.Calendar.HOUR_OF_DAY)
                    val m = parsed?.rem(100) ?: now.get(java.util.Calendar.MINUTE)
                    if (Build.VERSION.SDK_INT >= 23) {
                        hour = h
                        minute = m
                    } else {
                        @Suppress("DEPRECATION")
                        currentHour = h
                        @Suppress("DEPRECATION")
                        currentMinute = m
                    }
                }
                val density = resources.displayMetrics.density
                fun dp(value: Int) = (value * density).toInt()
                val primary = colorRole(com.google.android.material.R.attr.colorPrimary)
                fun actionButton(text: String, action: () -> Unit) = TextView(this).apply {
                    this.text = text
                    applyDialogBodyTextSize()
                    setTextColor(primary)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { action() }
                }
                lateinit var dialog: androidx.appcompat.app.AlertDialog
                val clearButton = actionButton("清除") {
                    input.setText("")
                    dialog.dismiss()
                }
                val cancelButton = actionButton("取消") { dialog.dismiss() }
                val okButton = actionButton("确定") {
                    val h: Int
                    val m: Int
                    if (Build.VERSION.SDK_INT >= 23) {
                        h = timePicker.hour
                        m = timePicker.minute
                    } else {
                        @Suppress("DEPRECATION")
                        h = timePicker.currentHour
                        @Suppress("DEPRECATION")
                        m = timePicker.currentMinute
                    }
                    input.setText(ScreenTimer.formatTime(h * 100 + m))
                    val on = ScreenTimer.parseTime(timerOnInput.text.toString())
                    val off = ScreenTimer.parseTime(timerOffInput.text.toString())
                    if (on != null && off != null && on == off) {
                        timerOnInput.setText("")
                        timerOffInput.setText("")
                        Toast.makeText(this, "定时亮屏和定时熄屏时间相同，已清空", Toast.LENGTH_SHORT).show()
                    }
                    dialog.dismiss()
                }
                val buttonRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, dp(8), dp(4))
                    addView(clearButton)
                    addView(android.view.View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(cancelButton)
                    addView(okButton)
                }
                val body = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(timePicker, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT))
                    addView(buttonRow, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT))
                }
                dialog = workdayDialog(this)
                    .setTitle(if (input === timerOnInput) "定时亮屏" else "定时熄屏")
                    .setView(body)
                    .create()
                dialog.show()
                dialog.window?.let { window ->
                    val screenWidth = resources.displayMetrics.widthPixels
                    val width = minOf((screenWidth * 0.9f).toInt(), dp(420))
                    window.setLayout(width.coerceAtLeast(1),
                        android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                }
            }
        }
        bindTimePicker(timerOnInput)
        bindTimePicker(timerOffInput)
        addNumberField("定时亮屏", timerOnInput)
        addNumberField("定时熄屏", timerOffInput)
        val brightnessStatus = TextView(this).apply {
            applyDialogBodyTextSize()
            setTextColor(colorRole(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, 0, 0, dp(8))
        }
        container.addView(brightnessStatus, 0)
        val scroll = ScrollView(this).apply { addView(container) }
        val dialog = workdayDialog(this)
            .setTitle("自动亮度")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            ) {
                MeService.me?.startAmbientBrightnessPreview()
            }
            // 弹窗期间环境光传感器只读数显示，不执行亮屏熄屏
            MeService.me?.beginLightSensorPreview()
            val statusUpdater = object : Runnable {
                override fun run() {
                    if (!dialog.isShowing) return
                    val level = MeService.me?.ambientBrightnessLevel() ?: 4
                    val value = MeService.me?.ambientBrightnessValue() ?: 255
                    val faceStatus = MeService.me?.ambientFaceStatus() ?: "未开启"
                    val lux = MeService.me?.ambientLightLux()?.let { "，环境光${it.toInt()}lux" } ?: ""
                    val status = "当前等级 $level，系统亮度 $value，人脸：$faceStatus$lux"
                    if (brightnessStatus.text != status) brightnessStatus.text = status
                    mainHandler.postDelayed(this, 500L)
                }
            }
            mainHandler.post(statusUpdater)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val levels = listOf(level1, level2, level3, level4).map { it.progress }
                val wake = wakeLevel.text.toString().toIntOrNull()
                    ?: 0
                if (wake == null || wake !in 0..4) {
                    wakeLevel.error = "请输入0到4"
                    return@setOnClickListener
                }
                val intervalValue = interval.text.toString().ifEmpty { "0" }
                val intervalMinutes = intervalValue.toDoubleOrNull()
                if (intervalMinutes == null || intervalMinutes < 0.0) {
                    interval.error = "请输入大于等于0的分钟数"
                    return@setOnClickListener
                }
                val lightWakeText = lightSensorFields?.first?.text?.toString()?.trim().orEmpty()
                val lightCloseText = lightSensorFields?.second?.text?.toString()?.trim().orEmpty()
                if (lightWakeText.isNotEmpty() && LightSensorScreenController.parseLux(lightWakeText) == null) {
                    lightSensorFields?.first?.error = "请输入大于等于0的整数"
                    return@setOnClickListener
                }
                if (lightCloseText.isNotEmpty() && LightSensorScreenController.parseLux(lightCloseText) == null) {
                    lightSensorFields?.second?.error = "请输入大于等于0的整数"
                    return@setOnClickListener
                }

                MeSettings.setInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_1, levels[0])
                MeSettings.setInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_2, levels[1])
                MeSettings.setInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_3, levels[2])
                MeSettings.setInt(this, MeSettings.KEY_CAMERA_BRIGHTNESS_4, levels[3])
                MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_CLOSE_SCREEN, closeScreenSwitch.isChecked)
                MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_CLOSE_SCREEN_LEVEL_1, closeScreenLevel1Switch.isChecked)
                MeSettings.setEnabled(
                    this,
                    MeSettings.KEY_CAMERA_CLOSE_SCREEN_KEEP_SCREEN_ON,
                    closeScreenKeepScreenOnSwitch.isChecked
                )
                MeSettings.setInt(this, MeSettings.KEY_CAMERA_AUTO_WAKE_LEVEL, wake)
                MeSettings.setString(this, MeSettings.KEY_CAMERA_BRIGHTNESS_INTERVAL, intervalValue.trim())
                var timerOn = ScreenTimer.parseTime(timerOnInput.text.toString())?.let { ScreenTimer.storeTime(it) }.orEmpty()
                var timerOff = ScreenTimer.parseTime(timerOffInput.text.toString())?.let { ScreenTimer.storeTime(it) }.orEmpty()
                if (timerOn.isNotEmpty() && timerOn == timerOff) {
                    timerOn = ""
                    timerOff = ""
                    Toast.makeText(this, "定时亮屏和定时熄屏时间相同，已清空", Toast.LENGTH_SHORT).show()
                }
                MeSettings.setString(this, MeSettings.KEY_SCREEN_TIMER_ON, timerOn)
                MeSettings.setString(this, MeSettings.KEY_SCREEN_TIMER_OFF, timerOff)
                MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_FACE_WAKE, faceWakeSwitch.isChecked)
                lightSensorFields?.let { (wakeInput, closeInput) ->
                    MeSettings.setString(this, MeSettings.KEY_LIGHT_SENSOR_WAKE_LUX, wakeInput.text.toString().trim())
                    MeSettings.setString(this, MeSettings.KEY_LIGHT_SENSOR_CLOSE_LUX, closeInput.text.toString().trim())
                }

                val shouldEnable = enabledSwitch.isChecked
                MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_AUTO_BRIGHTNESS, shouldEnable)
                MeService.me?.syncAmbientBrightnessSetting()
                ScreenTimer.sync(this)
                dialog.dismiss()
            }
            dialog.setOnDismissListener {
                mainHandler.removeCallbacks(statusUpdater)
                MeService.me?.stopAmbientBrightnessPreview()
                MeService.me?.endLightSensorPreview()
            }
        }
        dialog.show()
    }

    /**
     * 开发者选项没启用时，目标页在 onCreate 里直接 finish，startActivity 不抛异常，
     * 表现就是「点了没反应」。所以要先判断开关、尽量自己打开，再决定进哪个页面。
     */
    private fun openDeveloperOptions() {
        if (isDevelopmentSettingsEnabled()) {
            startDevelopmentSettings()
            return
        }
        if (enableDevelopmentSettings()) {
            Toast.makeText(this, "已开启开发者选项", Toast.LENGTH_SHORT).show()
            startDevelopmentSettings()
            return
        }
        // 没有 WRITE_SECURE_SETTINGS，只能带用户去「关于手机」连点版本号
        Toast.makeText(this, "请在「版本号」上连续点击 7 次开启开发者选项", Toast.LENGTH_LONG).show()
        if (!startDeviceInfoSettings()) {
            startDevelopmentSettings()
        }
    }

    /** 开发者选项是否已启用。4.2 才开始隐藏这个入口，更低版本直接当作已启用 */
    private fun isDevelopmentSettingsEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return true
        return try {
            Settings.Global.getInt(contentResolver, "development_settings_enabled", 0) == 1
        } catch (_: Exception) {
            true
        }
    }

    /** 直接写开关，有 root 或 adb 授权过 WRITE_SECURE_SETTINGS 时能成功 */
    private fun enableDevelopmentSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return true
        return try {
            Settings.Global.putInt(contentResolver, "development_settings_enabled", 1)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun startDevelopmentSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "打开开发者选项失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startDeviceInfoSettings(): Boolean = try {
        startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
        true
    } catch (_: Exception) {
        false
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_XIAOZHI_PERMISSIONS) {
            val granted = hasRecordAudioPermission()
            val pendingSwitch = pendingXiaozhiEnableSwitch
            pendingXiaozhiEnableSwitch = null
            if (pendingSwitch != null) {
                // 置 true 会回调监听器，由 applyXiaozhiEnabled 落库
                pendingSwitch.isChecked = granted
            }
            if (!granted) {
                Toast.makeText(this, "麦克风权限未授权，小智无法使用", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == REQUEST_WOMIC_MIC_PERMISSION) {
            val granted = hasRecordAudioPermission()
            val pendingSwitch = pendingWomicMicEnableSwitch
            pendingWomicMicEnableSwitch = null
            if (pendingSwitch != null) {
                // 置 true 会回调监听器，由 applyWomicMicEnabled 落库
                pendingSwitch.isChecked = granted
            }
            if (!granted) {
                Toast.makeText(this, "麦克风权限未授权，WoMic麦克风无法使用", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == REQUEST_WOMIC_BLUETOOTH_PERMISSION) {
            val granted = hasBluetoothConnectPermission()
            val pendingSwitch = pendingWomicBluetoothSwitch
            pendingWomicBluetoothSwitch = null
            if (pendingSwitch != null) {
                // 置 true 会回调监听器，由 applyWomicBluetoothEnabled 落库
                pendingSwitch.isChecked = granted
            }
            if (!granted) {
                Toast.makeText(this, "蓝牙权限未授权，蓝牙连接服务无法使用", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == REQUEST_XIAOZHI_CAMERA_PERMISSION) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            val pendingSwitch = pendingXiaozhiPhotoSwitch
            pendingXiaozhiPhotoSwitch = null
            if (granted) {
                // 置 true 会回调监听器，由保存动作落库
                pendingSwitch?.isChecked = true
            } else {
                Toast.makeText(this, "摄像头权限未授权，无法拍照", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode == REQUEST_AMBIENT_CAMERA_PERMISSION) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val openDialog = openAmbientDialogAfterPermission
            openAmbientDialogAfterPermission = false
            if (granted && openDialog) {
                showCameraAutoBrightnessDialog()
            } else if (!granted) {
                Toast.makeText(this, "摄像头权限未授权，无法使用自动亮度", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode != REQUEST_MEDIA_SERVER_PERMISSIONS) return

        val hasCamera = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val hasMicrophone = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCamera || hasMicrophone) {
            enableCameraServer()
        } else {
            MeSettings.setEnabled(this, MeSettings.KEY_CAMERA_SERVER, false)
            Toast.makeText(this, "摄像头和麦克风权限都未授权", Toast.LENGTH_LONG).show()
        }
    }

    private fun showNotificationForwardSettingsDialog() {
        val density = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val horizontalPadding = (20 * density).toInt()
            setPadding(horizontalPadding, (8 * density).toInt(), horizontalPadding, 0)
        }

        container.addView(TextView(this).apply {
            text = "转发 URL"
            textSize = 14f
        })
        val input = EditText(this).apply {
            applyDialogBodyTextSize()
            hint = "通知内容将拼在URL末端推送，也支持标签替换：应用{app}包名{pkg}标题{title}内容{msg}"
            inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_URI or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(MeSettings.getNotificationForwardUrl(this@MainActivity))
            setSelection(text.length)
        }
        container.addView(input)

        val screenOffOnlySwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "亮屏时不推送"
            isChecked = MeSettings.isEnabled(
                this@MainActivity,
                MeSettings.KEY_NOTIFICATION_FORWARD_SCREEN_OFF_ONLY
            )
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        container.addView(screenOffOnlySwitch)

        container.addView(TextView(this).apply {
            text = "应用黑名单（勾选后不推送）"
            textSize = 14f
            setPadding(0, (12 * density).toInt(), 0, (4 * density).toInt())
        })

        val savedBlacklist = MeSettings.getNotificationForwardBlacklist(this)
        val recentPackageNames = MeNotificationListenerService.getRecentPackageNames()
        val recentPackageSet = recentPackageNames.toSet()

        fun appDisplayName(packageName: String): String {
            return try {
                val applicationInfo = packageManager.getApplicationInfo(packageName, 0)
                val appName = packageManager.getApplicationLabel(applicationInfo).toString()
                if (appName == packageName) packageName else "$appName\n$packageName"
            } catch (_: Exception) {
                packageName
            }
        }

        val recentChoices = recentPackageNames.map { it to appDisplayName(it) }
        val blacklistOnlyChoices = savedBlacklist
            .filterNot { it in recentPackageSet }
            .map { it to appDisplayName(it) }
            .sortedBy { it.second.lowercase() }
        val appChoices = recentChoices + blacklistOnlyChoices
        val appCheckBoxes = LinkedHashMap<String, CheckBox>()

        if (appChoices.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "暂无最近转发过通知的应用"
                applyDialogBodyTextSize()
                setPadding(0, (6 * density).toInt(), 0, (8 * density).toInt())
            })
        } else {
            appChoices.forEach { (packageName, displayName) ->
                val checkBox = CheckBox(this).apply {
                    applyDialogBodyTextSize()
                    text = displayName
                    isChecked = packageName in savedBlacklist
                    setPadding(0, (2 * density).toInt(), 0, (2 * density).toInt())
                }
                appCheckBoxes[packageName] = checkBox
                container.addView(checkBox)
            }
        }

        val scroll = ScrollView(this).apply { addView(container) }

        workdayDialog(this)
            .setTitle("通知转发设置")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val url = input.text.toString().trim()
                MeSettings.setNotificationForwardUrl(this, url)
                MeSettings.setEnabled(
                    this,
                    MeSettings.KEY_NOTIFICATION_FORWARD_SCREEN_OFF_ONLY,
                    screenOffOnlySwitch.isChecked
                )
                MeSettings.setNotificationForwardBlacklist(
                    this,
                    appCheckBoxes.filterValues { it.isChecked }.keys
                )
                if (url.isEmpty()) {
                    Toast.makeText(this, "通知转发功能已关闭", Toast.LENGTH_SHORT).show()
                } else {
                    requestNotificationListenerPermissionIfNeeded()
                }
            }
            .show()
    }

    private fun showTodoUrlDialog() {
        val configuration = resources.configuration
        val compact = configuration.screenWidthDp in 1..300 || configuration.screenHeightDp in 1..320
        val horizontalInset = dp(if (compact) 16 else 24)
        val input = EditText(this).apply {
            applyDialogBodyTextSize()
            hint = "接口地址"
            inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_URI or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(MeSettings.getTodoUrl(this@MainActivity))
            setSelection(text.length)
        }

        val content = ScrollView(this).apply {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(horizontalInset, dp(if (compact) 6 else 12), horizontalInset,
                    dp(if (compact) 8 else 16))
                addView(input, LinearLayout.LayoutParams(-1, -2))
                addView(TextView(this@MainActivity).apply {
                    applyDialogBodyTextSize()
                    setTextColor(colorRole(attr.colorOnSurfaceVariant))
                    text = if (compact) "返回 JSON 数组或纯文本。"
                    else "接口需返回 JSON 数组（如 [\"待办1\",\"待办2\"]）或纯文本。"
                }, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(if (compact) 4 else 8)
                })
            })
        }
        val title = "待办接口URL"
        val builder = workdayDialog(this)
        if (compact) {
            builder.setBackgroundInsetTop(dp(4)).setBackgroundInsetBottom(dp(4))
                .setBackgroundInsetStart(dp(8)).setBackgroundInsetEnd(dp(8))
                .setCustomTitle(TextView(this).apply {
                    text = title
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(38)
                    setPadding(horizontalInset, 0, horizontalInset, 0)
                    TextViewCompat.setTextAppearance(this, dialogTitleAppearance(this@MainActivity))
                    setTextColor(colorRole(attr.colorOnSurface))
                    ViewCompat.setAccessibilityHeading(this, true)
                })
        } else {
            builder.setTitle(title)
        }
        val dialog = builder.setView(content)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                MeSettings.setTodoUrl(this, input.text.toString())
                MeService.me?.refreshTodoNow()
            }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        if (compact) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        dialog.show()
        if (compact) {
            val width = minOf(screenShape.width - dp(12), dp(320))
            if (width > 0) dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    /**
     * 按键绑定：每个功能最多绑一个键，改动先放草稿，点保存才写盘
     */
    private fun showKeyBindingDialog() {
        KeyBindings.ensureLoaded(this)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val draft = LinkedHashMap(KeyBindings.snapshot())
        val valueViews = LinkedHashMap<String, TextView>()

        fun refreshValue(actionId: String) {
            val keyCode = draft[actionId]
            val text = if (keyCode == null) "未绑定" else KeyBindings.keyName(keyCode)
            valueViews[actionId]?.let { it.text = text }
        }

        fun startCapture(action: KeyBindings.Action) {
            var captured = false
            var captureDialog: AlertDialog? = null

            fun finish(keyCode: Int) {
                if (captured) return
                captured = true
                KeyBindings.bind(draft, action.id, keyCode)
                // 这个键以前绑在别的功能上，那一行也得刷
                KeyBindings.actions.forEach { refreshValue(it.id) }
                captureDialog?.dismiss()
            }

            val dialog = workdayDialog(this)
                .setTitle("绑定「${action.label}」")
                .setMessage("请按下要绑定的按键")
                .setNegativeButton("取消", null)
                .create()
            captureDialog = dialog
            dialog.setOnShowListener { KeyBindings.beginCapture { finish(it) } }
            dialog.setOnDismissListener { KeyBindings.endCapture() }
            dialog.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) {
                    return@setOnKeyListener true
                }
                finish(keyCode)
                true
            }
            dialog.show()
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        container.addView(TextView(this).apply {
            text = "一个键只能绑一个功能"
            textSize = 12f
            setPadding(0, 0, 0, dp(4))
        })

        KeyBindings.actions.forEach { action ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(6), 0)
                addView(TextView(context).apply {
                    text = action.label
                    applyDialogBodyTextSize()
                })
            }
            row.addView(labels, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val valueView = TextView(this).apply {
                textSize = 13f
                setTextColor(colorRole(com.google.android.material.R.attr.colorOnSurfaceVariant))
            }
            valueViews[action.id] = valueView
            labels.addView(valueView)
            val bindButton = layoutInflater.inflate(R.layout.key_binding_button, row, false) as TextView
            row.addView(bindButton.apply {
                text = "绑定"
                contentDescription = "绑定${action.label}"
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { startCapture(action) }
            })
            val deleteButton = layoutInflater.inflate(R.layout.key_binding_delete_button, row, false) as TextView
            row.addView(deleteButton.apply {
                text = "删除"
                contentDescription = "删除${action.label}的绑定"
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener {
                    draft.remove(action.id)
                    refreshValue(action.id)
                }
            })
            container.addView(row)
            refreshValue(action.id)
        }

        val dialog = workdayDialog(this)
            .setTitle("按键绑定")
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                KeyBindings.save(this, draft)
                Toast.makeText(this, "按键绑定已保存", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showXiaozhiSettingsDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        fun addLabel(text: String, top: Int = 12) {
            container.addView(TextView(this).apply {
                this.text = text
                textSize = 14f
                setPadding(0, dp(top), 0, dp(2))
            })
        }

        fun addInput(value: String, password: Boolean = false): EditText {
            val input = EditText(this).apply {
                applyDialogBodyTextSize()
                setSingleLine(true)
                inputType = if (password) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT
                }
                setText(value)
                setSelection(text.length)
            }
            container.addView(input)
            return input
        }

        // 总开关：没有麦克风权限时先申请，授权回来再自动打开
        val enableSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "启用小智AI"
            isChecked = MeSettings.isEnabled(this@MainActivity, MeSettings.KEY_XIAOZHI)
        }
        enableSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !hasRecordAudioPermission()) {
                pendingXiaozhiEnableSwitch = enableSwitch
                enableSwitch.isChecked = false
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    REQUEST_XIAOZHI_PERMISSIONS
                )
                return@setOnCheckedChangeListener
            }
            applyXiaozhiEnabled(checked)
        }
        container.addView(enableSwitch)

        container.addView(TextView(this).apply {
            text = "双击确认键开始对话，大屏时钟点中间空白处，小屏双击时间；说话中再点一次可打断"
            textSize = 12f
            setPadding(0, dp(2), 0, dp(6))
        })

        // 激活：状态直接回显在按钮上
        val activationButton = Button(this).apply {
            applyDialogBodyTextSize()
            text = XiaozhiAssistant.activationLabel
            setOnClickListener {
                XiaozhiAssistant.requestActivation()
                this.text = XiaozhiAssistant.activationLabel
            }
        }
        container.addView(activationButton)

        // 设备ID：服务端靠它认设备
        addLabel("设备MAC(唯一标识，默认随机)")
        val deviceIdInput = addInput(XiaozhiDeviceInfo.deviceMac(this@MainActivity))

        container.addView(Button(this).apply {
            applyDialogBodyTextSize()
            text = "随机生成一个"
            setOnClickListener {
                deviceIdInput.setText(XiaozhiDeviceInfo.newMac())
                deviceIdInput.setSelection(deviceIdInput.text.length)
                Toast.makeText(
                    this@MainActivity,
                    "已填新设备ID，保存后需要到 xiaozhi.me 重新绑定",
                    Toast.LENGTH_LONG
                ).show()
            }
        })

        addLabel("静默结束超时")
        val silenceInput = EditText(this).apply {
            applyDialogBodyTextSize()
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText(MeSettings.getXiaozhiSilenceTimeout(this@MainActivity).toString())
        }
        container.addView(silenceInput)

        val autoContinueSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "连续对话"
            isChecked = MeSettings.isXiaozhiAutoContinue(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(autoContinueSwitch)

        val pauseMediaSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "对话时暂停音乐"
            isChecked = MeSettings.isXiaozhiPauseMedia(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(pauseMediaSwitch)

        val micDenoiseSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "麦克风降噪"
            isChecked = MeSettings.isXiaozhiMicDenoise(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(micDenoiseSwitch)

        val autoGainSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "自动增益"
            isChecked = MeSettings.isXiaozhiAutoGain(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(autoGainSwitch)

        // 说话打断：播报中音量突然变高就当成人在说话，直接打断。
        val talkInterruptSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "说话打断"
            isChecked = MeSettings.isXiaozhiTalkInterrupt(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        talkInterruptSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !micDenoiseSwitch.isChecked) {
                micDenoiseSwitch.isChecked = true
            }
        }
        container.addView(talkInterruptSwitch)

        container.addView(TextView(this).apply {
            text = "播报时直接开口就能打断。依赖麦克风降噪的回声消除，降噪关掉时自动不生效"
            textSize = 12f
            setPadding(0, dp(2), 0, dp(6))
        })

        val allowPhotoSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "允许拍照"
            isChecked = MeSettings.isXiaozhiAllowPhoto(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        allowPhotoSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !hasCameraPermission()) {
                pendingXiaozhiPhotoSwitch = allowPhotoSwitch
                allowPhotoSwitch.isChecked = false
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.CAMERA),
                    REQUEST_XIAOZHI_CAMERA_PERMISSION
                )
            }
        }
        container.addView(allowPhotoSwitch)

        // 语音唤醒：需要额外装一个插件 APK，没装就弹窗引导下载
        val wakeDenoiseSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "待机监听唤醒时麦克风降噪"
            isChecked = MeSettings.isXiaozhiWakeDenoise(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
            visibility = if (MeSettings.isXiaozhiVoiceWake(this@MainActivity)) View.VISIBLE else View.GONE
        }
        val wakeKeywordsInput = EditText(this).apply {
            applyDialogBodyTextSize()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            minLines = 6
            setText(MeSettings.getXiaozhiWakeKeywords(this@MainActivity))
        }
        val wakeSensitivityLabel = TextView(this).apply { textSize = 12f }
        val wakeSensitivityBar = SeekBar(this).apply {
            max = 100
            progress = WakeWordDefaults.sensitivityOfThreshold(
                MeSettings.getXiaozhiWakeThreshold(this@MainActivity)
            )
        }
        fun refreshWakeSensitivity() {
            val threshold = WakeWordDefaults.thresholdOfSensitivity(wakeSensitivityBar.progress)
            wakeSensitivityLabel.text = String.format(
                "灵敏度 %d（阈值 %.2f，越大越灵敏）", wakeSensitivityBar.progress, threshold
            )
        }
        wakeSensitivityBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) =
                refreshWakeSensitivity()

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit

            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        refreshWakeSensitivity()

        val wakeSettingsGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (MeSettings.isXiaozhiVoiceWake(this@MainActivity)) View.VISIBLE else View.GONE
            addView(TextView(this@MainActivity).apply {
                text = "唤醒词（一行一个，sherpa 拼音 token 格式，@ 后面是显示名）"
                textSize = 12f
                setPadding(0, dp(6), 0, 0)
            })
            addView(wakeKeywordsInput)
            addView(wakeSensitivityLabel)
            addView(wakeSensitivityBar)
        }

        // AI 降噪：模型和 so 都在唤醒插件里，没装或者版本太旧就走同一套下载引导
        val aiDenoiseSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "AI降噪"
            isChecked = MeSettings.isXiaozhiAiDenoise(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        aiDenoiseSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked) return@setOnCheckedChangeListener
            if (!MeUpdater.isPluginInstalled(this@MainActivity)) {
                aiDenoiseSwitch.isChecked = false
                showVoiceWakeInstallDialog(forDenoise = true)
                return@setOnCheckedChangeListener
            }
            // 关掉两个系统降噪开关
            if (!talkInterruptSwitch.isChecked) micDenoiseSwitch.isChecked = false
            wakeDenoiseSwitch.isChecked = false
        }
        container.addView(aiDenoiseSwitch)

        val voiceWakeSwitch = MaterialSwitch(this).apply {
            applyDialogBodyTextSize()
            text = "语音唤醒"
            isChecked = MeSettings.isXiaozhiVoiceWake(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        voiceWakeSwitch.setOnCheckedChangeListener { _, checked ->
            val visibility = if (checked) View.VISIBLE else View.GONE
            wakeSettingsGroup.visibility = visibility
            wakeDenoiseSwitch.visibility = visibility
            if (!checked) return@setOnCheckedChangeListener
            if (MeUpdater.isPluginInstalled(this@MainActivity)) return@setOnCheckedChangeListener
            // 没装插件：开关弹回去，弹窗问要不要下载
            voiceWakeSwitch.isChecked = false
            showVoiceWakeInstallDialog()
        }
        container.addView(voiceWakeSwitch)
        container.addView(wakeDenoiseSwitch)
        container.addView(wakeSettingsGroup)

        container.addView(TextView(this).apply {
            text = "用「你好小智」唤醒，需先安装「工作咩闹钟语音唤醒插件」"
            textSize = 12f
            setPadding(0, dp(2), 0, dp(6))
        })

        // 只有自建服务器才需要改这两项
        addLabel("WebSocket 地址（默认官方，自建才改）")
        val wsInput = addInput(MeSettings.getXiaozhiWsUrl(this))

        addLabel("Token（填了就直接连，不再走官方激活）")
        val tokenInput = addInput(MeSettings.getXiaozhiToken(this), password = true)

        val scroll = ScrollView(this).apply { addView(container) }

        val dialog = workdayDialog(this)
            .setTitle("小智AI")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .setPositiveButton("保存") { _, _ ->
                saveXiaozhiSettings(
                    deviceIdInput, wsInput, tokenInput, silenceInput,
                    autoContinueSwitch, pauseMediaSwitch, micDenoiseSwitch, autoGainSwitch,
                    aiDenoiseSwitch, allowPhotoSwitch,
                    voiceWakeSwitch, talkInterruptSwitch, wakeDenoiseSwitch,
                    wakeKeywordsInput, wakeSensitivityBar
                )
                XiaozhiAssistant.reloadConfig()
                MeService.me?.syncXiaozhiSetting()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            }
            .create()

        // 激活要走 OTA + 轮询，按钮文字得跟着刷
        val activationRefresher = object : Runnable {
            override fun run() {
                activationButton.text = XiaozhiAssistant.activationLabel
                mainHandler.postDelayed(this, 800L)
            }
        }
        dialog.setOnShowListener { mainHandler.postDelayed(activationRefresher, 800L) }
        dialog.setOnDismissListener {
            mainHandler.removeCallbacks(activationRefresher)
            consoleMenu?.updateEntries(settingsMenuEntries())
        }
        dialog.show()
    }

    private fun showWomicMicSettingsDialog() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        // 功能总开关：没有麦克风权限时先申请，授权回来再自动打开
        val enableSwitch = MaterialSwitch(this).apply {
            text = "启用WoMic麦克风"
            isChecked = MeSettings.isWomicMicEnabled(this@MainActivity)
        }
        enableSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !hasRecordAudioPermission()) {
                pendingWomicMicEnableSwitch = enableSwitch
                enableSwitch.isChecked = false
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.RECORD_AUDIO),
                    REQUEST_WOMIC_MIC_PERMISSION
                )
                return@setOnCheckedChangeListener
            }
            applyWomicMicEnabled(checked)
        }
        container.addView(enableSwitch)

        container.addView(TextView(this).apply {
            text = "开启后用WoMic官方的电脑客户端Wi-Fi模式连接左上角IP"
            textSize = 12f
            setPadding(0, dp(2), 0, dp(6))
        })

        // 蓝牙连接服务：从属于上面的总开关，Android 12+ 需要 BLUETOOTH_CONNECT，授权回来再自动打开
        val bluetoothSwitch = MaterialSwitch(this).apply {
            text = "蓝牙连接服务"
            isChecked = MeSettings.isWomicBluetoothEnabled(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        bluetoothSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !hasBluetoothConnectPermission()) {
                pendingWomicBluetoothSwitch = bluetoothSwitch
                bluetoothSwitch.isChecked = false
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                    REQUEST_WOMIC_BLUETOOTH_PERMISSION
                )
                return@setOnCheckedChangeListener
            }
            applyWomicBluetoothEnabled(checked)
        }
        container.addView(bluetoothSwitch)

        val micDenoiseSwitch = MaterialSwitch(this).apply {
            text = "麦克风降噪"
            isChecked = MeSettings.isWomicMicDenoise(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(micDenoiseSwitch)

        val autoGainSwitch = MaterialSwitch(this).apply {
            text = "自动增益"
            isChecked = MeSettings.isWomicMicAutoGain(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(autoGainSwitch)

        // AI 降噪：模型和 so 都在唤醒插件里，没装或者版本太旧就走同一套下载引导
        val aiDenoiseSwitch = MaterialSwitch(this).apply {
            text = "AI降噪"
            isChecked = MeSettings.isWomicMicAiDenoise(this@MainActivity)
            setPadding(0, dp(10), 0, 0)
        }
        aiDenoiseSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked) return@setOnCheckedChangeListener
            if (!MeUpdater.isPluginInstalled(this@MainActivity)) {
                aiDenoiseSwitch.isChecked = false
                showVoiceWakeInstallDialog(forDenoise = true)
                return@setOnCheckedChangeListener
            }
            // AI 降噪开了就关掉系统麦克风降噪，两者别叠一起
            micDenoiseSwitch.isChecked = false
        }
        container.addView(aiDenoiseSwitch)

        container.addView(TextView(this).apply {
            text = "AI降噪需要安装语音唤醒插件，保存后下次采集生效"
            textSize = 12f
            setPadding(0, dp(2), 0, dp(6))
        })

        val scroll = ScrollView(this).apply { addView(container) }

        workdayDialog(this)
            .setTitle("WoMic麦克风")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .setPositiveButton("保存") { _, _ ->
                saveWomicMicSettings(micDenoiseSwitch, autoGainSwitch, aiDenoiseSwitch)
                MeService.me?.syncWomicMicSetting()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            }
            .setOnDismissListener {
                consoleMenu?.updateEntries(settingsMenuEntries())
            }
            .show()
    }

    private fun saveWomicMicSettings(
        micDenoiseSwitch: MaterialSwitch,
        autoGainSwitch: MaterialSwitch,
        aiDenoiseSwitch: MaterialSwitch
    ) {
        MeSettings.setWomicMicDenoise(this, micDenoiseSwitch.isChecked)
        MeSettings.setWomicMicAutoGain(this, autoGainSwitch.isChecked)
        MeSettings.setWomicMicAiDenoise(this, aiDenoiseSwitch.isChecked)
    }

    /**
     * 插件没装、或者版本低于 [MeUpdater.PLUGIN_MIN_VERSION_CODE] 时弹这个：
     * 下载走 MeUpdater 那套（GitHub Release 固定 tag=voicewake），下载完自动拉起安装器；
     * 装完回来再点一次开关就能开了。
     *
     * @param forDenoise 是「AI 降噪」触发的，正文换成降噪的说法
     */
    private fun showVoiceWakeInstallDialog(forDenoise: Boolean = false) {
        val installedVersion = MeUpdater.pluginVersionName(this)
        val state = if (installedVersion == null) {
            "当前未安装"
        } else {
            "当前已装 $installedVersion，需要更新"
        }
        workdayDialog(this)
            .setTitle(if (installedVersion == null) "需要语音唤醒插件" else "需要更新语音唤醒插件")
            .setMessage(
                (if (forDenoise) {
                    "AI降噪功能放在语音唤醒插件里（约 40MB），装完才能开启。\n\n"
                } else {
                    "语音唤醒功能放在单独的插件里（约 40MB），装完才能开启。\n\n"
                }) + state + "\n安装后请重启APP"
            )
            .setPositiveButton(if (installedVersion == null) "下载" else "更新") { _, _ ->
                Toast.makeText(this, "开始下载，完成后会弹出安装", Toast.LENGTH_SHORT).show()
                MeUpdater.installPlugin(this)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun saveXiaozhiSettings(
        deviceIdInput: EditText,
        wsInput: EditText,
        tokenInput: EditText,
        silenceInput: EditText,
        autoContinueSwitch: MaterialSwitch,
        pauseMediaSwitch: MaterialSwitch,
        micDenoiseSwitch: MaterialSwitch,
        autoGainSwitch: MaterialSwitch,
        aiDenoiseSwitch: MaterialSwitch,
        allowPhotoSwitch: MaterialSwitch,
        voiceWakeSwitch: MaterialSwitch,
        talkInterruptSwitch: MaterialSwitch,
        wakeDenoiseSwitch: MaterialSwitch,
        wakeKeywordsInput: EditText,
        wakeSensitivityBar: SeekBar
    ) {
        // 清空输入框视为重新随机一个，避免存空值后每次启动都变
        MeSettings.setXiaozhiDeviceMac(
            this,
            XiaozhiDeviceInfo.normalizeMac(deviceIdInput.text.toString())
        )
        MeSettings.setXiaozhiWsUrl(this, wsInput.text.toString())
        MeSettings.setXiaozhiToken(this, tokenInput.text.toString())
        MeSettings.setXiaozhiSilenceTimeout(
            this,
            silenceInput.text.toString().toIntOrNull() ?: MeSettings.DEFAULT_XIAOZHI_SILENCE_TIMEOUT
        )
        MeSettings.setXiaozhiAutoContinue(this, autoContinueSwitch.isChecked)
        MeSettings.setXiaozhiPauseMedia(this, pauseMediaSwitch.isChecked)
        MeSettings.setXiaozhiMicDenoise(this, micDenoiseSwitch.isChecked)
        MeSettings.setXiaozhiAutoGain(this, autoGainSwitch.isChecked)
        MeSettings.setXiaozhiAiDenoise(this, aiDenoiseSwitch.isChecked)
        MeSettings.setXiaozhiAllowPhoto(this, allowPhotoSwitch.isChecked)
        MeSettings.setXiaozhiVoiceWake(this, voiceWakeSwitch.isChecked)
        MeSettings.setXiaozhiTalkInterrupt(this, talkInterruptSwitch.isChecked)
        MeSettings.setXiaozhiWakeDenoise(this, wakeDenoiseSwitch.isChecked)
        MeSettings.setXiaozhiWakeKeywords(this, wakeKeywordsInput.text.toString())
        MeSettings.setXiaozhiWakeThreshold(
            this,
            WakeWordDefaults.thresholdOfSensitivity(wakeSensitivityBar.progress)
        )
    }

    /**
     * 电池优化白名单：Doze 下系统会挂起后台网络、推迟闹钟，闹钟类应用要主动申请豁免。
     * 点了"暂不"下次启动还会提示，直到真正加入白名单。
     */
    private fun requestIgnoreBatteryOptimizationsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return
        }
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
            return
        }
        if (isFinishing) {
            return
        }
        workdayDialog(this)
            .setTitle("允许后台运行")
            .setMessage("系统在息屏后会限制后台网络并推迟闹钟。将本应用加入电池优化白名单，闹钟和局域网访问才稳定。")
            .setPositiveButton("去设置") { _, _ ->
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            "package:$packageName".toUri()
                        )
                    )
                } catch (e: Exception) {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                "package:$packageName".toUri()
                            )
                        )
                    } catch (e2: Exception) {
                        Toast.makeText(this, "打开电池优化设置失败", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("暂不", null)
            .show()
    }

    private fun requestNotificationListenerPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) {
            Toast.makeText(this, "当前系统不支持通知读取权限", Toast.LENGTH_LONG).show()
            return
        }

        if (isNotificationListenerEnabled()) {
            Toast.makeText(this, "通知读取权限已授权", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            Toast.makeText(this, "请开启${getString(R.string.app_name)}通知读取权限", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                Toast.makeText(this, "请在系统设置中开启通知读取权限", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "打开通知读取权限设置失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) {
            return false
        }
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        val expectedComponent = ComponentName(this, MeNotificationListenerService::class.java)
        return enabledListeners.split(":").any { listener ->
            val component = ComponentName.unflattenFromString(listener)
            component?.packageName == expectedComponent.packageName &&
                    component.className == expectedComponent.className
        }
    }

    private fun exitApp() {
        Toast.makeText(this, "${this.getString(R.string.app_name)} 服务已停止", Toast.LENGTH_SHORT).show()
        onDestroy()
        // 主动退出：NEXTWAKE 一起取消，否则过一会儿又会被闹钟拉起来
        MeService.me?.let {
            it.cancelNextWakeOnDestroy = true
            it.cancelNextWakeAlarm()
            it.stopSelf()
        }
        exitProcess(0)
    }

    fun shellOnEnter() {
        val shellInput = findViewById<EditText>(R.id.shellInput)
        val cmd = shellInput.text.toString()
        if (cmd.isBlank()) return
        shellInput.setText("")
        print2LogView("> $cmd")
        MeService.me?.send2Shell(cmd)
        shellInput.requestFocus()
    }

    override fun onDestroy() {
        menuAnimator?.cancel()
        clockStyleDialog?.dismiss()
        mainHandler.removeCallbacks(refreshLogView)
        mainHandler.removeCallbacks(dpadCenterLongPressRunnable)
        print2LogView("控制台退出...")
//        mediaButtonReceiverDestroy()
//        stopService(Intent(this, MeService::class.java))
//        Toast.makeText(this, "${this.getString(R.string.app_name)} 在后台运行", Toast.LENGTH_SHORT).show()
        me = null
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (consoleMenu != null) {
            closeSettingsMenu()
            return
        }
        // 默认时钟模式的设备 返回退到全屏时钟
        if (useClockMode) {
            MeSettings.applyClockTheme(this)
            val intent = MeSettings.createClockIntent(this)
            intent.putExtra("clockMode", true)
            startActivity(intent)
        } else {
            super.onBackPressed()
        }
    }

    override fun dispatchKeyEvent(keyEvent: KeyEvent?): Boolean {
        // 菜单打开时按键不劫持：原样交给系统，也别喂给双击判定
        if (dpadPassthrough || consoleMenu != null) {
            if (keyEvent?.action == KeyEvent.ACTION_UP && keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                dpadCenterLongPressTriggered = false
            }
            return super.dispatchKeyEvent(keyEvent)
        }
        val focused = currentFocus
        val controlsHaveFocus = focused?.parent == findViewById<View>(R.id.console_actions) && focused != null
        val keyCode = keyEvent?.keyCode
        // Keep the physical media shortcuts when the console itself is focused, but give
        // navigation/confirm keys to a toolbar button once the user explicitly focuses it.
        if (keyCode == KeyEvent.KEYCODE_TAB || (controlsHaveFocus && keyCode in setOf(
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER
            ))) {
            return super.dispatchKeyEvent(keyEvent)
        }
        val xiaozhiEnabled = MeSettings.xiaozhiEnabled
        // 方便按键机操作
        if (findViewById<EditText>(R.id.shellInput).text.toString() == "") {
            when (keyEvent?.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                        // 小智启用时先判双击：第二击直接唤醒，不排菜单
                        if (keyEvent.repeatCount == 0 && xiaozhiEnabled &&
                            xiaozhiClickGate.onDown(
                                System.currentTimeMillis(),
                                true
                            ) == DoubleClickGate.DownResult.DOUBLE
                        ) {
                            mainHandler.removeCallbacks(dpadCenterLongPressRunnable)
                            dpadCenterLongPressTriggered = false
                            xiaozhiPressConsumed = true
                            print2LogView("双击 唤醒小智")
                            XiaozhiAssistant.start()
                            return true
                        }
                        if (!dpadCenterLongPressTriggered) {
                            mainHandler.postDelayed(
                                dpadCenterLongPressRunnable,
                                DPAD_CENTER_LONG_PRESS_DELAY_MS
                            )
                        }
                        return true
                    }
                    if (MeService.me?.keyHandle(keyEvent.keyCode, true, keyEvent.repeatCount) == true) {
                        return true
                    }
                }
                KeyEvent.ACTION_UP -> {
                    if (keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                        if (xiaozhiPressConsumed) {
                            xiaozhiPressConsumed = false
                            return true
                        }
                        mainHandler.removeCallbacks(dpadCenterLongPressRunnable)
                        val wasLongPress = dpadCenterLongPressTriggered
                        dpadCenterLongPressTriggered = false
                        if (wasLongPress) return true
                        if (xiaozhiEnabled) {
                            // 启用双击后单击要等一个双击窗口，确认不是双击再执行
                            when (xiaozhiClickGate.onUp(System.currentTimeMillis(), true, false)) {
                                DoubleClickGate.UpResult.DEFER -> {
                                    val runnable = Runnable {
                                        pendingCenterClickRunnable = null
                                        if (xiaozhiClickGate.consumeSingle()) {
                                            MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER)
                                        }
                                    }
                                    pendingCenterClickRunnable = runnable
                                    mainHandler.postDelayed(runnable, 300L)
                                    return true
                                }
                                else -> return true
                            }
                        }
                        if (MeService.me?.keyHandleAction(KeyEvent.KEYCODE_DPAD_CENTER) == true) {
                            return true
                        }
                    } else if (keyEvent.keyCode == KeyEvent.KEYCODE_CALL) {
                        exitApp()
                    } else if (MeService.me?.keyHandle(keyEvent.keyCode, false, keyEvent.repeatCount) == true) {
                        return true
                    }
                }
            }
        } else if (keyEvent?.action == KeyEvent.ACTION_UP && keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            // 多亲这个系统不知道怎么回事不会调用setOnEditorActionListener
            shellOnEnter()
        }
        return super.dispatchKeyEvent(keyEvent)
    }

    /**
     * 将日志打印到logView
     */
    fun print2LogView(s:String) {
        MeService.me?.print2LogView(s)
    }

    fun show2LogView() {
        if (isActivityVisible && logRefreshPending.compareAndSet(false, true)) {
            mainHandler.postDelayed(refreshLogView, LOG_REFRESH_DELAY_MILLIS)
        }
    }

    fun updatePlaybackButton(showPause: Boolean) {
        runOnUiThread {
            if (::playButton.isInitialized) {
                playButton.isSelected = showPause
                playButton.contentDescription = if (showPause) "暂停" else "播放"
            }
        }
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
                    MediaSessionCompat(this@MainActivity, "WorkdayAlarmClock", this, null).apply {
                        //指明支持的按键信息类型
                        setFlags(
                            MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
                        )

                        setCallback(object : MediaSessionCompat.Callback() {
                            override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
                                MeMediaButtonReceiver().onReceive(this@MainActivity, mediaButtonEvent)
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
