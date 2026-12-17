package il.ac.tau.lecturesummarizer.moodle

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Signs in with the password saved on this phone, without opening a screen.
 * A wrong password, a verification code, or missing credentials is left for the user.
 * One hard failure blocks further attempts for hours so the university account is not locked.
 */
internal object SilentSignIn {
    const val HARD_COOLDOWN_MS = 6 * 3600_000L
    const val SOFT_COOLDOWN_MS = 15 * 60_000L
    private const val FRESH_MS = 60_000L
    private const val PAGE_TIMEOUT_MS = 50_000L
    private const val PREFS = "silent_signin"
    private const val BLOCK_UNTIL = "block_until"

    private val gate = Mutex()
    @Volatile private var moodleFreshAt = 0L
    @Volatile private var panoptoFreshAt = 0L

    /** True when [url] is back on the Moodle host, past the IdP. */
    fun moodleLanded(base: String, url: String): Boolean {
        val baseHost = runCatching { java.net.URI(base).host }.getOrNull()?.lowercase() ?: return false
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (uri.host?.lowercase() != baseHost) return false
        val full = url.lowercase()
        if ("nidp" in full || "saml" in full) return false
        val path = (uri.path ?: "").lowercase()
        return "/login" !in path
    }

    fun blockUntil(now: Long, hard: Boolean): Long = now + if (hard) HARD_COOLDOWN_MS else SOFT_COOLDOWN_MS

    /** @return true when the Moodle session is usable again. Notifies only when it is not. */
    suspend fun recoverMoodle(ctx: Context): Boolean {
        val base = MoodleStore(ctx).baseUrl
        val ok = attempt(ctx, Target.Moodle(base))
        if (ok) {
            ConnectionAuth.clearMoodle(ctx)
            MoodleClient.of(base).invalidate()
        } else ConnectionAuth.markMoodleNeeded(ctx)
        return ok
    }

    /** @return true when a Panopto session cookie is present again. Notifies only when it is not. */
    suspend fun recoverPanopto(ctx: Context, startUrl: String?): Boolean {
        val url = startUrl?.takeIf { it.startsWith("https://") } ?: Panopto.HOST
        val ok = attempt(ctx, Target.Panopto(url))
        if (ok) {
            ConnectionAuth.clearPanopto(ctx)
            MoodleClient.of(MoodleStore(ctx).baseUrl).let { it.invalidate(); it.resetPanoptoSession() }
        } else ConnectionAuth.markPanoptoNeeded(ctx)
        return ok
    }

    private suspend fun attempt(ctx: Context, target: Target): Boolean = gate.withLock {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val fresh = if (target is Target.Moodle) moodleFreshAt else panoptoFreshAt
        if (now - fresh < FRESH_MS) return@withLock true
        val login = UniversityLoginStore(app).load()
        if (login == null || !login.canAutoSubmit()) return@withLock false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (now < prefs.getLong(BLOCK_UNTIL, 0L)) return@withLock false
        if (target is Target.Moodle && withContext(Dispatchers.IO) { MoodleClient.of(target.base).isLoggedIn() }) {
            moodleFreshAt = now
            return@withLock true
        }
        val result = browse(app, target, login)
        when (result) {
            BrowseResult.SignedIn -> {
                val confirmed = when (target) {
                    is Target.Moodle -> withContext(Dispatchers.IO) { MoodleClient.of(target.base).isLoggedIn() }
                    is Target.Panopto -> Panopto.hasSessionCookie(Panopto.origin(target.startUrl))
                }
                if (confirmed) {
                    prefs.edit().remove(BLOCK_UNTIL).apply()
                    val at = System.currentTimeMillis()
                    if (target is Target.Moodle) moodleFreshAt = at else panoptoFreshAt = at
                    true
                } else {
                    prefs.edit().putLong(BLOCK_UNTIL, blockUntil(System.currentTimeMillis(), hard = false)).apply()
                    false
                }
            }
            BrowseResult.Rejected -> {
                prefs.edit().putLong(BLOCK_UNTIL, blockUntil(System.currentTimeMillis(), hard = true)).apply()
                false
            }
            BrowseResult.GaveUp -> {
                prefs.edit().putLong(BLOCK_UNTIL, blockUntil(System.currentTimeMillis(), hard = false)).apply()
                false
            }
        }
    }

    private sealed class Target {
        data class Moodle(val base: String) : Target()
        data class Panopto(val startUrl: String) : Target()
    }

    private enum class BrowseResult { SignedIn, Rejected, GaveUp }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun browse(ctx: Context, target: Target, login: UniversityLogin): BrowseResult =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val main = Handler(Looper.getMainLooper())
            val once = AtomicBoolean(false)
            var web: WebView? = null
            fun finish(result: BrowseResult) {
                if (!once.compareAndSet(false, true)) return
                main.post {
                    web?.let { w ->
                        w.stopLoading()
                        runCatching { w.removeJavascriptInterface("LsAndroid") }
                        w.destroy()
                    }
                    web = null
                    CookieManager.getInstance().flush()
                    if (cont.isActive) cont.resume(result)
                }
            }
            cont.invokeOnCancellation { finish(BrowseResult.GaveUp) }
            val timeout = Runnable { finish(BrowseResult.GaveUp) }
            main.post {
                if (once.get()) return@post
                try {
                    val w = WebView(ctx)
                    web = w
                    w.settings.javaScriptEnabled = true
                    w.settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
                    w.addJavascriptInterface(object {
                        @JavascriptInterface fun submitted(user: String, id: String, pass: String, auto: String) = Unit
                        @JavascriptInterface fun failed(message: String) { finish(BrowseResult.Rejected) }
                        @JavascriptInterface fun secondFactor() { finish(BrowseResult.Rejected) }
                        @JavascriptInterface fun started() = Unit
                    }, "LsAndroid")
                    fun assist(url: String) {
                        if (once.get()) return
                        if (LoginAssist.looksLikeLogin(url)) {
                            w.evaluateJavascript(LoginAssist.script(login, autoSubmit = true), null)
                        } else if ("panopto" in url.lowercase()) {
                            w.evaluateJavascript(PANOPTO_CONTINUE_JS, null)
                        }
                    }
                    fun consider(url: String?) {
                        if (url.isNullOrBlank() || once.get()) return
                        when (target) {
                            is Target.Moodle -> if (moodleLanded(target.base, url)) finish(BrowseResult.SignedIn)
                            is Target.Panopto -> if ("panopto" in url.lowercase() && !LoginAssist.looksLikeLogin(url) &&
                                Panopto.hasSessionCookie(Panopto.origin(url))) finish(BrowseResult.SignedIn)
                        }
                    }
                    w.webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { consider(url) }
                        override fun onPageFinished(view: WebView, url: String) {
                            if (once.get()) return
                            consider(url)
                            assist(url)
                            view.postDelayed({ if (!once.get()) assist(view.url ?: url) }, 600)
                            view.postDelayed({ if (!once.get()) assist(view.url ?: url) }, 1600)
                        }
                    }
                    val start = when (target) {
                        is Target.Moodle -> "${target.base.trimEnd('/')}/login/index.php"
                        is Target.Panopto -> target.startUrl
                    }
                    w.loadUrl(start)
                    main.postDelayed(timeout, PAGE_TIMEOUT_MS)
                } catch (_: Exception) {
                    finish(BrowseResult.GaveUp)
                }
            }
        }

    private const val PANOPTO_CONTINUE_JS =
        "(function(){if(window.__lsPanoptoGo)return;var a=document.querySelector('a[href*=\"Login\"],a[href*=\"/Auth/\"],a[href*=\"saml\"],a[href*=\"nidp\"]');if(a){window.__lsPanoptoGo=1;a.click();}})();"
}
