package il.ac.tau.lecturesummarizer.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Wi-Fi check: if GitHub has a newer signed APK, download it and ask the user to confirm install. */
class AppUpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            val current = AppUpdate.versionCode(applicationContext)
            val found = UpdateCheck.check(current)
            if (found !is UpdateCheck.Result.Available) return Result.success()
            val already = AppUpdate.pending(applicationContext)
            val apk = if (already != null && already.first == found.release.versionName) already.second
            else AppUpdate.download(applicationContext, found.release)
            AppUpdate.notifyReady(applicationContext, found.release.versionName, apk)
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}
