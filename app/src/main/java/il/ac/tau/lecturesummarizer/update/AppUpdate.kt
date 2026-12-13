package il.ac.tau.lecturesummarizer.update

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import il.ac.tau.lecturesummarizer.LectureApp
import il.ac.tau.lecturesummarizer.R
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Download a signed GitHub APK and hand it to the system installer. The user still confirms once. */
object AppUpdate {
    private const val PREFS = "app_update"
    private const val CHECK_GAP_MS = 12 * 3600_000L
    private const val NOTICE = 0x33001
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .callTimeout(30, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun versionCode(ctx: Context): Long {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    /** Wi-Fi check about every 12 hours, plus one soon after launch if the last check is stale. */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        val wifi = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
        wm.enqueueUniquePeriodicWork(
            "app-update-periodic",
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AppUpdateWorker>(12, TimeUnit.HOURS).setConstraints(wifi).build(),
        )
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("checked", 0L) < CHECK_GAP_MS) return
        wm.enqueueUniqueWork(
            "app-update",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AppUpdateWorker>().setConstraints(wifi).build(),
        )
    }

    fun noteChecked(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("checked", System.currentTimeMillis()).apply()
    }

    fun download(ctx: Context, release: UpdateCheck.Release, onProgress: (Int) -> Unit = {}): File {
        val dest = File(ctx.filesDir, "updates/${release.versionName}.apk")
        dest.parentFile?.mkdirs()
        val request = Request.Builder().url(release.apkUrl)
            .header("User-Agent", "lecture-summarizer-android")
            .header("Accept", "application/vnd.android.package-archive")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("empty body")
            val total = body.contentLength()
            val tmp = File(dest.path + ".part")
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var reported = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != reported) {
                                reported = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (dest.exists() && !dest.delete()) error("could not replace previous download")
            if (!tmp.renameTo(dest)) error("could not save the update")
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("pending_code", release.versionCode)
            .putString("pending_name", release.versionName)
            .putString("pending_path", dest.absolutePath)
            .apply()
        return dest
    }

    fun pending(ctx: Context): Pair<String, File>? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = prefs.getLong("pending_code", 0L)
        val name = prefs.getString("pending_name", null) ?: return null
        val path = prefs.getString("pending_path", null) ?: return null
        val file = File(path)
        if (code <= versionCode(ctx) || !file.isFile) return null
        return name to file
    }

    fun notifyReady(ctx: Context, versionName: String, apk: File) {
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, AppUpdateInstallActivity::class.java).putExtra("apk", apk.absolutePath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = NotificationCompat.Builder(ctx, LectureApp.CHANNEL_JOBS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(ctx.getString(R.string.update_notify_title))
            .setContentText(ctx.getString(R.string.update_notify_body, versionName))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(NOTICE, notice) } catch (_: SecurityException) { }
    }

    /** Opens the system installer, or the "allow this app to install" screen if that is still off. */
    fun install(activity: Activity, apk: File) {
        val allowed = if (Build.VERSION.SDK_INT >= 26) activity.packageManager.canRequestPackageInstalls() else true
        if (!allowed) {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName)))
            return
        }
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val installers = activity.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .plus(listOf("com.google.android.packageinstaller", "com.android.packageinstaller"))
        installers.distinct().forEach { pkg ->
            runCatching { activity.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        activity.startActivity(intent)
    }
}
