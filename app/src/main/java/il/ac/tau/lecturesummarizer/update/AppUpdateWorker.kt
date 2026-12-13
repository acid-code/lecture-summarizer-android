package il.ac.tau.lecturesummarizer.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Wi-Fi check: if GitHub has a newer signed APK, download it and ask the user to confirm install. */
class AppUpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            when (val found = UpdateCheck.check(AppUpdate.versionCode(applicationContext))) {
                is UpdateCheck.Result.Failed -> return if (runAttemptCount < 3) Result.retry() else done()
                is UpdateCheck.Result.UpToDate -> return done()
                is UpdateCheck.Result.Available -> {
                    val already = AppUpdate.pending(applicationContext)
                    val apk = if (already != null && already.first == found.release.versionName) already.second
                    else AppUpdate.download(applicationContext, found.release)
                    AppUpdate.notifyReady(applicationContext, found.release.versionName, apk)
                    return done()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return if (runAttemptCount < 3) Result.retry() else done()
        }
    }

    private fun done(): Result {
        AppUpdate.noteChecked(applicationContext)
        return Result.success()
    }
}
