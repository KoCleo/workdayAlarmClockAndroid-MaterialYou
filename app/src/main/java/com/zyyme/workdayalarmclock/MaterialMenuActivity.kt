package com.zyyme.workdayalarmclock

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.google.android.material.R.attr
import com.google.android.material.R.style
import com.google.android.material.color.DynamicColors

internal data class MaterialMenuEntry(val id: Int, val group: String, val title: String,
    val detail: String? = null, val checked: Boolean? = null, val settingKey: String? = null,
    val enabled: Boolean = true)

/** An in-task settings page shared by the console and both clock modes. */
class MaterialMenuActivity : ScreenShapeActivity() {
    companion object {
        internal const val REQUEST = 180
        internal const val ACTION = "action"
        private const val ENTRIES = "menu_entries"
        private const val TITLE = "menu_title"
        private const val LIGHT = "menu_light"

        internal fun open(host: Activity, title: String, entries: List<MaterialMenuEntry>, light: Boolean = false) {
            host.startActivityForResult(Intent(host, MaterialMenuActivity::class.java)
                .putExtra(TITLE, title).putExtra(LIGHT, light)
                .putParcelableArrayListExtra(ENTRIES, ArrayList(entries.map { entry ->
                    Bundle().apply {
                        putInt(ACTION, entry.id)
                        putString("group", entry.group)
                        putString("label", entry.title)
                        putString("detail", entry.detail)
                        entry.checked?.let { putBoolean("checked", it) }
                        putString("key", entry.settingKey)
                        putBoolean("enabled", entry.enabled)
                    }
                })), REQUEST)
        }
    }

    private lateinit var modeDetail: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var menuTitle: TextView
    private lateinit var scroll: ScrollView
    private lateinit var viewportRows: ScreenViewportRows

    override fun onScreenOutlineChanged() {
        if (!::viewportRows.isInitialized) return
        modeDetail.text = displayModeDetail()
        fitMenuTitle()
        val lp = scroll.layoutParams as LinearLayout.LayoutParams
        val line = screenShape.listEndInset(dp(52))
        if (lp.bottomMargin != line) {
            lp.bottomMargin = line
            scroll.layoutParams = lp
        }
        viewportRows.schedule()
    }

    private fun fitMenuTitle() {
        val shape = screenShape.geometry
        val compact = shape.mode == ScreenMode.ROUND ||
            (shape.mode == ScreenMode.FLAT && shape.width < dp(420))
        val rowHeight = maxOf(dp(if (compact) 44 else 48), menuTitle.lineHeight + dp(8))
        val titleWidth = kotlin.math.ceil(menuTitle.paint.measureText(menuTitle.text.toString()).toDouble()).toInt()
        screenShape.fitHeader(toolbar, headerHeight = rowHeight,
            desiredWidth = if (compact) dp(68) + titleWidth else null)
        if (!shape.curved) toolbar.setSafePadding(dp(8), 0, dp(12), 0)
    }

    private fun displayModeDetail(): String = ScreenMode.read(this).label

    private fun showDisplayModes() {
        val modes = ScreenMode.values()
        val labels = modes.map { it.label }.toTypedArray()
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
        // The standard dialog title leaves less than three full radio rows on short watch screens.
        if (screenShape.geometry.height in 1 until dp(320)) {
            builder.setCustomTitle(TextView(this).apply {
                text = "显示模式"
                TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Workday_CompactTitle)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(40)
                setPadding(dp(24), 0, dp(24), 0)
            })
        } else builder.setTitle("显示模式")
        builder.setSingleChoiceItems(labels, modes.indexOf(ScreenMode.read(this))) { dialog, index ->
            ScreenMode.select(this, modes[index])
            modeDetail.text = displayModeDetail()
            screenShape.refresh()
            dialog.dismiss()
        }.show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (intent.getBooleanExtra(LIGHT, false)) setTheme(R.style.Theme_Workday_Material_Light)
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        val surface = colorRole(attr.colorSurface)
        val onSurface = colorRole(attr.colorOnSurface)
        val onVariant = colorRole(attr.colorOnSurfaceVariant)
        val primary = colorRole(attr.colorPrimary)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
        }
        toolbar = LinearLayout(this).apply {
            id = R.id.material_menu_toolbar
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(tonalSurface(.06f))
            addView(AppCompatImageButton(context).apply {
                setImageResource(R.drawable.ui_back)
                contentDescription = "返回"
                styleIcon(android.graphics.Color.TRANSPARENT, onSurface, inset = 4)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(48), -1))
            menuTitle = TextView(context).apply {
                text = intent.getStringExtra(TITLE).orEmpty()
                TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Workday_CompactTitle)
                setTextColor(onSurface)
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                ViewCompat.setAccessibilityHeading(this, true)
            }
            addView(menuTitle, LinearLayout.LayoutParams(0, -1, 1f).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(48)))
        scroll = ScrollView(this).apply {
            id = R.id.material_menu_scroll
            clipToPadding = false
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(5), 0, dp(12))
        }
        scroll.addView(FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        setContentView(root)
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(6))
            minimumHeight = dp(48)
            addView(TextView(context).apply {
                text = "显示模式"
                TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodyLarge)
                setTextColor(onSurface)
            })
            modeDetail = TextView(context).apply {
                text = displayModeDetail()
                TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodySmall)
                setTextColor(onVariant)
            }
            addView(modeDetail)
            isFocusable = true
            styleFullWidthListRow(onSurface)
            setOnClickListener { showDisplayModes() }
        }
        list.addView(modeRow, LinearLayout.LayoutParams(-1, -2))
        viewportRows = ScreenViewportRows(screenShape, scroll, list) { row, left, right ->
            if (row is LinearLayout && row.orientation == LinearLayout.HORIZONTAL && row.childCount == 2) {
                val labels = row.getChildAt(0)
                val action = row.getChildAt(1)
                labels.translationX = left.toFloat()
                action.translationX = -right.toFloat()
                labels.pivotX = 0f
                val available = labels.width - left - right
                val scale = (available.toFloat() / labels.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                labels.scaleX = scale
                labels.scaleY = scale
                labels.alpha = ((available - dp(24)) / dp(56).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            } else if (row === modeRow) {
                // Only move the labels on curved displays; the focused background stays full width.
                val scale = ((row.width - left - right).toFloat() / row.width.coerceAtLeast(1)).coerceIn(.4f, 1f)
                for (i in 0 until modeRow.childCount) {
                    val label = modeRow.getChildAt(i)
                    label.pivotX = 0f
                    label.translationX = left.toFloat()
                    label.scaleX = scale
                    label.scaleY = scale
                }
            } else if (row is TextView) {
                val available = (row.width - left - right).coerceAtLeast(0)
                row.pivotX = 0f
                val scale = (available.toFloat() / row.width.coerceAtLeast(1)).coerceIn(.40f, 1f)
                row.scaleX = scale
                row.scaleY = scale
                row.translationX = left.toFloat()
                row.alpha = if (available >= dp(64)) 1f else (available / dp(64).toFloat()).coerceIn(0f, 1f)
            }
        }
        scroll.viewTreeObserver.addOnScrollChangedListener { viewportRows.schedule() }
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> viewportRows.schedule() }
        var refreshDeskClockAvailability: (() -> Unit)? = null
        var group: String? = null
        for (entry in intent.getParcelableArrayListExtra<Bundle>(ENTRIES).orEmpty()) {
            val section = entry.getString("group")
            if (section != group) {
                if (group != null) list.addView(View(this).apply {
                    setBackgroundColor(colorRole(attr.colorSurfaceVariant))
                    ViewCompat.setImportantForAccessibility(this, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO)
                }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(4) })
                group = section
                list.addView(TextView(this).apply {
                    text = section
                    TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_LabelLarge)
                    setTextColor(primary)
                    setPadding(dp(16), dp(12), dp(16), dp(4))
                    ViewCompat.setAccessibilityHeading(this, true)
                })
            }
            val key = entry.getString("key")
            val hasCheck = entry.containsKey("checked")
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(4), dp(16), dp(4))
                styleFullWidthListRow(onSurface)
                isFocusable = true
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = entry.getString("label")
                TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodyLarge)
                setTextColor(onSurface)
            })
            entry.getString("detail")?.let { detail ->
                labels.addView(TextView(this).apply {
                    text = detail
                    maxWidth = dp(360)
                    TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodySmall)
                    setTextColor(onVariant)
                })
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            if (hasCheck) {
                val toggle = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
                    isChecked = if (key != null) MeSettings.isEnabled(context, key, entry.getBoolean("checked"))
                        else entry.getBoolean("checked")
                    isClickable = false
                    isFocusable = false
                    ViewCompat.setImportantForAccessibility(this, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO)
                }
                row.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply {
                    androidx.core.view.MarginLayoutParamsCompat.setMarginStart(this, dp(16))
                })
                fun describeToggle() {
                    row.contentDescription = listOfNotNull(entry.getString("label"), entry.getString("detail"),
                        if (toggle.isChecked) "开" else "关").joinToString("，")
                }
                describeToggle()
                if (key == MeSettings.KEY_DESK_CLOCK) {
                    refreshDeskClockAvailability = {
                        val available = MeSettings.isEnabled(this, MeSettings.KEY_CLOCK)
                        row.isEnabled = available
                        row.isFocusable = available
                        row.isClickable = available
                        toggle.isEnabled = available
                        labels.alpha = if (available) 1f else .38f
                        describeToggle()
                        if (!available) row.contentDescription = "${row.contentDescription}，请先开启时钟模式"
                    }
                }
                if (key != null) row.setOnClickListener {
                    toggle.isChecked = !toggle.isChecked
                    MeSettings.setEnabled(this, key, toggle.isChecked)
                    describeToggle()
                    if (key == MeSettings.KEY_CLOCK) refreshDeskClockAvailability?.invoke()
                    if (key == MeSettings.KEY_AUTO_UPDATE && toggle.isChecked) {
                        MeUpdater.autoSilentUpdate(this, checkNow = true)
                    }
                } else row.setOnClickListener { select(entry) }
            } else {
                row.addView(AppCompatImageView(this).apply {
                    setImageResource(R.drawable.ui_chevron)
                    supportImageTintList = ColorStateList.valueOf(onVariant)
                    ViewCompat.setImportantForAccessibility(this, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO)
                    if (android.os.Build.VERSION.SDK_INT >= 17 && resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                row.setOnClickListener { select(entry) }
            }
            if (!entry.getBoolean("enabled", true)) {
                row.isEnabled = false
                row.isFocusable = false
                row.setOnClickListener(null)
                row.isClickable = false
                row.alpha = .38f
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        refreshDeskClockAvailability?.invoke()
    }

    private fun select(entry: Bundle) {
        setResult(RESULT_OK, Intent().putExtra(ACTION, entry.getInt(ACTION)))
        finish()
    }
}
