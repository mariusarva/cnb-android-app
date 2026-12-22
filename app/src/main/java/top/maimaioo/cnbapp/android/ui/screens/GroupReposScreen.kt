package top.maimaioo.cnbapp.android.ui.screens

import top.maimaioo.cnbapp.android.ui.components.RepoCard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.GroupReposViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.GroupReposViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/** 组织仓库页：展示当前登录身份可见的全部直接仓库。 */
@Composable
fun GroupReposScreen(groupPath: String, navController: NavController, workbench: WorkbenchViewModel) {
    val viewModel: GroupReposViewModel = viewModel(
        factory = GroupReposViewModelFactory(currentApplication()),
    )
    LaunchedEffect(groupPath) { viewModel.load(groupPath) }

    val repos by viewModel.repos.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val error by viewModel.error.collectAsState()
    val pinned by workbench.pinned.collectAsState()
    val accountReady by workbench.accountReady.collectAsState()
    val pinnedPaths = pinned.mapTo(hashSetOf()) { it.path }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = groupPath,
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (loading && repos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = if (error.isNullOrBlank()) "共 ${repos.size} 个仓库" else error.orEmpty(),
                        color = if (error.isNullOrBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
                items(repos, key = { repo -> repo.id.takeIf { it != 0L } ?: repo.path }) { repo ->
                    RepoCard(repo, isPinned = repo.path in pinnedPaths, pinEnabled = accountReady,
                        onPinChange = { workbench.setPinned(repo, it) }) {
                        navController.navigate(Routes.repoDetail(repo.path, repo.isSecretRepository))
                    }
                }
            }
        }
    }
}

@Composable
private fun currentApplication(): CNBApplication =
    androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
