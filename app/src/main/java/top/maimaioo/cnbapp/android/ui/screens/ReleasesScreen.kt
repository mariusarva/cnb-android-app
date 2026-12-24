package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.widget.Toast
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.CnbRelease
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.MarkdownContent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

@Composable
internal fun ReleaseListContent(
    repoPath: String,
    releases: List<CnbRelease>,
    loading: Boolean,
    error: String?,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
) {
    when {
        loading && releases.isEmpty() -> Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        error != null && releases.isEmpty() -> Column(
            modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(error, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onRetry) { Text("重试") }
        }
        releases.isEmpty() -> Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text("暂无发布", style = MaterialTheme.typography.bodyLarge)
        }
        else -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(releases, key = { it.id.ifBlank { it.tagName } }) { rel ->
                CnbSolidCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpen(rel.tagName) },
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        rel.tagName + (rel.name?.takeIf { it.isNotBlank() && it != rel.tagName }?.let { " · $it" } ?: ""),
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        ((rel.publishedAt ?: rel.createdAt)?.takeIf { it.isNotBlank() } ?: "未知时间") + " · 附件 ${rel.assets.size}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
}

@Composable
internal fun ReleaseDetailContent(
    repoPath: String,
    tag: String,
    cached: CnbRelease?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as CNBApplication
    var release by remember(repoPath, tag) { mutableStateOf<CnbRelease?>(cached) }
    var loading by remember(repoPath, tag) { mutableStateOf(cached == null) }
    var error by remember(repoPath, tag) { mutableStateOf<String?>(null) }

    LaunchedEffect(repoPath, tag) {
        try {
            release = app.apiRepository.getReleaseByTag(repoPath, tag)
            error = null
        } catch (e: Exception) {
            if (release == null) error = e.message ?: "加载发布详情失败"
        } finally {
            loading = false
        }
    }

    val rel = release
    when {
        rel == null && loading -> Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        rel == null -> Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error ?: "未找到发布", color = MaterialTheme.colorScheme.error)
        }
        else -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                CnbSolidCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                    Text(rel.name?.takeIf { it.isNotBlank() } ?: rel.tagName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("Tag: ${rel.tagName}", style = MaterialTheme.typography.bodyMedium)
                    (rel.publishedAt ?: rel.createdAt)?.takeIf { it.isNotBlank() }?.let {
                        Text("发布时间: $it", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (!rel.body.isNullOrBlank()) {
                        MarkdownContent(source = rel.body, repoPath = repoPath)
                    } else {
                        Text("（无发布说明）", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                Text("附件（${rel.assets.size}）", fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (rel.assets.isEmpty()) {
                item { Text("暂无附件", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp)) }
            } else {
                items(rel.assets, key = { it.id.ifBlank { it.name } }) { asset ->
                    CnbSolidCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val url = asset.downloadLink
                            try {
                                if (url.isNullOrBlank()) throw IllegalStateException("empty url")
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (e: Exception) {
                                Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
                            }
                        },
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Text(asset.name, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        val sizeText = when {
                            asset.size >= 1024L * 1024L -> "%.2f MB".format(asset.size / 1024.0 / 1024.0)
                            asset.size >= 1024L -> "%.1f KB".format(asset.size / 1024.0)
                            else -> "${asset.size} B"
                        }
                        Text(sizeText, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            item {
                TextButton(onClick = {
                    val webUrl = "https://cnb.cool/$repoPath/-/releases/tag/${Uri.encode(tag)}"
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
                    } catch (e: Exception) {
                        Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("在浏览器打开发布页") }
                Spacer(Modifier.height(80.dp))
            }
        }
    }
}
