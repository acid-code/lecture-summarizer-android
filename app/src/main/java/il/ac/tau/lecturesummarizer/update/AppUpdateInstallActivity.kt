package il.ac.tau.lecturesummarizer.update

import android.app.Activity
import android.os.Bundle
import java.io.File

/** Notification tap: hand the already-downloaded APK to the system installer. */
class AppUpdateInstallActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("apk")
        val apk = path?.let { File(it) }
        val updates = File(filesDir, "updates").canonicalPath + "/"
        if (apk != null && apk.isFile && apk.canonicalPath.startsWith(updates)) {
            AppUpdate.install(this, apk)
        }
        finish()
    }
}
