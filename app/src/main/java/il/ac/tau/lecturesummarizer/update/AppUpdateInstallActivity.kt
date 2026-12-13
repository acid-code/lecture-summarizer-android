package il.ac.tau.lecturesummarizer.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import java.io.File

/**
 * Notification tap: hand the already-downloaded APK to the system installer.
 * If "install unknown apps" is still off, wait for that settings screen and continue.
 * Finishing here used to drop the notification (it auto-cancels on tap) and never open the installer.
 */
class AppUpdateInstallActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) proceed()
    }

    @Deprecated("Settings screen result; Activity Result API needs a ComponentActivity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SOURCES) return
        val apk = apk()
        if (apk != null && canInstall()) AppUpdate.install(this, apk)
        finish()
    }

    private fun proceed() {
        val apk = apk() ?: run { finish(); return }
        if (!canInstall()) {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                REQ_SOURCES,
            )
            return
        }
        AppUpdate.install(this, apk)
        finish()
    }

    private fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun apk(): File? {
        val path = intent.getStringExtra("apk") ?: return null
        val file = File(path)
        val updates = File(filesDir, "updates").canonicalPath + File.separator
        return file.takeIf { it.isFile && it.canonicalPath.startsWith(updates) }
    }

    private companion object {
        const val REQ_SOURCES = 31
    }
}
