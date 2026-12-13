package il.ac.tau.lecturesummarizer.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import il.ac.tau.lecturesummarizer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppUpdateSection() {
    val ctx = LocalContext.current
    val activity = ctx.findActivity()
    val scope = rememberCoroutineScope()
    val current = remember { AppUpdate.versionCode(ctx) }
    var status by remember { mutableStateOf("") }
    var release by remember { mutableStateOf<UpdateCheck.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(-1) }

    fun apply(result: UpdateCheck.Result) {
        when (result) {
            is UpdateCheck.Result.Available -> {
                release = result.release
                status = ctx.getString(R.string.update_available, result.release.versionName)
            }
            is UpdateCheck.Result.UpToDate -> {
                release = null
                status = ctx.getString(R.string.update_uptodate)
            }
            is UpdateCheck.Result.Failed -> if (AppUpdate.pending(ctx) == null) {
                status = ctx.getString(R.string.update_failed, result.message)
            }
        }
    }

    LaunchedEffect(Unit) {
        AppUpdate.pending(ctx)?.let { (name, _) ->
            status = ctx.getString(R.string.update_ready, name)
        }
        busy = true
        val result = withContext(Dispatchers.IO) { UpdateCheck.check(current) }
        apply(result)
        busy = false
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            if (busy) return@OutlinedButton
            busy = true
            status = ctx.getString(R.string.update_checking)
            scope.launch {
                apply(withContext(Dispatchers.IO) { UpdateCheck.check(current) })
                busy = false
            }
        }, enabled = !busy) { Text(stringResource(if (busy && progress < 0) R.string.update_checking else R.string.update_check)) }
        val ready = AppUpdate.pending(ctx)
        val offer = release
        if (activity != null && (ready != null || offer != null)) {
            Button(onClick = {
                if (busy) return@Button
                val downloaded = AppUpdate.pending(ctx)
                if (downloaded != null) {
                    AppUpdate.install(activity, downloaded.second)
                    return@Button
                }
                val next = offer ?: return@Button
                busy = true
                progress = 0
                scope.launch {
                    val file = runCatching {
                        val main = android.os.Handler(android.os.Looper.getMainLooper())
                        withContext(Dispatchers.IO) {
                            AppUpdate.download(ctx, next) { pct -> main.post { progress = pct } }
                        }
                    }
                    file.onSuccess { AppUpdate.install(activity, it) }
                    file.onFailure { status = ctx.getString(R.string.update_failed, it.message ?: "") }
                    progress = -1
                    busy = false
                }
            }, enabled = !busy) {
                Text(if (progress >= 0) stringResource(R.string.update_downloading, progress) else stringResource(R.string.update_install))
            }
        }
    }
    if (status.isNotBlank()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun android.content.Context.findActivity(): android.app.Activity? {
    var current = this
    while (current is android.content.ContextWrapper) {
        if (current is android.app.Activity) return current
        current = current.baseContext
    }
    return null
}
