package com.zyyme.workdayalarmclock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.core.content.FileProvider
import android.widget.FrameLayout
import android.widget.Toast
import com.google.android.material.color.DynamicColors
import java.io.File
import java.io.FileOutputStream

internal const val CONTENT_NONE = 0
internal const val CONTENT_TIME = 1
internal const val CONTENT_PLAYER = 2
internal const val LEGACY_CONTENT_LYRICS = 3
internal const val CONTENT_TODO = 4
internal const val CONTENT_PINNED_APPS = 5

internal const val LYRICS_NONE = 2
internal const val LYRICS_ADAPTIVE = 3

private val slotKeys = arrayOf(
    MeSettings.KEY_DESK_SLOT_TOP_LEFT,
    MeSettings.KEY_DESK_SLOT_TOP_RIGHT,
    MeSettings.KEY_DESK_SLOT_BOTTOM_LEFT,
    MeSettings.KEY_DESK_SLOT_BOTTOM_RIGHT
)
private val defaultSlots = intArrayOf(CONTENT_NONE, CONTENT_NONE, CONTENT_TIME, CONTENT_PLAYER)

internal fun loadDeskSlots(context: Context): IntArray {
    val slotValues = defaultSlots.copyOf()
    slotKeys.indices.forEach { index ->
        val stored = MeSettings.getInt(context, slotKeys[index], defaultSlots[index])
        // 3 was the old four-corner "歌词" value; it is now represented by the
        // independent desk lyrics position setting.
        slotValues[index] = if (stored == LEGACY_CONTENT_LYRICS) {
            CONTENT_NONE
        } else {
            stored.coerceIn(CONTENT_NONE, CONTENT_PINNED_APPS)
        }
    }

    for (content in listOf(CONTENT_TIME, CONTENT_PLAYER, CONTENT_TODO, CONTENT_PINNED_APPS)) {
        val matches = slotValues.indices.filter { slotValues[it] == content }
        matches.drop(1).forEach { slotValues[it] = CONTENT_NONE }
    }
    return slotValues
}


class ClockStyleSettingsActivity : CountdownActivity() {
    companion object {
        private const val STYLE = "clockStyle"
        private const val REQUEST_PICK_WALLPAPER = 201
        private const val REQUEST_CROP_WALLPAPER = 202
        private const val PENDING_URI = "wallpaperUri"
        private const val FACE_PALETTE = 30
        private const val COUNTDOWN = 32
        private const val DESK_TEXT_COLOR = 33
        private const val FACE_OLED = 31
        internal const val CLOCK_ORIENTATION = "clock_manual_orientation"

        internal fun open(host: Activity, style: ClockStyle, light: Boolean = false) {
            host.startActivity(Intent(host, ClockStyleSettingsActivity::class.java)
                .putExtra(STYLE, style.name).putExtra("light", light))
        }
    }

    private lateinit var page: MaterialMenuPage
    private lateinit var wallpaperQueue: ClockWallpaperQueue
    private var pendingWallpaperUri: Uri? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val style by lazy { ClockStyle.fromName(intent.getStringExtra(STYLE)) ?: ClockStyle.read(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (intent.getBooleanExtra("light", false) ||
            (style == ClockStyle.FOREST && MeSettings.isEnabled(this, MeSettings.KEY_WHITE))) {
            setTheme(R.style.Theme_Workday_Material_Light)
        }
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        pendingWallpaperUri = savedInstanceState?.getParcelable(PENDING_URI)
        wallpaperQueue = ClockWallpaperQueue.forStyle(style)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        val content = FrameLayout(this)
        setContentView(content)
        val title = when (style) {
            ClockStyle.FOREST -> "小屏时钟菜单"
            ClockStyle.DESK -> "大屏时钟菜单"
            ClockStyle.FLIP, ClockStyle.ANALOG, ClockStyle.DYNAMIC -> "${style.label}设置"
        }
        page = MaterialMenuPage(this, title, { finish() }, ::onMenuAction)
        content.addView(page.view, FrameLayout.LayoutParams(-1, -1))
        page.scrollY = savedInstanceState?.getInt("scroll") ?: 0
    }

    override fun onResume() {
        super.onResume()
        refreshMenu()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(PENDING_URI, pendingWallpaperUri)
        outState.putInt("scroll", page.scrollY)
    }

    override fun onScreenOutlineChanged() {
        if (::page.isInitialized) page.onScreenOutlineChanged()
    }

    private fun refreshMenu() = page.updateEntries(listOf(
        MaterialMenuEntry(COUNTDOWN, "快捷入口", "倒计时")
    ) + when (style) {
        ClockStyle.FOREST -> smallClockEntries()
        ClockStyle.DESK -> deskClockEntries()
        ClockStyle.FLIP, ClockStyle.ANALOG, ClockStyle.DYNAMIC -> faceEntries()
    })

    private fun faceEntries(): List<MaterialMenuEntry> {
        val faceGroup = "表盘"
        val appearanceGroup = "外观"
        val screenGroup = "屏幕"
        fun toggle(label: String, option: String, group: String = faceGroup, default: Boolean = false,
            detail: String? = null) = MaterialMenuEntry(0, group, label, detail,
            checked = FaceOptions.enabled(this, style, option, default), settingKey = FaceOptions.key(style, option))
        fun choice(id: Int, title: String, key: String, options: Array<String>) =
            MaterialMenuEntry(id, appearanceGroup, title, options.getOrElse(FaceOptions.choice(this, style, key)) { options.first() })
        val face = if (style == ClockStyle.DYNAMIC) listOf(
            toggle("24 小时制", FaceOptions.FORMAT, default = true)
        ) else if (style == ClockStyle.FLIP) listOf(
            toggle("24 小时制", FaceOptions.FORMAT, default = true),
            toggle("显示秒", FaceOptions.SECONDS),
            toggle("显示上午／下午", FaceOptions.PERIOD, detail = "使用 12 小时制时显示。"),
            toggle("显示星期", FaceOptions.WEEKDAY),
            toggle("显示日期", FaceOptions.DATE)
        ) else listOf(
            toggle("滴答声", FaceOptions.TICK),
            toggle("显示秒针", FaceOptions.SECONDS),
            toggle("显示数字刻度", FaceOptions.NUMBERS, default = true)
        )
        return face + listOfNotNull(
            MaterialMenuEntry(0, faceGroup, "显示歌词",
                checked = MeSettings.isEnabled(this, MeSettings.KEY_LYRICS), settingKey = MeSettings.KEY_LYRICS),
            choice(FACE_PALETTE, "主题", FaceOptions.PALETTE, FaceOptions.paletteNames(style)),
            if (style == ClockStyle.DYNAMIC) null else toggle(if (style == ClockStyle.FLIP) "显示分隔线" else "显示辅助刻度",
                FaceOptions.DIVIDER, appearanceGroup, default = true),
            if (style == ClockStyle.DYNAMIC) MaterialMenuEntry(0, appearanceGroup, "显示唱片封面",
                checked = MeSettings.isEnabled(this, MeSettings.KEY_SONG_COVER), settingKey = MeSettings.KEY_SONG_COVER) else null,
            if (style == ClockStyle.DYNAMIC && FaceOptions.choice(this, style, FaceOptions.PALETTE) == FaceOptions.GLASS)
                MaterialMenuEntry(4, appearanceGroup, "设置壁纸") else null,
            choice(FACE_OLED, "OLED 屏保", FaceOptions.OLED, FaceOptions.oledNames),
            toggle("强制横屏", FaceOptions.LANDSCAPE, screenGroup),
            toggle("保持亮屏", FaceOptions.AWAKE, screenGroup)
        )
    }

    private fun showFaceChoice(title: String, option: String, options: Array<String>) {
        workdayDialog(this).setTitle(title)
            .setSingleChoiceItems(options, FaceOptions.choice(this, style, option).coerceIn(options.indices)) { dialog, index ->
                MeSettings.setInt(this, FaceOptions.key(style, option), index)
                refreshMenu()
                dialog.dismiss()
            }.setNegativeButton("取消", null).show()
    }

    private fun smallClockEntries(): List<MaterialMenuEntry> {
        val display = "时钟与显示"
        val wallpaper = "壁纸"
        fun setting(label: String, key: String, default: Boolean = false, detail: String? = null) = MaterialMenuEntry(
            0, display, label, detail = detail, checked = MeSettings.isEnabled(this, key, default), settingKey = key)
        val rows = mutableListOf(
            MaterialMenuEntry(3, display, "旋转屏幕"),
            setting("亮色主题", MeSettings.KEY_WHITE),
            setting("显示歌词", MeSettings.KEY_LYRICS),
            setting("显示唱片封面", MeSettings.KEY_SONG_COVER),
            setting("显示秒", MeSettings.KEY_SHOW_SECONDS),
            setting("24 小时制", MeSettings.KEY_T24, true),
            setting("保持亮屏", MeSettings.KEY_DESK_KEEP_SCREEN_ON),
            setting("电子徽章模式", MeSettings.KEY_BADGE_MODE, detail = "全屏展示背景图片／视频。"),
            MaterialMenuEntry(4, wallpaper, "设置壁纸"),
        )
        val shrink = MeSettings.getInt(this, MeSettings.KEY_CLOCK_SHRINK, 0)
        rows.add(rows.lastIndex, MaterialMenuEntry(7, display, "缩小时钟", if (shrink == 0) "关闭" else "等级 $shrink"))
        if (wallpaperQueue.listFiles().size > 1) rows += MaterialMenuEntry(5, wallpaper, "下一张壁纸")
        return rows
    }

    private val deskTextColors = arrayOf("跟随壁纸", "白色", "黑色")
    private fun deskTextColorIndex() = when (MeSettings.deskLightText(this)) {
        null -> 0
        true -> 1
        false -> 2
    }

    private fun showDeskTextColor() {
        workdayDialog(this).setTitle("字体颜色")
            .setSingleChoiceItems(deskTextColors, deskTextColorIndex()) { dialog, index ->
                if (index == 0) MeSettings.removeRaw(this, MeSettings.KEY_DESK_LIGHT_TEXT)
                else MeSettings.setEnabled(this, MeSettings.KEY_DESK_LIGHT_TEXT, index == 1)
                refreshMenu()
                dialog.dismiss()
            }.setNegativeButton("取消", null).show()
    }

    private fun deskClockEntries(): List<MaterialMenuEntry> {
        val nav = "快捷入口"
        val wallpaper = "壁纸与显示"
        val clock = "时间与歌词"
        val widgets = "组件位置"
        fun toggle(group: String, label: String, key: String, default: Boolean = false) = MaterialMenuEntry(
            0, group, label, checked = MeSettings.isEnabled(this, key, default), settingKey = key)
        val entries = mutableListOf(
            MaterialMenuEntry(3, nav, "我的歌单"), MaterialMenuEntry(4, wallpaper, "设置壁纸"),
        )
        if (wallpaperQueue.listFiles().size > 1) entries += MaterialMenuEntry(5, wallpaper, "下一张壁纸")
        entries += listOf(toggle(wallpaper, "深色遮罩", MeSettings.KEY_DESK_MASK),
            MaterialMenuEntry(DESK_TEXT_COLOR, wallpaper, "字体颜色", deskTextColors[deskTextColorIndex()]),
            toggle(wallpaper, "屏幕常亮", MeSettings.KEY_DESK_KEEP_SCREEN_ON),
            toggle(clock, "显示秒", MeSettings.KEY_SHOW_SECONDS),
            toggle(clock, "24 小时制", MeSettings.KEY_T24, true),
            toggle(clock, "显示歌词", MeSettings.KEY_LYRICS),
            toggle(wallpaper, "显示唱片封面", MeSettings.KEY_SONG_COVER),
            MaterialMenuEntry(6, clock, "歌词 / 信息位置", if (loadLyricsPosition() == LYRICS_NONE) "不显示" else "自动避让顶部组件"))
        val slotValues = loadDeskSlots(this)
        deskSlotNames.forEachIndexed { slot, label ->
            entries += MaterialMenuEntry(20 + slot, widgets, label, slotContentName(slotValues[slot], deskContentNames))
        }
        return entries
    }

    private val deskSlotNames = arrayOf("左上角", "右上角", "左下角", "右下角")
    private val deskContentNames = arrayOf("不显示", "时间日期", "播放控制", "待办事项", "置顶应用")

    private fun slotContentName(content: Int, names: Array<String>): String {
        return names.getOrElse(slotContentChoice(content)) { names[0] }
    }

    private fun slotContentChoice(content: Int): Int {
        return when (content) {
            CONTENT_TIME -> 1
            CONTENT_PLAYER -> 2
            CONTENT_TODO -> 3
            CONTENT_PINNED_APPS -> 4
            else -> 0
        }
    }

    private fun slotContentValue(choice: Int): Int {
        return when (choice) {
            1 -> CONTENT_TIME
            2 -> CONTENT_PLAYER
            3 -> CONTENT_TODO
            4 -> CONTENT_PINNED_APPS
            else -> CONTENT_NONE
        }
    }

    private fun loadLyricsPosition() = MeSettings.getInt(this, MeSettings.KEY_DESK_LYRICS_POSITION, LYRICS_ADAPTIVE)

    private fun onMenuAction(action: Int) {
        when (action) {
            COUNTDOWN -> showCountdown()
            DESK_TEXT_COLOR -> showDeskTextColor()
            FACE_PALETTE -> showFaceChoice("主题", FaceOptions.PALETTE, FaceOptions.paletteNames(style))
            FACE_OLED -> showFaceChoice("OLED 屏保", FaceOptions.OLED, FaceOptions.oledNames)
            3 -> if (style == ClockStyle.FOREST) rotateClock() else {
                startActivity(Intent(this, WebActivity::class.java)
                    .putExtra(WebActivity.EXTRA_URL, MeService.consoleLocalUrl("/playlist.html")))
            }
            4 -> chooseWallpaper()
            5 -> {
                wallpaperQueue.advance()
                Toast.makeText(this, "已切换壁纸", Toast.LENGTH_SHORT).show()
            }
            6 -> workdayDialog(this).setTitle("歌词/信息显示")
                .setSingleChoiceItems(arrayOf("自动避让顶部组件", "不显示"), if (loadLyricsPosition() == LYRICS_NONE) 1 else 0) { dialog, index ->
                    MeSettings.setInt(this, MeSettings.KEY_DESK_LYRICS_POSITION, if (index == 1) LYRICS_NONE else LYRICS_ADAPTIVE)
                    refreshMenu()
                    dialog.dismiss()
                }.show()
            7 -> showShrinkOptions()
            in 20..23 -> showSlotOptions(action - 20)
        }
    }

    private fun showShrinkOptions() {
        val options = Array(11) { if (it == 0) "关闭" else "等级 $it" }
        workdayDialog(this).setTitle("缩小时钟")
            .setSingleChoiceItems(options, MeSettings.getInt(this, MeSettings.KEY_CLOCK_SHRINK, 0).coerceIn(0, 10)) { dialog, selected ->
                MeSettings.setInt(this, MeSettings.KEY_CLOCK_SHRINK, selected)
                refreshMenu()
                dialog.dismiss()
            }.setNegativeButton("取消", null).show()
    }

    private fun showSlotOptions(slot: Int) {
        val slots = loadDeskSlots(this)
        workdayDialog(this).setTitle(deskSlotNames[slot])
            .setSingleChoiceItems(deskContentNames, slotContentChoice(slots[slot])) { dialog, choice ->
                val content = slotContentValue(choice)
                if (content != CONTENT_NONE) {
                    for (index in slots.indices) if (slots[index] == content) slots[index] = CONTENT_NONE
                }
                slots[slot] = content
                slotKeys.indices.forEach { MeSettings.setInt(this, slotKeys[it], slots[it]) }
                refreshMenu()
                dialog.dismiss()
            }.show()
    }

    private fun rotateClock() {
        val previous = MeSettings.getInt(this, CLOCK_ORIENTATION, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        val portrait = isPortraitDisplay()
        val next = when (previous) {
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> if (portrait) ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        }
        MeSettings.setInt(this, CLOCK_ORIENTATION, next)
        requestedOrientation = next
    }

    private fun isGifWallpaper(source: Uri): Boolean =
        contentResolver.getType(source).equals("image/gif", ignoreCase = true) ||
            source.lastPathSegment.orEmpty().endsWith(".gif", ignoreCase = true)

    private fun deleteOtherWallpapers(keepExtension: String) {
        for (extension in listOf("jpg", "mp4", "gif")) {
            if (extension != keepExtension) File(filesDir, "desk.$extension").delete()
        }
    }

    private fun chooseWallpaper() {
        Toast.makeText(this, "将图片或 MP4 视频放到内置存储的zyymeWallpaper中可每小时随机轮换", Toast.LENGTH_LONG).show()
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
        try {
            startActivityForResult(intent, REQUEST_PICK_WALLPAPER)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "找不到文件选择器", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_WALLPAPER && resultCode == Activity.RESULT_OK) {
            val source = data?.data ?: return
            pendingWallpaperUri = source
            if (Build.VERSION.SDK_INT >= 28 && isGifWallpaper(source)) {
                saveWallpaperUri(source, extension = "gif")
            } else if (isMp4Wallpaper(source)) {
                saveWallpaperUri(source, extension = "mp4")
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
            contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        return (displayName ?: source.lastPathSegment).orEmpty().endsWith(".mp4", ignoreCase = true)
    }

    private fun saveWallpaperUri(source: Uri, extension: String = "jpg") {
        Thread {
            try {
                val target = File(filesDir, "desk.$extension")
                val temporary = File(filesDir, "${target.name}.tmp")
                val input = contentResolver.openInputStream(source)
                    ?: throw IllegalStateException("无法读取选择的壁纸")
                input.use {
                    FileOutputStream(temporary).use { output -> input.copyTo(output) }
                }
                check(temporary.renameTo(target)) { "无法保存壁纸" }
                deleteOtherWallpapers(extension)
                mainHandler.post { onWallpaperSaved() }
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "壁纸设置失败：${e.message}", Toast.LENGTH_LONG).show() }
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
                deleteOtherWallpapers("jpg")
                mainHandler.post { onWallpaperSaved() }
            } catch (e: Exception) {
                mainHandler.post { Toast.makeText(this, "壁纸设置失败：${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun onWallpaperSaved() {
        pendingWallpaperUri = null
        Toast.makeText(this, "壁纸已设置", Toast.LENGTH_SHORT).show()
    }

}
