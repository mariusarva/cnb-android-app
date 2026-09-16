package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.ContentItem
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModelFactory

/**
 * 代码浏览页：浏览目录树与查看文件内容。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeBrowserScreen(repoPath: String, ref: String, path: String, navController: NavController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
    val viewModel: CodeBrowserViewModel = viewModel(factory = CodeBrowserViewModelFactory(app))
    LaunchedEffect(repoPath, ref, path) {
        if (path.isBlank()) {
            viewModel.loadDir(repoPath, ref.ifBlank { null }, null)
        } else {
            viewModel.loadDir(repoPath, ref.ifBlank { null }, path)
        }
    }

    val items by viewModel.items.collectAsState()
    val fileContent by viewModel.fileContent.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val error by viewModel.error.collectAsState()

    var currentDir by remember { mutableStateOf(path) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentDir.ifBlank { "/" }, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                error != null -> Text(
                    error.orEmpty(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                    color = MaterialTheme.colorScheme.error
                )
                fileContent != null -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    items(fileContent.orEmpty().lines()) { line ->
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(8.dp)
                ) {
                    items(items, key = { it.path }) { item ->
                        DirectoryItem(item) {
                            if (item.type == "dir" || item.type == "tree") {
                                currentDir = item.path
                                viewModel.loadDir(repoPath, ref.ifBlank { null }, item.path)
                            } else {
                                viewModel.loadFile(repoPath, ref.ifBlank { null }, item.path)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryItem(item: ContentItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (item.type == "dir" || item.type == "tree") Icons.Filled.Folder else Icons.Filled.Description,
            contentDescription = null,
            tint = if (item.type == "dir" || item.type == "tree") {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(item.name, fontWeight = FontWeight.Medium)
    }
}
