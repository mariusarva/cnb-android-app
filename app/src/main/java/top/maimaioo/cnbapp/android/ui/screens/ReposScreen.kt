package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel

/**
 * 仓库 Tab：展示我的全部仓库。
 */
@Composable
fun ReposScreen(navController: NavController, authViewModel: top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel) {
    val mainViewModel: MainViewModel = viewModel()
    val allRepos by mainViewModel.allRepos.collectAsState()
    val loading by mainViewModel.loading.collectAsState()

    if (loading && allRepos.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "共 ${allRepos.size} 个仓库",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(allRepos) { repo ->
            RepoCard(repo) {
                navController.navigate(Routes.repoDetail(repo.path, repo.isSecretRepository))
            }
        }
    }
}
