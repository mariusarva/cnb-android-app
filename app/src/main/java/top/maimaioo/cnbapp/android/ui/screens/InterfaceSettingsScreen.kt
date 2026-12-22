package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.theme.BottomBarState
import top.maimaioo.cnbapp.android.ui.theme.KeyColors
import top.maimaioo.cnbapp.android.ui.theme.ThemeState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

private val themeModes = listOf(
    "跟随系统" to ThemeState.MODE_SYSTEM,
    "浅色" to ThemeState.MODE_LIGHT,
    "深色（纯黑）" to ThemeState.MODE_DARK,
    "深色（灰黑）" to ThemeState.MODE_DARK_GRAY,
    "跟随系统（纯黑）" to ThemeState.MODE_SYSTEM_BLACK,
    "跟随系统（灰黑）" to ThemeState.MODE_SYSTEM_GRAY,
    "莫奈跟随系统" to ThemeState.MODE_MONET_SYSTEM,
    "莫奈浅色" to ThemeState.MODE_MONET_LIGHT,
    "莫奈深色" to ThemeState.MODE_MONET_DARK,
)

private val bottomBarLabels = listOf(
    "home" to "首页",
    "repos" to "仓库",
    "issues" to "协作",
    "builds" to "构建",
    "profile" to "我的",
)

/** 界面与主题：主题模式（9 档）、种子色（跟随壁纸 + 7 色）、底栏可见项。 */
@Composable
fun InterfaceSettingsScreen(navController: NavController) {
    val context = LocalContext.current
    val mode = ThemeState.mode
    val seedIndex = ThemeState.seedIndex
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "界面与主题",
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            SmallTitle("主题模式")
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                insideMargin = PaddingValues(vertical = 4.dp),
                colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface),
            ) {
                themeModes.forEach { (label, value) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                ThemeState.mode = value
                                ThemeState.save(context)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        RadioButton(selected = mode == value, onClick = null)
                    }
                }
            }

            SmallTitle("种子色")
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                insideMargin = PaddingValues(vertical = 4.dp),
                colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            ThemeState.seedIndex = 0
                            ThemeState.save(context)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("跟随壁纸", style = MaterialTheme.typography.bodyLarge)
                    RadioButton(selected = seedIndex == 0, onClick = null)
                }
                KeyColors.forEachIndexed { index, seed ->
                    val value = index + 1
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                ThemeState.seedIndex = value
                                ThemeState.save(context)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .background(seed.color, CircleShape),
                            )
                            Text("${seed.zh}  ${seed.en}", style = MaterialTheme.typography.bodyLarge)
                        }
                        RadioButton(selected = seedIndex == value, onClick = null)
                    }
                }
            }

            SmallTitle("底栏")
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                insideMargin = PaddingValues(vertical = 4.dp),
                colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface),
            ) {
                bottomBarLabels.forEach { (route, label) ->
                    val visible = BottomBarState.isVisible(route)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = visible,
                            onCheckedChange = { checked -> BottomBarState.setVisible(context, route, checked) },
                        )
                    }
                }
            }

            Text(
                "莫奈取色会跟随壁纸主色；非莫奈模式下仅替换强调色",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
    }
}
