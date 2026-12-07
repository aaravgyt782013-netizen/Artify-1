package com.artifyws.app.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.artifyws.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class UpdateInfo(
    val isChecking: Boolean = false,
    val isUpdateAvailable: Boolean = false,
    val latestVersion: String = "",
    val currentVersion: String = "",
    val releaseNotes: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String? = null,
    val downloadFileName: String? = null,
    val isDismissed: Boolean = false,
    /** Admin published this update with AUTO UPDATE: the app installs it by itself on launch. */
    val autoUpdate: Boolean = false,
    val message: String? = null,
    /** Release title and publish date, shown in the update dialog. */
    val releaseTitle: String = "",
    val publishedAt: String = "",
    val downloadSizeBytes: Long = 0L,
    /** The in-app update dialog is open (on launch, or from Settings / the banner). */
    val showDialog: Boolean = false,
    /** GitHub's "sha256:<hex>" for the chosen APK; null means the in-app install is unavailable. */
    val downloadDigest: String? = null,
    /** 0..100 while the APK downloads inside the app, null otherwise. */
    val downloadProgress: Int? = null,
    val readyToInstall: Boolean = false,
    val isInstalling: Boolean = false,
    val installError: String? = null,
)

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long = 0L,
    val digest: String? = null,
)

enum class ApkVariant {
    UNCOMPRESSED,
    ANDROID7,
    UNIVERSAL,
    /** vivo Origin Island build (separate package); never mixed with the others. */
    VIVO_ORIGIN,
}

@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val remoteConfigRepository: com.artifyws.app.data.admin.RemoteConfigRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("lastwave_updates", Context.MODE_PRIVATE)

    private val _updateInfo = MutableStateFlow(
        UpdateInfo(
            currentVersion = getCurrentVersion(),
        )
    )
    val updateInfo: StateFlow<UpdateInfo> = _updateInfo.asStateFlow()

    init {
        // A previous update's APK is no longer needed once the app restarts.
        scope.launch { File(context.cacheDir, "updates").deleteRecursively() }
        checkForUpdate(isSilent = true)
    }

    fun isUncompressedBuild(): Boolean {
        val pref = prefs.getString("preferred_variant", null)
        if (pref != null) {
            return pref.equals("uncompressed", ignoreCase = true) || pref.equals("raw", ignoreCase = true)
        }
        val buildType = runCatching { BuildConfig.BUILD_TYPE }.getOrDefault("")
        return buildType.equals("rawRelease", ignoreCase = true) ||
               buildType.contains("raw", ignoreCase = true) ||
               buildType.contains("uncompressed", ignoreCase = true)
    }

    fun getPreferredVariant(): String? = prefs.getString("preferred_variant", null)

    fun setPreferredVariant(variant: String?) {
        if (variant == null) {
            prefs.edit().remove("preferred_variant").apply()
        } else {
            prefs.edit().putString("preferred_variant", variant).apply()
        }
        checkForUpdate(isSilent = true)
    }

    fun getCurrentVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "5.0.0"
    } catch (_: Exception) {
        "5.0.0"
    }

    fun checkForUpdate(isSilent: Boolean = false) {
        scope.launch {
            _updateInfo.update {
                it.copy(
                    isChecking = true,
                    message = if (!isSilent) "Checking for updates..." else it.message,
                )
            }
            try {
                // Admin-published update (About & Info -> Update section) wins
                // over the GitHub release so the team can ship hotfix APKs.
                remoteConfigRepository.refresh()
                if (remoteConfigRepository.config.value.updateOverride != null) {
                    evaluateOverride()
                    return@launch
                }
                val request = Request.Builder()
                    .url("https://api.github.com/repos/aaravgyt782013-netizen/Artify-1/releases/latest")
                    .header("Accept", "application/vnd.github.v3+json")
                    .header("User-Agent", "Aaravune-Android")
                    .build()

                val response = withContext(Dispatchers.IO) {
                    okHttpClient.newCall(request).execute()
                }

                if (!response.isSuccessful) {
                    val code = response.code
                    _updateInfo.update {
                        it.copy(
                            isChecking = false,
                            message = if (!isSilent) "Could not check updates (HTTP $code)" else null,
                        )
                    }
                    return@launch
                }

                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val tagName = json.optString("tag_name", "")
                val releaseUrl = json.optString("html_url", "https://github.com/aaravgyt782013-netizen/Artify-1/releases")
                val releaseNotes = json.optString("body", "")
                val releaseTitle = json.optString("name", "")
                val publishedAt = json.optString("published_at", "")

                val apkAssets = mutableListOf<ReleaseAsset>()
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "").trim()
                        val download = asset.optString("browser_download_url", "").trim()
                        if (name.endsWith(".apk", ignoreCase = true) && download.isNotBlank()) {
                            apkAssets.add(
                                ReleaseAsset(
                                    name = name,
                                    downloadUrl = download,
                                    sizeBytes = asset.optLong("size", 0L),
                                    digest = if (asset.isNull("digest")) null else asset.optString("digest"),
                                ),
                            )
                        }
                    }
                }

                val bestAsset = selectBestAsset(
                    assets = apkAssets,
                    isUncompressed = isUncompressedBuild(),
                    sdkInt = Build.VERSION.SDK_INT,
                    isVivoOrigin = BuildConfig.VIVO_ORIGIN,
                    isTv = context.packageManager.getApplicationInfo(
                        context.packageName, android.content.pm.PackageManager.GET_META_DATA,
                    ).metaData?.getBoolean("com.artifyws.app.TV_BUILD", false) == true,
                )
                val downloadUrl = bestAsset?.downloadUrl ?: releaseUrl
                val downloadFileName = bestAsset?.name

                val currentVersion = getCurrentVersion()
                val hasNewer = isNewerVersion(tagName, currentVersion)
                val cleanTag = tagName.removePrefix("v").removePrefix("V")
                val dismissedVersion = prefs.getString("dismissed_version", null)
                val isDismissed = dismissedVersion == cleanTag

                // No update popup anywhere: availability is surfaced in
                // About → Update (and the inline banner there) only.
                _updateInfo.update {
                    it.copy(
                        isChecking = false,
                        isUpdateAvailable = hasNewer,
                        latestVersion = cleanTag,
                        currentVersion = currentVersion,
                        releaseNotes = releaseNotes,
                        releaseTitle = releaseTitle,
                        publishedAt = publishedAt,
                        downloadSizeBytes = bestAsset?.sizeBytes ?: 0L,
                        releaseUrl = releaseUrl,
                        downloadUrl = downloadUrl,
                        downloadFileName = downloadFileName,
                        downloadDigest = bestAsset?.digest,
                        autoUpdate = false,
                        isDismissed = isDismissed,
                        message = if (!isSilent) {
                            if (hasNewer) "New version $cleanTag available!" else "You're on the latest version ($currentVersion)"
                        } else null,
                    )
                }
                // FORCED update for GitHub-release-based checks too: the
                // non-cancellable dialog gates the app until the update lands.
                if (hasNewer) showDialog()
            } catch (e: Exception) {
                _updateInfo.update {
                    it.copy(
                        isChecking = false,
                        message = if (!isSilent) "Check failed: ${e.message ?: "Network error"}" else null,
                    )
                }
            }
        }
    }

    fun dismissUpdate(version: String) {
        val clean = version.removePrefix("v").removePrefix("V")
        prefs.edit().putString("dismissed_version", clean).apply()
        _updateInfo.update { it.copy(isDismissed = true) }
    }

    /** Settings' "Update Ready" and the banner open the in-app dialog, not the browser. */
    fun openUpdate(context: Context) = showDialog()

    fun showDialog() = _updateInfo.update { it.copy(showDialog = true) }

    fun hideDialog() = _updateInfo.update { it.copy(showDialog = false) }

    /** The release page, for the dialog's GitHub button. */
    fun openReleasePage(context: Context) {
        val targetUrl = _updateInfo.value.releaseUrl.ifBlank {
            "https://github.com/Clash-Projects/Aaravune-native/releases"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) { }
    }

    @Volatile private var activeDownload: okhttp3.Call? = null
    @Volatile private var downloadedApk: File? = null

    /**
     * Update now, as in Metrolist: downloads this build's APK inside the app,
     * checks it against the release's SHA-256 (when published) and our package
     * name, then hands it to the system installer. The user granted
     * REQUEST_INSTALL_PACKAGES consent ("install unknown apps"); on Android 12+
     * the session commits without a second system prompt, older versions show
     * the system's "Update this app?" confirmation. Admin-published URLs carry
     * no digest, so the checksum is verified only when GitHub provides one.
     * A release without an APK for this build falls back to the browser.
     */
    fun startUpdate(context: Context) {
        val info = _updateInfo.value
        val url = info.downloadUrl
        val fileName = info.downloadFileName
        val digest = info.downloadDigest
        if (fileName == null || url.isNullOrBlank()) return openDownload(context)
        // Before Android 8 unknown sources is a global setting the installer prompt checks itself.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _updateInfo.update { it.copy(installError = "Allow Aaravune to install apps, then tap Update again") }
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        if (info.downloadProgress != null || info.isInstalling) return
        if (info.readyToInstall && downloadedApk?.isFile == true) return install()
        _updateInfo.update { it.copy(downloadProgress = 0, installError = null, readyToInstall = false) }
        scope.launch {
            val result = runCatching { download(url, fileName, info.downloadSizeBytes, digest) }
            val file = result.getOrNull()
            val canceled = activeDownload?.isCanceled() == true
            activeDownload = null
            if (file == null) {
                _updateInfo.update {
                    it.copy(
                        downloadProgress = null,
                        installError = if (canceled) null
                        else "Download failed: ${result.exceptionOrNull()?.message ?: "network error"}",
                    )
                }
            } else {
                downloadedApk = file
                // Android 12+ commits the install with no prompt: the app
                // replaces itself and restarts into the new version. Older
                // versions need one system confirmation, so once the download
                // is ready surface the dialog with the "Install update" button.
                val silentCommit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                _updateInfo.update {
                    it.copy(downloadProgress = null, readyToInstall = true)
                }
                // Always proceed (no completion popup): Android 12+ commits
                // silently; older versions get the system confirmation from
                // the install receiver.
                install()
            }
        }
    }

    fun cancelDownload() {
        activeDownload?.cancel()
    }

    private fun download(url: String, fileName: String, expectedSize: Long, digest: String?): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach(File::delete)
        val partial = File(dir, "$fileName.part")
        val output = File(dir, fileName)
        val request = Request.Builder().url(url).header("User-Agent", "Aaravune-Android").build()
        val call = okHttpClient.newCall(request).also { activeDownload = it }
        call.execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = checkNotNull(response.body)
            val total = expectedSize.takeIf { it > 0 } ?: body.contentLength()
            check(dir.usableSpace > total + MIN_FREE_SPACE_BYTES) { "not enough storage" }
            var downloaded = 0L
            body.byteStream().use { input ->
                partial.outputStream().buffered().use { target ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(expectedSize <= 0 || downloaded <= expectedSize) { "file is larger than the release says" }
                        target.write(buffer, 0, count)
                        if (total > 0) {
                            val progress = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            _updateInfo.update { if (it.downloadProgress == progress) it else it.copy(downloadProgress = progress) }
                        }
                    }
                }
            }
            check(expectedSize <= 0 || downloaded == expectedSize) { "incomplete download" }
        }
        if (digest != null && !digestMatches(partial, digest)) {
            partial.delete()
            error("checksum mismatch")
        }
        // A wrong-package APK would install as a second app instead of updating this one.
        // The system installer itself rejects an APK signed with a different key.
        val archive = context.packageManager.getPackageArchiveInfo(partial.absolutePath, 0)
        if (archive?.packageName != context.packageName) {
            partial.delete()
            error("APK is not for this app")
        }
        check(partial.renameTo(output)) { "could not save the update" }
        return output
    }

    private fun install() {
        val file = downloadedApk?.takeIf { it.isFile } ?: run {
            _updateInfo.update { it.copy(readyToInstall = false) }
            return
        }
        _updateInfo.update { it.copy(isInstalling = true, installError = null) }
        scope.launch {
            val installer = context.packageManager.packageInstaller
            var sessionId = -1
            runCatching {
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(file.length())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    file.inputStream().use { input ->
                        session.openWrite("base.apk", 0, file.length()).use { out ->
                            input.copyTo(out)
                            session.fsync(out)
                        }
                    }
                    // FLAG_MUTABLE: the installer fills in the status extras.
                    val callback = PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        Intent(context, UpdateInstallReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    session.commit(callback.intentSender)
                }
                // The system kills the process while replacing the app. Mark
                // the attempt (per version for the About badge, per URL so a
                // republished APK never reinstalls itself) and bring the app
                // back up into the new version.
                prefs.edit()
                    .putBoolean("auto_attempted_" + _updateInfo.value.latestVersion, true)
                    .putBoolean("auto_attempted_url_" + _updateInfo.value.downloadUrl, true)
                    .putString("auto_applied_url", _updateInfo.value.downloadUrl)
                    .apply()
                scheduleRestart()
            }.onFailure { e ->
                if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
                _updateInfo.update { it.copy(isInstalling = false, installError = "Install failed: ${e.message}") }
            }
        }
    }

    /** Called by [UpdateInstallReceiver]; on success Android replaces and restarts the app. */
    internal fun onInstallResult(status: Int, message: String?) {
        _updateInfo.update {
            when (status) {
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> it.copy(isInstalling = false)
                else -> it.copy(isInstalling = false, installError = "Install failed" + (message?.let { m -> ": $m" } ?: ""))
            }
        }
    }

    /**
     * AUTO UPDATE: silent download + install on launch (see checkForUpdate).
     */
    @Volatile private var autoInstallInFlight = false

    /**
     * Evaluates the admin-published update override from the ALREADY-LOADED
     * config (no network call). Called after every live-config refresh so a
     * freshly published update reaches OPEN apps within seconds, not just on
     * the next launch. Also installs same-version republishes: the APK's URL
     * is the identity — once this device has applied that exact APK it never
     * reinstalls it.
     */
    fun evaluateOverride() {
        val override = remoteConfigRepository.config.value.updateOverride ?: return
        val currentVersion = getCurrentVersion()
        val hasNewer = isNewerVersion(override.version, currentVersion)
        val urlSeen = override.url.isNotBlank() && prefs.getString("auto_applied_url", null) == override.url
        val dismissed = prefs.getString("dismissed_version", null) == override.version.removePrefix("v").removePrefix("V")
        // AUTO UPDATE mode: the app downloads and installs this update BY
        // ITSELF — fully silent, no dialog. Normal mode never pops a dialog
        // either: the update is surfaced in About → Update only.
        // AUTO mode fires ONLY when a genuinely NEWER version exists. The
        // old `|| !urlSeen` clause also fired for the version the user ALREADY
        // runs (manual installs never write auto_applied_url), which popped
        // the forced update dialog on every launch and froze the app behind
        // it — the reported "app is not responding / touching buttons fails".
        // Same-version republishes still reach older devices because for them
        // hasNewer stays true.
        val auto = override.auto && hasNewer
        _updateInfo.update {
            it.copy(
                isChecking = false,
                isUpdateAvailable = hasNewer || auto,
                autoUpdate = auto,
                latestVersion = override.version,
                currentVersion = currentVersion,
                releaseNotes = override.notes,
                releaseUrl = override.url,
                releaseTitle = "Aaravune " + override.version,
                publishedAt = "",
                downloadUrl = override.url,
                downloadFileName = override.url.substringAfterLast('/'),
                downloadDigest = override.sha256?.let { hex -> "sha256:$hex" },
                isDismissed = dismissed,
                message = if (hasNewer || auto) "New version " + override.version + " available!" else "You're on the latest version (" + currentVersion + ")",
            )
        }
        if (auto) maybeAutoUpdate()
        // FORCED update: when an update is available but the silent install
        // cannot run (no install consent, auto off, or attempt failed), the
        // non-cancellable dialog gates the app until the update is installed.
        val canInstallSilently = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        val infoNow = _updateInfo.value
        if (infoNow.isUpdateAvailable && (!auto || !canInstallSilently) && !infoNow.readyToInstall) {
            showDialog()
        }
    }

    private fun maybeAutoUpdate() {
        val info = _updateInfo.value
        if (!info.autoUpdate || !info.isUpdateAvailable) return
        // One silent attempt per PUBLISHED APK (keyed by its URL): a
        // same-version republish gets a fresh URL, so it fires exactly once.
        val urlKey = "auto_attempted_url_" + info.downloadUrl
        val fileReady = info.readyToInstall && downloadedApk?.isFile == true
        // If the attempt failed, fall back to the regular About → Update flow
        // so the user can act manually instead of looping.
        if (info.downloadUrl != null && prefs.getBoolean(urlKey, false) && !fileReady) return
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        if (!canInstall) {
            // Cannot install silently yet: surface the FORCED dialog — its
            // Update button opens the consent screen ("install unknown apps")
            // and the dialog stays until the update is installed.
            showDialog()
            return
        }
        if (autoInstallInFlight) return
        autoInstallInFlight = true
        startUpdate(context)
    }

    /** After the system kills the app mid-install, open the (new) app again. */
    private fun scheduleRestart() {
        runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val callback = PendingIntent.getActivity(
                context,
                9001,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
            alarms.setAndAllowWhileIdle(
                android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + 2_500,
                callback,
            )
        }
    }

    /**
     * True when the CURRENTLY installed version arrived via the auto-update
     * system (the marker is written the moment its install session commits).
     * Used by About to show the "auto-updated" badge.
     */
    fun isAutoAppliedVersion(): Boolean =
        prefs.getBoolean("auto_attempted_" + getCurrentVersion(), false)

    /** Opens this build's APK download in the browser; used when the in-app install can't run. */
    fun openDownload(context: Context) {
        val targetUrl = _updateInfo.value.downloadUrl?.takeIf { it.isNotBlank() }
            ?: return openReleasePage(context)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) { }
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        if (remote.isBlank() || local.isBlank()) return false
        val cleanRemote = remote.removePrefix("v").removePrefix("V").substringBefore("-")
        val cleanLocal = local.removePrefix("v").removePrefix("V").substringBefore("-")
        if (cleanRemote == cleanLocal) return false

        val rParts = cleanRemote.split(".").mapNotNull { it.toIntOrNull() }
        val cParts = cleanLocal.split(".").mapNotNull { it.toIntOrNull() }

        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    companion object {
        private const val MIN_FREE_SPACE_BYTES = 16L * 1024 * 1024

        /** [digest] is GitHub's asset digest, "sha256:<64 hex>". Anything else never matches. */
        fun digestMatches(file: File, digest: String): Boolean {
            val expected = digest.takeIf { it.matches(Regex("sha256:[0-9a-fA-F]{64}")) }
                ?.removePrefix("sha256:") ?: return false
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    md.update(buffer, 0, count)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)
        }

        fun classifyAsset(name: String): ApkVariant {
            val lower = name.lowercase()
            return when {
                lower.contains("vivo") -> ApkVariant.VIVO_ORIGIN
                lower.contains("uncompressed") || lower.contains("-raw") || lower.contains("_raw") -> ApkVariant.UNCOMPRESSED
                lower.contains("android7") || lower.contains("legacy") -> ApkVariant.ANDROID7
                else -> ApkVariant.UNIVERSAL
            }
        }

        fun selectBestAsset(
            assets: List<ReleaseAsset>,
            isUncompressed: Boolean,
            sdkInt: Int,
            isVivoOrigin: Boolean = false,
            isTv: Boolean = false,
        ): ReleaseAsset? {
            // The vivo build is a different package: installing the other APK
            // would add a second app instead of updating, so each build only
            // ever picks from its own pool.
            fun isTvAsset(asset: ReleaseAsset): Boolean =
                Regex("(?:^|[-_])tv(?:[-_.]|$)", RegexOption.IGNORE_CASE).containsMatchIn(asset.name)
            val tvAssets = assets.filter { isTvAsset(it) && it.name.endsWith(".apk", true) && it.downloadUrl.isNotBlank() }
            // A TV update must never replace the remote UI with a phone APK (or vice versa).
            if (isTv) return tvAssets.firstOrNull()
            val apkAssets = assets.filter { !isTvAsset(it) &&
                it.name.endsWith(".apk", ignoreCase = true) && it.downloadUrl.isNotBlank() &&
                    (classifyAsset(it.name) == ApkVariant.VIVO_ORIGIN) == isVivoOrigin
            }
            if (apkAssets.isEmpty()) return null
            if (isVivoOrigin) return apkAssets.first()

            val target = when {
                sdkInt < 29 -> ApkVariant.ANDROID7
                isUncompressed -> ApkVariant.UNCOMPRESSED
                else -> ApkVariant.UNIVERSAL
            }

            // Direct match for target variant, preferring "universal" naming if present
            val matches = apkAssets.filter { classifyAsset(it.name) == target }
            if (matches.isNotEmpty()) {
                return matches.maxByOrNull { asset ->
                    val lower = asset.name.lowercase()
                    when (target) {
                        ApkVariant.UNIVERSAL -> if (lower.contains("universal")) 2 else 1
                        ApkVariant.UNCOMPRESSED -> if (lower.contains("universal")) 2 else 1
                        ApkVariant.ANDROID7 -> if (lower.contains("android7")) 2 else 1
                        ApkVariant.VIVO_ORIGIN -> 1
                    }
                }
            }

            // Fallback hierarchy if target variant was not present in this release:
            return when (target) {
                ApkVariant.UNCOMPRESSED -> {
                    apkAssets.firstOrNull { classifyAsset(it.name) == ApkVariant.UNIVERSAL }
                        ?: apkAssets.firstOrNull { classifyAsset(it.name) == ApkVariant.ANDROID7 }
                        ?: apkAssets.firstOrNull()
                }
                ApkVariant.UNIVERSAL -> {
                    apkAssets.firstOrNull { classifyAsset(it.name) == ApkVariant.UNCOMPRESSED }
                        ?: apkAssets.firstOrNull { classifyAsset(it.name) == ApkVariant.ANDROID7 }
                        ?: apkAssets.firstOrNull()
                }
                ApkVariant.ANDROID7 -> {
                    apkAssets.firstOrNull { classifyAsset(it.name) == ApkVariant.UNIVERSAL }
                        ?: apkAssets.firstOrNull()
                }
                ApkVariant.VIVO_ORIGIN -> apkAssets.firstOrNull()
            }
        }
    }
}
