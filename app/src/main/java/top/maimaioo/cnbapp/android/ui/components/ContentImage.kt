package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator

/** 正文与仓库文件共用图片加载、失败重试及双指缩放预览。 */
@Composable
fun ContentImage(model: Any, description: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as CNBApplication
    val generation by app.oauthManager.accountGeneration.collectAsState()
    var preview by remember(model, generation) { mutableStateOf(false) }
    var retry by remember(model, generation) { mutableIntStateOf(0) }
    val request = remember(model, generation, retry) {
        ImageRequest.Builder(context).data(model)
            // 附件可能是私有内容，不写入公共头像磁盘缓存，也不跨账号复用。
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCacheKey("content:$generation:$model:$retry")
            .listener(onError = { _, result ->
                AppDiagnostics.record("content-image", "load_failed=true", DiagnosticLevel.WARN, error = result.throwable)
            })
            .build()
    }
    Column(modifier.fillMaxWidth()) {
        Surface(onClick = { preview = true }, color = MaterialTheme.colorScheme.surfaceVariant) {
            SubcomposeAsyncImage(
                model = request, imageLoader = app.contentImageLoader,
                contentDescription = description.ifBlank { "图片" }, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 360.dp),
                loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
                error = { Column(Modifier.padding(12.dp)) {
                    Text(description.ifBlank { "图片" })
                    TextButton(onClick = { retry++ }) { Text("加载失败，重试") }
                } },
            )
        }
    }
    if (preview) Dialog(onDismissRequest = { preview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember(model) { mutableFloatStateOf(1f) }
        var offset by remember(model) { mutableStateOf(Offset.Zero) }
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("重置") }
                    TextButton(onClick = { preview = false }) { Text("关闭") }
                }
                Box(Modifier.weight(1f).fillMaxWidth().pointerInput(model) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }, contentAlignment = Alignment.Center) {
                    SubcomposeAsyncImage(model = request, imageLoader = app.contentImageLoader,
                        contentDescription = description.ifBlank { "图片预览" }, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                        },
                        loading = { CircularProgressIndicator() },
                        error = { TextButton(onClick = { retry++ }) { Text("加载失败，重试") } },
                    )
                }
            }
        }
    }
}
