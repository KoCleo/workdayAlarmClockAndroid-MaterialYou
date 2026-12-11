package com.zyyme.workdayalarmclock

import android.content.res.ColorStateList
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

internal data class MaterialMenuEntry(val id: Int, val group: String, val title: String,
    val detail: String? = null, val checked: Boolean? = null, val settingKey: String? = null,
    val enabled: Boolean = true)

internal class MaterialMenuPage(private val host: ScreenShapeActivity, private val pageTitle: String,
    private val onClose: () -> Unit, private val onAction: (Int) -> Unit,
    private val showScreenMode: Boolean = false) {
    private lateinit var modeDetail: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var menuTitle: TextView
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private val rowRefreshers = mutableListOf<(MaterialMenuEntry) -> Unit>()
    var scrollY: Int
        get() = scroll.scrollY
        set(value) { scroll.post { scroll.scrollTo(0, value) } }
    val view = buildView()
    private lateinit var viewportRows: ScreenViewportRows

    fun onScreenOutlineChanged() = with(host) {
        if (!::viewportRows.isInitialized) return@with
        if (::modeDetail.isInitialized) modeDetail.text = displayModeDetail()
        fitMenuTitle()
        val lp = scroll.layoutParams as LinearLayout.LayoutParams
        val line = screenShape.listEndInset(dp(52))
        if (lp.bottomMargin != line) {
            lp.bottomMargin = line
            scroll.layoutParams = lp
        }
        viewportRows.schedule()
    }

    private fun fitMenuTitle() = with(host) {
        val shape = screenShape.geometry
        val compact = shape.mode == ScreenMode.ROUND ||
            (shape.mode == ScreenMode.FLAT && shape.width < dp(420))
        val rowHeight = maxOf(dp(if (compact) 44 else 48), menuTitle.lineHeight + dp(8))
        val titleWidth = kotlin.math.ceil(menuTitle.paint.measureText(menuTitle.text.toString()).toDouble()).toInt()
        screenShape.fitHeader(toolbar, headerHeight = rowHeight,
            desiredWidth = if (compact) dp(68) + titleWidth else null)
        if (!shape.curved) toolbar.setSafePadding(dp(8), 0, dp(12), 0)
    }

    private fun displayModeDetail(): String = ScreenMode.read(host).label

    private fun showDisplayModes() = with(host) {
        val modes = arrayOf(ScreenMode.SQUARE, ScreenMode.ROUND)
        val labels = modes.map { it.label }.toTypedArray()
        val builder = workdayDialog(this)
        // Keep both choices in view on short watch screens.
        if (screenShape.geometry.height in 1 until dp(320)) {
            builder.setCustomTitle(TextView(this).apply {
                text = "显示模式"
                TextViewCompat.setTextAppearance(this, dialogTitleAppearance(context))
                setTextColor(colorRole(attr.colorOnSurface))
                ViewCompat.setAccessibilityHeading(this, true)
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

    private fun buildView(): View = with(host) {
        val surface = colorRole(attr.colorSurface)
        val onSurface = colorRole(attr.colorOnSurface)
        val onVariant = colorRole(attr.colorOnSurfaceVariant)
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
                setOnClickListener { onClose() }
            }, LinearLayout.LayoutParams(dp(48), -1))
            menuTitle = TextView(context).apply {
                text = pageTitle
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
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(5), 0, dp(12))
        }
        scroll.addView(FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        })
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val modeRow = if (showScreenMode) LinearLayout(this).apply {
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
        } else null
        modeRow?.let { list.addView(it, LinearLayout.LayoutParams(-1, -2)) }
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
            } else if (modeRow != null && row === modeRow) {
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
        val scrollListener = android.view.ViewTreeObserver.OnScrollChangedListener { viewportRows.schedule() }
        scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.viewTreeObserver.addOnScrollChangedListener(scrollListener)
                onScreenOutlineChanged()
            }
            override fun onViewDetachedFromWindow(view: View) {
                view.viewTreeObserver.removeOnScrollChangedListener(scrollListener)
            }
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> viewportRows.schedule() }
        root
    }

    private fun bind(entries: List<MaterialMenuEntry>) = with(host) {
        val onSurface = colorRole(attr.colorOnSurface)
        val onVariant = colorRole(attr.colorOnSurfaceVariant)
        val primary = colorRole(attr.colorPrimary)
        val permanentRows = if (showScreenMode) 1 else 0
        if (list.childCount > permanentRows) list.removeViews(permanentRows, list.childCount - permanentRows)
        rowRefreshers.clear()
        var group: String? = null
        for (entry in entries) {
            val section = entry.group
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
            val key = entry.settingKey
            val hasCheck = entry.checked != null
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(4), dp(16), dp(4))
                styleFullWidthListRow(onSurface)
                isFocusable = true
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = entry.title
                TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodyLarge)
                setTextColor(onSurface)
            })
            val detail = TextView(this).apply {
                TextViewCompat.setTextAppearance(this, style.TextAppearance_Material3_BodySmall)
                setTextColor(onVariant)
            }
            labels.addView(detail)
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            var toggleView: com.google.android.material.materialswitch.MaterialSwitch? = null
            if (hasCheck) {
                val toggle = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
                    isClickable = false
                    isFocusable = false
                    ViewCompat.setImportantForAccessibility(this, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO)
                }
                toggleView = toggle
                row.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply {
                    androidx.core.view.MarginLayoutParamsCompat.setMarginStart(this, dp(16))
                })
                if (key != null) row.setOnClickListener {
                    val checked = !toggle.isChecked
                    MeSettings.setEnabled(this, key, checked)
                    refreshRow(entry.copy(checked = checked))
                    if (key == MeSettings.KEY_AUTO_UPDATE && checked) {
                        MeUpdater.autoSilentUpdate(this, checkNow = true)
                    }
                } else row.setOnClickListener { onAction(entry.id) }
            } else {
                row.addView(AppCompatImageView(this).apply {
                    setImageResource(R.drawable.ui_chevron)
                    supportImageTintList = ColorStateList.valueOf(onVariant)
                    ViewCompat.setImportantForAccessibility(this, ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_NO)
                    if (android.os.Build.VERSION.SDK_INT >= 17 && resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                row.setOnClickListener { onAction(entry.id) }
            }
            val update: (MaterialMenuEntry) -> Unit = { current ->
                (labels.getChildAt(0) as TextView).text = current.title
                detail.text = current.detail
                detail.visibility = if (current.detail == null) View.GONE else View.VISIBLE
                row.isEnabled = current.enabled
                row.isFocusable = current.enabled
                row.isClickable = current.enabled
                row.alpha = if (current.enabled) 1f else .38f
                toggleView?.let { toggle ->
                    val checked = current.checked ?: false
                    toggle.isChecked = if (key != null) MeSettings.isEnabled(host, key, checked) else checked
                    toggle.isEnabled = current.enabled
                    row.contentDescription = listOfNotNull(current.title, current.detail,
                        if (toggle.isChecked) "开" else "关").joinToString("，")
                }
            }
            rowRefreshers.add(update)
            update(entry)
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private var lastEntries = emptyList<MaterialMenuEntry>()

    private fun refreshRow(entry: MaterialMenuEntry) {
        lastEntries.indexOfFirst { it.id == entry.id && it.settingKey == entry.settingKey }
            .takeIf { it >= 0 }?.let { rowRefreshers[it](entry) }
    }

    fun updateEntries(entries: List<MaterialMenuEntry>) {
        if (entries.size != lastEntries.size || entries.indices.any { index ->
                val next = entries[index]
                val old = lastEntries[index]
                next.id != old.id || next.group != old.group || next.settingKey != old.settingKey ||
                    (next.checked == null) != (old.checked == null)
            }) {
            val position = scrollY
            bind(entries)
            scrollY = position
        } else {
            entries.forEachIndexed { index, entry -> rowRefreshers[index](entry) }
        }
        lastEntries = entries
    }
}
