package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Adjust
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.maimaioo.cnbapp.android.data.local.HomeLayout
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.repository.HomeProjectState
import top.maimaioo.cnbapp.android.repository.homeIssueLabel
import top.maimaioo.cnbapp.android.repository.homePullLabel
import top.maimaioo.cnbapp.android.repository.isActiveBuildStatus
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.RepositoryPinButton
import top.maimaioo.cnbapp.android.ui.components.SortableProjectList
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults

/** 首页围绕手动钉住的常用项目，两种布局共用数据、顺序与访问边界。 */
@Composable
fun HomeScreen(navController: NavController, authViewModel: AuthViewModel, workbench: WorkbenchViewModel) {
    val pinned by workbench.pinned.collectAsState()
    val projects by workbench.projects.collectAsState()
    val layout by workbench.layout.collectAsState()
    val accountReady by workbench.accountReady.collectAsState()
    val profileLoading by authViewModel.loading.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, workbench) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            workbench.setActive(true)
            try {
                while (isActive) {
                    delay(10_000L)
                    workbench.refresh(false)
                    workbench.refreshActiveBuilds()
                }
            } finally { workbench.setActive(false) }
        }
    }
    HomeContent(
        pinned = pinned, projects = projects, layout = layout,
        accountMessage = if (accountReady) null else if (profileLoading) "正在加载账号资料…" else "账号资料暂不可用，请在“我的”页重试加载",
        onOrder = workbench::reorder,
        onDraggingChanged = workbench::setSorting,
        onRefresh = workbench::refresh,
        onUnpin = { workbench.setPinned(it, false) },
        onOpenRepo = { navController.navigate(Routes.repoDetail(it.path, it.isSecretRepository)) },
        onBuild = { repo, build -> navController.navigate(Routes.buildDetail(repo.path, build.sn)) },
        onIssues = { navController.navigate(Routes.repoDetail(it.path, it.isSecretRepository, openIssues = true)) },
        onPulls = { navController.navigate(Routes.repoDetail(it.path, it.isSecretRepository, openPulls = true)) },
        onRetry = workbench::retry,
        onOrganizations = { navController.navigate(Routes.MY_GROUPS) },
    )
}

@Composable
internal fun HomeContent(
    pinned: List<Repo>, projects: Map<String, HomeProjectState>, layout: HomeLayout,
    accountMessage: String? = null,
    onOrder: (List<String>) -> Unit, onUnpin: (Repo) -> Unit, onOpenRepo: (Repo) -> Unit,
    onBuild: (Repo, Build) -> Unit, onIssues: (Repo) -> Unit, onPulls: (Repo) -> Unit, onRetry: (Repo) -> Unit,
    onOrganizations: () -> Unit,
    onDraggingChanged: (Boolean) -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    SortableProjectList(repos = pinned, title = "常用项目", onOrder = onOrder, bottomAlignedFooter = true, onDraggingChanged = onDraggingChanged,
        onRefresh = onRefresh, contentBottomPadding = 96.dp,
        itemSpacing = if (layout == HomeLayout.COMPACT) 8.dp else 12.dp,
        after = {
            if (pinned.isEmpty()) item("home-empty") {
                Text(accountMessage ?: "暂无钉住的仓库", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            }
            item("organizations") {
                Column(Modifier.testTag("home-organizations").padding(top = 12.dp)) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable(onClick = onOrganizations).padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CnbIconTile(Icons.Default.Groups, size = 32.dp)
                        Text("我的组织", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        Text("更多", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                        Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, contentDescription = null, modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    ) { pinnedRepo, handle ->
        val state = projects[pinnedRepo.path]
        val repo = state?.repo ?: pinnedRepo
        val content: @Composable ColumnScope.() -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { onOpenRepo(repo) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CnbIconTile(Icons.Default.FolderOpen, size = 32.dp)
                    Column(Modifier.weight(1f)) {
                        Text(repo.name.ifBlank { repo.path.substringAfterLast('/') }, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(repo.path.substringBeforeLast('/', ""), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (handle != null) handle() else RepositoryPinButton(repo, true) { onUnpin(pinnedRepo) }
            }
            when {
                repo.isSecretRepository -> Text("密钥仓库 · 请在网页查看", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                state?.error != null -> HomeSummaryRow(Icons.Default.History, state.error, true) { onRetry(pinnedRepo) }
                state == null || state.loading -> HomeSummaryRow(Icons.Default.History, "正在加载项目状态…") {}
                else -> {
                    val build = state.build.value
                    val buildResult = homeBuildResult(build?.status)
                    HomeSummaryRow(
                        when {
                            build == null || isActiveBuildStatus(build.status) -> Icons.Default.History
                            buildResult == HomeBuildResult.SUCCESS -> Icons.Default.CheckCircleOutline
                            else -> Icons.Default.ErrorOutline
                        },
                        when {
                            state.build.loading -> "正在加载构建…"
                            state.build.error != null -> state.build.error
                            build == null -> "暂无构建"
                            else -> homeBuildLabel(build.status)
                        },
                        enabled = state.build.error != null || build?.sn?.isNotBlank() == true,
                        trailing = build?.displayTime?.let { formatHomeBuildTime(it) },
                        contentColor = when {
                            state.build.loading || state.build.error != null -> MaterialTheme.colorScheme.onSurface
                            buildResult == HomeBuildResult.SUCCESS -> if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF81C784) else Color(0xFF2E7D32)
                            buildResult == HomeBuildResult.FAILURE -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                    ) { if (state.build.error != null) onRetry(pinnedRepo) else if (build != null) onBuild(repo, build) }
                    HomeSummaryRow(Icons.Default.Adjust,
                        when {
                            state.issues.loading -> "正在加载 Issue…"
                            state.issues.error != null -> state.issues.error
                            else -> homeIssueLabel(state.issues.value.orEmpty())
                        }, enabled = !state.issues.loading,
                    ) { if (state.issues.error != null) onRetry(pinnedRepo) else onIssues(repo) }
                    HomeSummaryRow(Icons.AutoMirrored.Filled.CallMerge,
                        when {
                            state.pulls.loading -> "正在加载 PR…"
                            state.pulls.error != null -> state.pulls.error
                            else -> homePullLabel(state.pulls.value.orEmpty())
                        }, enabled = !state.pulls.loading,
                    ) { if (state.pulls.error != null) onRetry(pinnedRepo) else onPulls(repo) }
                }
            }
        }
        val compactContent: @Composable ColumnScope.() -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { onOpenRepo(repo) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CnbIconTile(Icons.Default.FolderOpen, size = 32.dp)
                    Column(Modifier.weight(1f)) {
                        Text(repo.name.ifBlank { repo.path.substringAfterLast('/') }, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(repo.path.substringBeforeLast('/', ""), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (handle != null) handle() else RepositoryPinButton(repo, true) { onUnpin(pinnedRepo) }
            }
            when {
                repo.isSecretRepository -> Text("密钥仓库 · 请在网页查看", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 2.dp))
                state?.error != null -> Row(Modifier.fillMaxWidth().clickable(enabled = true) { onRetry(pinnedRepo) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurface)
                    Text(state.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                state == null || state.loading -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurface)
                    Text("正在加载项目状态…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                else -> {
                    val build = state.build.value
                    val buildResult = homeBuildResult(build?.status)
                    val buildColor = when {
                        state.build.loading || state.build.error != null -> MaterialTheme.colorScheme.onSurface
                        buildResult == HomeBuildResult.SUCCESS -> if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF81C784) else Color(0xFF2E7D32)
                        buildResult == HomeBuildResult.FAILURE -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Row(Modifier.fillMaxWidth().clickable(
                            enabled = state.build.error != null || build?.sn?.isNotBlank() == true,
                        ) { if (state.build.error != null) onRetry(pinnedRepo) else if (build != null) onBuild(repo, build) }
                        .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            when {
                                build == null || isActiveBuildStatus(build.status) -> Icons.Default.History
                                buildResult == HomeBuildResult.SUCCESS -> Icons.Default.CheckCircleOutline
                                else -> Icons.Default.ErrorOutline
                            },
                            contentDescription = null, modifier = Modifier.size(15.dp), tint = buildColor,
                        )
                        Text(
                            when {
                                state.build.loading -> "正在加载构建…"
                                state.build.error != null -> state.build.error
                                build == null -> "暂无构建"
                                else -> homeBuildLabel(build.status)
                            },
                            style = MaterialTheme.typography.bodySmall, color = buildColor,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        build?.displayTime?.let { formatHomeBuildTime(it) }?.let { time ->
                            Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Adjust, contentDescription = null, modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            when {
                                state.issues.loading -> "正在加载 Issue…"
                                state.issues.error != null -> state.issues.error
                                else -> homeIssueLabel(state.issues.value.orEmpty())
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable(enabled = !state.issues.loading) {
                                if (state.issues.error != null) onRetry(pinnedRepo) else onIssues(repo)
                            },
                        )
                        Text("·", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            when {
                                state.pulls.loading -> "正在加载 PR…"
                                state.pulls.error != null -> state.pulls.error
                                else -> homePullLabel(state.pulls.value.orEmpty())
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable(enabled = !state.pulls.loading) {
                                if (state.pulls.error != null) onRetry(pinnedRepo) else onPulls(repo)
                            },
                        )
                    }
                }
            }
        }
        if (layout == HomeLayout.CARDS) {
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(12.dp),
            ) {
                content()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) { compactContent() }
        }
    }
}

@Composable
private fun HomeSummaryRow(
    icon: ImageVector, label: String, enabled: Boolean = false, trailing: String? = null,
    contentColor: Color? = null, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp), tint = contentColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = contentColor ?: MaterialTheme.colorScheme.onSurface)
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(max = 110.dp))
    }
}

private enum class HomeBuildResult { SUCCESS, FAILURE, OTHER }

private fun homeBuildResult(status: String?): HomeBuildResult = when (status?.lowercase(java.util.Locale.ROOT)) {
    "success", "passed", "ok" -> HomeBuildResult.SUCCESS
    "failed", "failure", "error", "timeout", "timed_out" -> HomeBuildResult.FAILURE
    else -> HomeBuildResult.OTHER
}

internal fun homeBuildLabel(status: String): String = when {
    homeBuildResult(status) == HomeBuildResult.SUCCESS -> "构建通过"
    homeBuildResult(status) == HomeBuildResult.FAILURE -> "构建失败"
    status.lowercase(java.util.Locale.ROOT) in setOf("cancelled", "canceled", "cancel", "stopped", "terminated") -> "构建已取消"
    status.equals("skipped", ignoreCase = true) -> "构建已跳过"
    else -> if (isActiveBuildStatus(status)) "构建进行中" else "构建状态：${status.ifBlank { "未知" }}"
}

@Composable
private fun formatHomeBuildTime(value: String): String? {
    val formatted = formatBuildTimestamp(value, rememberDeviceTimeZone()) ?: return null
    return if (formatted.matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"))) formatted.substring(5, 16) else formatted
}
