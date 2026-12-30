package com.zyyme.workdayalarmclock

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * 从 GitHub Releases 检查新版本、加速下载 apk 并调起安装
 * 进度全部输出到控制台(logView)
 */
object MeUpdater {
    /** 应用更新走本仓库分叉；语音唤醒插件本仓库没有 release，始终从上游获取（tag=voicewake） */
    private const val APP_REPO = "KoCleo/workdayAlarmClockAndroid-MaterialYou"
    private const val PLUGIN_REPO = "zanjie1999/workdayAlarmClockAndroid"
    private const val APP_REPO_URL = "https://github.com/$APP_REPO"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$APP_REPO/releases/latest"
    internal const val AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    /** 语音唤醒插件：单独一个 release，tag 固定为 voicewake */
    const val PLUGIN_PKG = "com.zyyme.workdayalarmclock.voicewake"

    /**
     * 唤醒插件的最低 versionCode。插件每次加功能都把这个数字抬到新的 versionCode，
     * 低于它的插件一律按「没装」处理，逼用户更新——老插件缺新接口、缺模型，
     * 放过它只会在运行时炸出更难查的问题（AbstractMethodError / 模型找不到）。
     */
    const val PLUGIN_MIN_VERSION_CODE = 5
    private const val PLUGIN_RELEASE_TAG = "voicewake"
    private const val PLUGIN_RELEASE_API =
        "https://api.github.com/repos/$PLUGIN_REPO/releases/tags/$PLUGIN_RELEASE_TAG"
    private const val PLUGIN_APK_FALLBACK_NAME = "voicewake-release.apk"
    // 加速下载，拼在完整的 github 地址前面
    private const val ACCELERATE_PREFIX = "https://gh-proxy.com/"
    // 下载用浏览器的UA，部分镜像会按UA分流
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 30000
    private const val BUFFER_SIZE = 64 * 1024
    private const val PROGRESS_MIN_INTERVAL_MS = 500L

    // root 静默更新相关
    private const val ROOT_CHECK_TIMEOUT_MS = 60_000L
    private const val ROOT_INSTALL_TIMEOUT_MS = 120_000L
    private const val SILENT_INSTALL_TMP_PATH = "/data/local/tmp/workdayalarmclock_update.apk"

    /**
     * [size]/[sha256] 来自 GitHub release asset 的 size/digest 字段，
     * 只有接口里有资产信息时才有，用来校验本地已下载的安装包
     */
    private data class ReleaseInfo(
        val version: String,
        val apkUrl: String,
        val apkName: String,
        val size: Long = -1L,
        val sha256: String? = null
    )

    // 常见 su 路径，存在即认为可能已 root（文件检测不弹框）
    private val SU_PATHS = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/data/adb/magisk",
        "/data/adb/ksu",
        "/data/adb/modules"
    )

    private data class RootResult(val exitCode: Int, val output: String)

    @Volatile
    private var updating = false

    // 只根据主应用更新源的检查结果显示「立即更新」。
    @Volatile
    var hasUpdate = false
        private set

    // 启动语音唤醒时发现唤醒插件版本过旧，用来决定菜单里「立即更新」是否显示
    @Volatile
    var pluginOutdated = false
        private set

    // 等用户授权「安装未知应用」的安装包，授权返回后自动继续装
    private data class PendingInstall(val apk: File, val plugin: Boolean, val automatic: Boolean)
    @Volatile private var pendingInstall: PendingInstall? = null
    @Volatile private var waitingForAccessibility = false

    fun onAccessibilityReady(context: Context) {
        if (waitingForAccessibility && MeAccessibilityService.isRunning && canInstallPackages(context) && pendingInstall == null) {
            autoSilentUpdate(context, checkNow = true)
        }
    }

    private var lastAutoCheckAt = -AUTO_CHECK_INTERVAL_MS

    /** 语音唤醒启动时发现插件已装但版本低于最低要求 */
    fun onPluginOutdated() {
        pluginOutdated = true
    }

    /** 插件版本已满足要求（例如更新完成后再次启动唤醒），收起插件更新提示 */
    fun clearPluginOutdated() {
        pluginOutdated = false
    }


    /**
     * 文件检测 su 是否存在（不执行 su，不弹授权框）
     */
    fun hasSuBinary(): Boolean = SU_PATHS.any { File(it).exists() }

    /**
     * 执行一次 su 确认 root 授权；未授权设备会弹授权框
     */
    fun requestRootPermission(): Boolean {
        val result = runAsRoot("id", ROOT_CHECK_TIMEOUT_MS)
        return result.exitCode == 0
    }

    /**
     * 用 su 执行命令，返回退出码与输出；带超时（用轮询避免依赖 Java8 的 waitFor(timeout)，兼容 Android4.0）
     */
    private fun runAsRoot(command: String, timeoutMs: Long): RootResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = StringBuilder()
            val reader = Thread {
                try {
                    process.inputStream.bufferedReader().use { br ->
                        br.forEachLine { output.appendLine(it) }
                    }
                } catch (_: Exception) {
                }
            }
            reader.start()

            var exitCode = -1
            var exited = false
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                try {
                    exitCode = process.exitValue()
                    exited = true
                    break
                } catch (_: IllegalThreadStateException) {
                    Thread.sleep(50)
                }
            }
            if (!exited) {
                process.destroy()
            }
            try {
                reader.join(2000)
            } catch (_: InterruptedException) {
            }
            RootResult(if (exited) exitCode else -1, output.toString())
        } catch (e: Exception) {
            RootResult(-1, e.message ?: "")
        }
    }

    /**
     * 复制到 /data/local/tmp 后静默安装，成功后拉起 MainActivity
     */
    private fun silentInstallAndRestart(context: Context, apk: File): Boolean {
        val mainActivity = "${context.packageName}/${MainActivity::class.java.name}"
        val command = "cp '${apk.absolutePath}' $SILENT_INSTALL_TMP_PATH" +
            " && chmod 644 $SILENT_INSTALL_TMP_PATH" +
            " && pm install -r $SILENT_INSTALL_TMP_PATH" +
            " && am start -n $mainActivity"
        log("开始静默安装 ${apk.name}")
        val result = runAsRoot(command, ROOT_INSTALL_TIMEOUT_MS)
        val success = result.exitCode == 0
        log(if (success) "静默安装成功，正在重启" else "静默安装失败：${result.output.trim()}")
        return success
    }

    fun log(msg: String) {
        val service = MeService.me
        if (service != null) {
            service.print2LogView(msg)
            return
        }
        Log.d("logView", msg)
        MainActivity.print2LogViewHandler?.obtainMessage(0, msg)?.sendToTarget()
    }

    /**
     * 检查并更新 会开线程跑，日志输出到控制台
     */
    fun checkAndUpdate(context: Context) {
        if (updating) {
            log("正在更新中，请稍候…")
            return
        }
        updating = true
        val appContext = context.applicationContext
        Thread {
            try {
                log("TLS：${UnsafeHttps.capabilityText()}")
                doUpdate(appContext)
            } catch (e: Exception) {
                log("更新出错：$e")
                e.printStackTrace()
            } finally {
                updating = false
            }
        }.start()
    }

    /**
     * 下载并安装语音唤醒插件（独立 APK）。release 走固定 tag，跟主包更新互不影响。
     */
    fun installPlugin(context: Context) {
        if (updating) {
            log("正在下载中，请稍候…")
            return
        }
        updating = true
        val appContext = context.applicationContext
        Thread {
            try {
                doInstallPlugin(appContext)
            } catch (e: Exception) {
                log("插件下载出错：$e")
                e.printStackTrace()
            } finally {
                updating = false
            }
        }.start()
    }

    private fun doInstallPlugin(context: Context) {
        val info = fetchPluginRelease()
        if (info == null) {
            log("没找到插件 release（tag=$PLUGIN_RELEASE_TAG），请检查仓库 Releases")
            return
        }
        log("插件包 ${info.apkName}")
        val apk = download(context, info) ?: return
        log("插件安装包就绪 ${apk.absolutePath}")
        // 有 root 就静默安装并拉起主界面，root 不可用或失败再走普通安装器
        if (context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)?.packageName != PLUGIN_PKG) {
            log("插件包不匹配，已跳过安装")
            return
        }
        if (hasSuBinary() && requestRootPermission()) {
            if (silentInstallAndRestart(context, apk)) return
            log("root 静默安装失败，改用普通安装")
        }
        install(context, apk, forPlugin = true)
    }

    /**
     * 从固定 tag 的 release 里挑第一个 apk，没有 assets 就拼默认地址
     */
    private fun fetchPluginRelease(): ReleaseInfo? {
        val obj = try {
            JSONObject(httpGetString(PLUGIN_RELEASE_API))
        } catch (e: Exception) {
            log("读取插件 release 失败：${e.message}")
            return null
        }
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (!name.matches(Regex("[a-zA-Z0-9._-]+[.]apk")) || url.isEmpty()) continue
                return ReleaseInfo(
                    PLUGIN_RELEASE_TAG,
                    url,
                    name,
                    asset.optLong("size", -1L),
                    parseSha256(asset.optString("digest"))
                )
            }
        }
        return ReleaseInfo(
            PLUGIN_RELEASE_TAG,
            "https://github.com/$PLUGIN_REPO/releases/download/$PLUGIN_RELEASE_TAG/$PLUGIN_APK_FALLBACK_NAME",
            PLUGIN_APK_FALLBACK_NAME
        )
    }

    /**
     * 已安装的插件版本号，没装返回 null
     */
    fun pluginVersionName(context: Context): String? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(PLUGIN_PKG, 0).versionName
    } catch (e: Exception) {
        null
    }

    /** 已安装插件的 versionCode，没装返回 -1 */
    fun pluginVersionCode(context: Context): Int = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(PLUGIN_PKG, 0).versionCode
    } catch (e: Exception) {
        -1
    }

    /** 装了但版本低于 [PLUGIN_MIN_VERSION_CODE] 也算没装，否则宿主会用到插件里没有的能力 */
    fun isPluginInstalled(context: Context): Boolean =
        pluginVersionCode(context) >= PLUGIN_MIN_VERSION_CODE

    /** 插件装了，但版本低于 [PLUGIN_MIN_VERSION_CODE] */
    fun isPluginOutdated(context: Context): Boolean {
        val code = pluginVersionCode(context)
        return code >= 0 && code < PLUGIN_MIN_VERSION_CODE
    }

    private data class InstallerWindow(val packageName: String?, val deadline: Long,
        val installClicked: Boolean = false)
    @Volatile private var installerWindow: InstallerWindow? = null

    /** 安装器窗口状态落盘：安装自身时进程会被系统杀掉，重启后仍要能点「打开/完成」。 */
    private fun installPrefs(context: Context) =
        context.applicationContext.getSharedPreferences("me_updater_install", Context.MODE_PRIVATE)

    private fun loadInstallerWindow(context: Context): InstallerWindow? {
        installerWindow?.let { return it }
        val p = installPrefs(context)
        val deadline = p.getLong("deadline", 0L)
        if (deadline <= 0L) return null
        val window = InstallerWindow(p.getString("pkg", null), deadline, p.getBoolean("clicked", false))
        installerWindow = window
        return window
    }

    private fun saveInstallerWindow(context: Context, window: InstallerWindow?) {
        installerWindow = window
        val editor = installPrefs(context).edit()
        if (window == null) editor.clear() else editor
            .putString("pkg", window.packageName)
            .putLong("deadline", window.deadline)
            .putBoolean("clicked", window.installClicked)
        editor.commit()
    }

    /**
     * 是否处于本应用刚拉起安装器的窗口期。安装器的包名各 ROM 不一样，解析不到时允许任何
     * 包名（安装器页面本身还会核对应用名）；手动「立即更新」和无障碍确认共用这一状态。
     */
    fun isAutoInstallActive(context: Context, packageName: String): Boolean {
        val window = loadInstallerWindow(context) ?: return false
        if (android.os.SystemClock.elapsedRealtime() >= window.deadline) {
            saveInstallerWindow(context, null)
            return false
        }
        val expected = window.packageName
        return expected == null || expected == packageName || packageName.contains("installer", ignoreCase = true)
    }

    /** 已点过系统安装器的「安装」，接下来等待「打开/完成」页。 */
    fun markInstallClicked(context: Context) {
        val window = loadInstallerWindow(context) ?: return
        saveInstallerWindow(context, window.copy(
            deadline = android.os.SystemClock.elapsedRealtime() + 180_000L,
            installClicked = true))
    }

    fun isInstallClicked(context: Context): Boolean = loadInstallerWindow(context)?.installClicked == true

    fun clearAutoInstall(context: Context) { saveInstallerWindow(context, null) }

    @Suppress("DEPRECATION")
    private fun isSignedUpdate(context: Context, apk: File): Boolean {
        try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= 28) {
                val flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                val installed = pm.getPackageInfo(context.packageName, flags)
                val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
                val current = installed.signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray().toList() }?.toSet().orEmpty()
                val next = archive?.signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray().toList() }?.toSet().orEmpty()
                val ok = current.isNotEmpty() && current == next && archive != null && archive.packageName == context.packageName &&
                    archive.longVersionCode > installed.longVersionCode
                if (!ok) log("更新包校验失败：已装 v${installed.longVersionCode} 签名${current.size}，" +
                    "安装包 v${archive?.longVersionCode} 签名${next.size}，大小${apk.length()}")
                return ok
            } else {
                val flags = android.content.pm.PackageManager.GET_SIGNATURES
                val installed = pm.getPackageInfo(context.packageName, flags)
                val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
                val current = installed.signatures?.map { it.toByteArray().toList() }?.toSet().orEmpty()
                val next = archive?.signatures?.map { it.toByteArray().toList() }?.toSet().orEmpty()
                val ok = current.isNotEmpty() && current == next && archive != null && archive.packageName == context.packageName &&
                    archive.versionCode > installed.versionCode
                if (!ok) log("更新包校验失败：已装 v${installed.versionCode} 签名${current.size}，" +
                    "安装包 v${archive?.versionCode} 签名${next.size}，大小${apk.length()}")
                return ok
            }
        } catch (e: Exception) {
            log("更新包校验出错：${e.message}")
            return false
        }
    }

    private fun doUpdate(context: Context, silent: Boolean = false) {
        val currentVersion = versionName(context)
        val info = resolveReleaseInfo(currentVersion)
        if (info == null) {
            if (!silent && pluginOutdated) {
                if (isPluginOutdated(context)) doInstallPlugin(context) else clearPluginOutdated()
            }
            return
        }
        installUpdate(context, info, silent)
    }

    private fun installUpdate(context: Context, info: ReleaseInfo, silent: Boolean, accessibility: Boolean = false) {
        val apk = download(context, info) ?: return
        log("安装包就绪 ${apk.absolutePath}")
        val apkPackage = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)?.packageName
        if (apkPackage != context.packageName) {
            log("更新包不适用于当前应用，已跳过安装")
            return
        }
        if (silent) {
            if (MeSettings.isEnabled(context, MeSettings.KEY_AUTO_UPDATE)) silentInstallAndRestart(context, apk)
        } else if (accessibility) {
            if (MeSettings.isEnabled(context, MeSettings.KEY_AUTO_UPDATE)) {
                if (isSignedUpdate(context, apk)) {
                    install(context, apk, autoInstall = true, automatic = true)
                } else {
                    log("更新包签名或版本校验未通过，跳过自动安装")
                }
            }
        } else {
            // 手动「立即更新／检查更新」：只要有可用的无障碍服务，就让系统安装器弹出后自动点安装。
            install(context, apk, autoInstall = MeAccessibilityService.isEnabled(context) && isSignedUpdate(context, apk))
        }
    }

    @Synchronized
    fun autoSilentUpdate(context: Context, checkNow: Boolean = false) {
        if (!MeSettings.isEnabled(context, MeSettings.KEY_AUTO_UPDATE) || updating) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!checkNow && now - lastAutoCheckAt < AUTO_CHECK_INTERVAL_MS) return
        lastAutoCheckAt = now
        updating = true
        val appContext = context.applicationContext
        Thread {
            try {
                waitingForAccessibility = false
                val info = resolveReleaseInfo(versionName(appContext)) ?: return@Thread
                if (!MeSettings.isEnabled(appContext, MeSettings.KEY_AUTO_UPDATE)) return@Thread
                when {
                    hasSuBinary() && requestRootPermission() -> installUpdate(appContext, info, silent = true)
                    MeAccessibilityService.isEnabled(appContext) -> {
                        log("Root 未授权，改用无障碍确认安装")
                        installUpdate(appContext, info, silent = false, accessibility = true)
                    }
                    else -> {
                        waitingForAccessibility = true
                        log("发现新版本，请在菜单选择「立即更新」")
                    }
                }
            } catch (e: Exception) {
                log("自动更新检查失败：${e.message}")
            } finally {
                updating = false
            }
        }.start()
    }

    /**
     * 一律以 GitHub API 的最新 release 为准
     */
    private fun resolveReleaseInfo(currentVersion: String): ReleaseInfo? {
        log("当前版本 $currentVersion，正在检查更新（$APP_REPO_URL）…")
        val latest = fetchLatestRelease()
        hasUpdate = latest != null && isNewer(latest.version, currentVersion)
        if (latest == null) return null
        if (!hasUpdate) {
            log("已是最新版本 ${latest.version}，无需更新")
            return null
        }
        log("发现新版本 ${latest.version}（当前 $currentVersion）")
        return latest
    }

    /**
     * 获取最新的release信息
     */
    private fun fetchLatestRelease(): ReleaseInfo? {
        val response = httpGetString(LATEST_RELEASE_API, allowNotFound = true)
        if (response.isEmpty()) {
            log("读取不到更新源的公开发行版（HTTP 404）：$APP_REPO_URL/releases/latest")
            return null
        }
        val obj = JSONObject(response)
        val version = obj.optString("tag_name").trim()
            .ifEmpty { obj.optString("name").trim() }
            .removePrefix("v")
        val assets = obj.optJSONArray("assets")
        val apkName = "app-${apkFlavor()}-release.apk"
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val url = asset.optString("browser_download_url")
                if (asset.optString("name") == apkName && url.isNotBlank()) return ReleaseInfo(
                    version, url, apkName, asset.optLong("size", -1L), parseSha256(asset.optString("digest"))
                )
            }
        }
        log("发行版没有提供兼容更新包 $apkName")
        return null
    }

    /** GitHub release asset 的 digest，形如 "sha256:xxxx"；没有或格式不对返回 null */
    private fun parseSha256(digest: String?): String? {
        val text = digest?.trim().orEmpty()
        if (!text.startsWith("sha256:", ignoreCase = true)) return null
        val hex = text.substring("sha256:".length).trim()
        if (hex.length != 64) return null
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return hex.lowercase(Locale.US)
    }

    private fun apkFlavor(): String {
        val abis = if (Build.VERSION.SDK_INT >= 21) {
            Build.SUPPORTED_ABIS
        } else {
            arrayOf(Build.CPU_ABI ?: "")
        }
        return when {
            abis.any { it.startsWith("x86") } -> "x86"
            abis.any { it.startsWith("arm64") } -> "full"
            abis.any { it.startsWith("arm") } -> "arm7"
            else -> "full"
        }
    }

    /**
     * 先走加速地址，失败再用github原始地址
     */
    private fun download(context: Context, info: ReleaseInfo): File? {
        val dir = updateDir(context)
        val file = File(dir, info.apkName)
        // 目标目录里已有这个安装包且校验通过（sha256 优先，没有就比大小）：不用重新下载
        if (file.exists() && verifyApk(file, info)) {
            log("已存在校验通过的安装包 ${file.name}，跳过下载")
            return file
        }
        if (file.exists()) {
            log("已有安装包未通过校验，重新下载 ${file.name}")
            if (!file.delete()) {
                log("删除旧安装包失败 ${file.absolutePath}")
            }
        }
        val urls = ArrayList<String>(2)
        // 已经是加速地址或非github地址就不要重复加前缀
        if (info.apkUrl.contains("github.com/") && !info.apkUrl.startsWith(ACCELERATE_PREFIX)) {
            urls.add(ACCELERATE_PREFIX + info.apkUrl)
        }
        urls.add(info.apkUrl)
        urls.forEach { url ->
            log("开始下载${if (url.startsWith(ACCELERATE_PREFIX)) "（加速）" else "（直连）"} $url")
            try {
                if (downloadTo(url, file)) {
                    if (!hasVerificationInfo(info) || verifyApk(file, info)) return file
                    log("下载完成但安装包校验失败，删除后重试")
                    file.delete()
                }
            } catch (e: Exception) {
                log("下载出错：${e.message}")
            }
        }
        log("下载失败，请稍后再试")
        return null
    }

    /** 有没有可以用来校验安装包的信息；接口没给 size 和 digest 时只能信下载结果 */
    private fun hasVerificationInfo(info: ReleaseInfo): Boolean =
        info.sha256 != null || info.size > 0

    /** 校验本地安装包：有 sha256 比 sha256，否则比文件大小，都没信息算不通过 */
    private fun verifyApk(file: File, info: ReleaseInfo): Boolean {
        if (!file.exists()) return false
        val expectedSha = info.sha256
        if (expectedSha != null) {
            return sha256Hex(file) == expectedSha
        }
        if (info.size > 0) {
            return file.length() == info.size
        }
        return false
    }

    private fun sha256Hex(file: File): String? = try {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val bytes = digest.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val value = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[value ushr 4])
            sb.append("0123456789abcdef"[value and 0x0F])
        }
        sb.toString()
    } catch (_: Exception) {
        null
    }

    private fun downloadTo(urlStr: String, file: File): Boolean {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", BROWSER_USER_AGENT)
            setRequestProperty("Accept", "*/*")
        }
        UnsafeHttps.configure(conn)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                log("下载返回 HTTP $code")
                return false
            }
            val total = conn.contentLength.toLong()
            log("安装包大小 ${if (total > 0) sizeText(total) else "未知"}")
            var done = 0L
            var lastLog = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            conn.inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        done += read
                        val now = System.currentTimeMillis()
                        if (now - lastLog >= PROGRESS_MIN_INTERVAL_MS) {
                            lastLog = now
                            if (total > 0) {
                                val percent = (done * 100 / total).toInt().coerceIn(0, 100)
                                log("下载进度 $percent% ${sizeText(done)}/${sizeText(total)}")
                            } else {
                                log("已下载 ${sizeText(done)}")
                            }
                        }
                    }
                }
            }
            if (total > 0 && file.length() != total) {
                log("下载不完整 ${file.length()}/$total")
                return false
            }
            log("下载进度 100% ${sizeText(file.length())}")
            return true
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 优先放到 /sdcard/Download，没有存储权限就放到应用自己的目录
     */
    private fun updateDir(context: Context): File {
        if (canWritePublicStorage(context)) {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (ensureDir(downloadDir)) return downloadDir
        }
        val externalDir = context.getExternalFilesDir("update")
        if (externalDir != null && ensureDir(externalDir)) return externalDir
        val cacheDir = File(context.cacheDir, "update")
        ensureDir(cacheDir)
        return cacheDir
    }

    private fun ensureDir(dir: File): Boolean = dir.exists() || dir.mkdirs()

    private fun canWritePublicStorage(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) return true
        }
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun install(context: Context, apk: File, forPlugin: Boolean = false, autoInstall: Boolean = false, automatic: Boolean = false) {
        clearAutoInstall(context)
        if (!canInstallPackages(context)) {
            // 记下来，用户授权完回到前台自动继续装
            pendingInstall = PendingInstall(apk, forPlugin, automatic)
            log("请允许「安装未知应用」权限，授权返回后自动继续安装")
            openInstallPermissionSettings(context)
            return
        }
        pendingInstall = null
        try {
            val uri: Uri = if (Build.VERSION.SDK_INT >= 24) {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            } else {
                Uri.fromFile(apk)
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (autoInstall) {
                // 不要强制指定 component：Android 11+ 的包可见性可能让 resolveActivity 返回 null。
                // 能解析到就记下包名，解析不到也照样让系统安装器弹出，无障碍按窗口期 + 应用名确认。
                val installer = intent.resolveActivity(context.packageManager)
                saveInstallerWindow(context, InstallerWindow(installer?.packageName,
                    android.os.SystemClock.elapsedRealtime() + 180_000L))
            }
            log("开始安装 ${apk.name}")
            context.startActivity(intent)
        } catch (e: Exception) {
            clearAutoInstall(context)
            log("调起安装失败：${e.message}")
            e.printStackTrace()
        }
    }

    /**
     * 回到前台时调用，用户刚授权「安装未知应用」的话继续装
     */
    fun resumePendingInstall(context: Context) {
        val (apk, plugin, automatic) = pendingInstall ?: return onAccessibilityReady(context)
        if (!apk.exists()) {
            pendingInstall = null
            log("安装包不存在了 ${apk.absolutePath}")
            return
        }
        if (!canInstallPackages(context)) return
        pendingInstall = null
        val app = context.applicationContext
        // The download may have changed while Settings was in front. Recheck off the UI thread.
        Thread {
            val autoInstall = !plugin && MeAccessibilityService.isEnabled(app) && isSignedUpdate(app, apk)
            if (automatic && (!autoInstall || !MeSettings.isEnabled(app, MeSettings.KEY_AUTO_UPDATE))) return@Thread
            install(app, apk, plugin, autoInstall, automatic)
        }.start()
    }

    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 26) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri()
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            // 部分rom没有这个页面，退回到应用详情
            log("打开安装权限设置失败：${e.message}")
            try {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:${context.packageName}".toUri()
                )
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            } catch (e2: Exception) {
                log("打开应用详情失败：${e2.message}")
            }
        }
    }

    private fun versionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    /**
     * 版本号比较 latest 比 current 新返回true
     */
    fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest)
        val c = parseVersion(current)
        val size = maxOf(l.size, c.size)
        for (i in 0 until size) {
            val a = l.getOrElse(i) { 0 }
            val b = c.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    private fun parseVersion(version: String): List<Int> =
        version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .split('.', '-', '_', '+')
            .map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    private fun httpGetString(urlStr: String, allowNotFound: Boolean = false): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "workdayAlarmClockAndroid")
        }
        UnsafeHttps.configure(conn)
        try {
            val code = conn.responseCode
            if (allowNotFound && code == HttpURLConnection.HTTP_NOT_FOUND) return ""
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun sizeText(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1fMB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0fKB", bytes / 1024.0)
        else -> "${bytes}B"
    }
}
