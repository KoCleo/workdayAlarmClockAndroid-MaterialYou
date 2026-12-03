package com.zyyme.workdayalarmclock.applist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.graphics.Color
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.widget.TextViewCompat
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import com.google.android.material.R.attr
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zyyme.workdayalarmclock.colorRole
import com.zyyme.workdayalarmclock.materialStateLayer
import com.zyyme.workdayalarmclock.styleIcon
import com.zyyme.workdayalarmclock.tonalSurface
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zyyme.workdayalarmclock.HomeLauncherActivity
import com.zyyme.workdayalarmclock.MeSettings
import com.zyyme.workdayalarmclock.ScreenShapeActivity
import com.zyyme.workdayalarmclock.ScreenViewportRows
import com.zyyme.workdayalarmclock.fitHeader
import com.zyyme.workdayalarmclock.listEndInset
import com.zyyme.workdayalarmclock.setSafePadding
import com.zyyme.workdayalarmclock.dp
import com.zyyme.workdayalarmclock.R
import com.zyyme.workdayalarmclock.StartupAppHelper
import java.util.concurrent.Executors

/**
 * 应用列表
 * 实现一个简单的启动器功能，目的是代替启动器实现开机启动
 */
class AppListActivity : ScreenShapeActivity() {

    private lateinit var adapter: AppAdapter
    private lateinit var viewportRows: ScreenViewportRows
    private lateinit var etSearch: EditText
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appLoadExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var isActivityDestroyed = false
    private val PREFS_NAME = "app_list"
    private val KEY_PINNED_APPS = "pinned_apps"
    private var returnPackage: String? = null
    private var isHomeOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        setContentView(R.layout.activity_app_list)
        findViewById<View>(R.id.ll_top_bar).setBackgroundColor(tonalSurface(.06f))
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val rootView = findViewById<View>(R.id.root_app_list)
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        etSearch = findViewById(R.id.et_search)
        btnBack.styleIcon(Color.TRANSPARENT, colorRole(attr.colorOnSurface), inset = 4,
            focusInk = colorRole(attr.colorPrimary))
        ViewCompat.setBackground(etSearch, materialStateLayer(tonalSurface(.09f), colorRole(attr.colorPrimary), 22))
        etSearch.setPadding(dp(14), dp(6), dp(14), dp(6))
        AppCompatResources.getDrawable(this, R.drawable.app_search)?.let { icon ->
            val tinted = DrawableCompat.wrap(icon).mutate()
            DrawableCompat.setTint(tinted, colorRole(attr.colorOnSurfaceVariant))
            TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(etSearch, tinted, null, null, null)
            etSearch.compoundDrawablePadding = dp(10)
        }
        val rvApps = findViewById<RecyclerView>(R.id.rv_apps)
        // 列表
        rvApps.layoutManager = LinearLayoutManager(this)
        // 网格
        // rvApps.layoutManager = GridLayoutManager(this, 4)
        rootView.requestFocus()

        btnBack.setOnClickListener {
            onBackPressed()
        }
        returnPackage = intent.getStringExtra(HomeLauncherActivity.Companion.EXTRA_RETURN_PACKAGE)
        isHomeOpen = intent.getBooleanExtra(HomeLauncherActivity.Companion.EXTRA_IS_HOME_OPEN, false)

        adapter = AppAdapter(mutableListOf(), { appInfo ->
            // 点击 打开应用
            openApp(appInfo)
        }, { appInfo ->
            // 置顶应用
            togglePinApp(appInfo.packageName)
            refreshAppList()
//            rvApps.scrollToPosition(0)
        }, { appInfo ->
            // 打开应用详情
            openAppInfo(appInfo.packageName)
        }, { appInfo ->
            // 整体长按显示菜单
            showAppMenu(appInfo)
        })
        rvApps.adapter = adapter
        rvApps.isVerticalScrollBarEnabled = false
        viewportRows = ScreenViewportRows(screenShape, rvApps, rvApps) { row, left, right ->
            val icon = row.findViewById<View>(R.id.iv_app_icon) ?: return@ScreenViewportRows
            val title = row.findViewById<View>(R.id.tv_app_name)
            icon.translationX = left.toFloat()
            title.translationX = left.toFloat()
            title.pivotX = 0f
            val available = title.width - left - right
            val scale = (available.toFloat() / title.width.coerceAtLeast(1)).coerceIn(.78f, 1f)
            title.scaleX = scale
            title.scaleY = scale
            title.alpha = ((available - dp(30)) / dp(64).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        }
        rvApps.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = viewportRows.schedule()
        })
        rvApps.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> viewportRows.schedule() }
        rvApps.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) = viewportRows.schedule()
            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter.filter(s.toString())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        disableSearchKeyboardOnFocus()
        etSearch.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                showKeyboard()
            }
            false
        }

        etSearch.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                showKeyboard()
                return@setOnKeyListener true
            }
            false
        }

        loadAppsAsync()
    }

    override fun onScreenOutlineChanged() {
        if (!::viewportRows.isInitialized) return
        screenShape.fitHeader(findViewById(R.id.ll_top_bar), headerHeight = dp(48),
            desiredWidth = if (screenShape.geometry.mode == com.zyyme.workdayalarmclock.ScreenMode.FLAT) dp(156) else null)
        val list = findViewById<RecyclerView>(R.id.rv_apps)
        val bottom = screenShape.listEndInset(dp(68))
        val lp = list.layoutParams as ViewGroup.MarginLayoutParams
        if (lp.bottomMargin != bottom) {
            lp.bottomMargin = bottom
            list.layoutParams = lp
        }
        list.setSafePadding(0, dp(4), 0, dp(4))
        viewportRows.schedule()
    }

    private fun showAppMenu(appInfo: AppInfo) {
        val isStartupApp = StartupAppHelper.isStartupApp(this, appInfo.packageName)
        val items = arrayOf(
            if (appInfo.isPinned) "取消置顶" else "置顶",
            if (isStartupApp) "取消开机启动" else "加入开机启动",
            "应用信息",
            "复制包名",
            "返回"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle(appInfo.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        togglePinApp(appInfo.packageName)
                        refreshAppList()
                    }
                    1 -> {
                        val enabled = StartupAppHelper.toggleStartupApp(this, appInfo.packageName)
                        Toast.makeText(
                            this,
                            if (enabled) "已加入开机序列" else "已从开机序列移除",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    2 -> openAppInfo(appInfo.packageName)
                    3 -> copyPackageName(appInfo.packageName)
                }
            }
            .show()
    }

    private fun openApp(appInfo: AppInfo) {
        val launchIntent = packageManager.getLaunchIntentForPackage(appInfo.packageName)
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun openAppInfo(packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun copyPackageName(packageName: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("packageName", packageName))
        Toast.makeText(this, "已复制包名", Toast.LENGTH_SHORT).show()
    }

    private fun getPinnedApps(): Set<String> {
        val prefs = getSharedPreferences(StartupAppHelper.PREFS_NAME, MODE_PRIVATE)
        return prefs.getStringSet(StartupAppHelper.KEY_PINNED_APPS, emptySet()) ?: emptySet()
    }

    private fun togglePinApp(packageName: String) {
        val prefs = getSharedPreferences(StartupAppHelper.PREFS_NAME, MODE_PRIVATE)
        val pinnedApps = getPinnedApps().toMutableSet()
        if (pinnedApps.contains(packageName)) {
            pinnedApps.remove(packageName)
        } else {
            pinnedApps.add(packageName)
        }
        prefs.edit().putStringSet(StartupAppHelper.KEY_PINNED_APPS, pinnedApps).apply()
    }

    private fun refreshAppList() {
        loadAppsAsync()
    }

    private fun loadAppsAsync() {
        appLoadExecutor.execute {
            val apps = getLaunchableApps()
            mainHandler.post {
                if (!isActivityDestroyed) {
                    adapter.updateData(apps)
                }
            }
        }
    }

    private fun showKeyboard() {
        enableSearchKeyboardOnFocus()
        etSearch.requestFocus()
        etSearch.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT)
            etSearch.postDelayed({
                if (!isActivityDestroyed) {
                    disableSearchKeyboardOnFocus()
                }
            }, 200)
        }
    }

    private fun enableSearchKeyboardOnFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            etSearch.showSoftInputOnFocus = true
        }
    }

    private fun disableSearchKeyboardOnFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            etSearch.showSoftInputOnFocus = false
        }
    }

    private fun getLaunchableApps(): List<AppInfo> {
        val appList = mutableListOf<AppInfo>()
        val intent = Intent(Intent.ACTION_MAIN, null)
        intent.addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = packageManager.queryIntentActivities(intent, 0)
        val pinnedApps = getPinnedApps()

        for (resolveInfo in resolveInfos) {
            val name = resolveInfo.loadLabel(packageManager).toString()
            val packageName = resolveInfo.activityInfo.packageName
            val isPinned = pinnedApps.contains(packageName)
            appList.add(AppInfo(name, packageName, resolveInfo, isPinned))
        }

        // 置顶应用在前，其余名称排序
        return appList.sortedWith(compareByDescending<AppInfo> { it.isPinned } .thenBy { it.name })
    }

    override fun onBackPressed() {
        if (isHomeOpen) {
            // 因为如果是home打开的，那么现在栈全部退完了，需要手动的开一下clock/desk，不然会陷入一个魔幻的home循环
            MeSettings.applyClockTheme(this)
            val intent =  MeSettings.createClockIntent(this).apply {
                putExtra("clockMode", true)
                putExtra(HomeLauncherActivity.Companion.EXTRA_RETURN_PACKAGE, returnPackage)
            }
            startActivity(intent)
        }
        finish()
    }

    override fun onDestroy() {
        isActivityDestroyed = true
        appLoadExecutor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        adapter.release()
        super.onDestroy()
    }
}
