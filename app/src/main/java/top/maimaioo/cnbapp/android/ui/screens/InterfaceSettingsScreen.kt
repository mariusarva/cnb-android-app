package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.cnbTintSurface
import top.maimaioo.cnbapp.android.ui.theme.BottomBarState
import top.maimaioo.cnbapp.android.ui.theme.KeyColors
import top.maimaioo.cnbapp.android.ui.theme.ThemeState
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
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

private val bottomBarIcons: Map<String, ImageVector> = mapOf(
    "home" to Icons.Filled.Home,
    "repos" to Icons.Filled.Folder,
    "issues" to Icons.Filled.Forum,
    "builds" to Icons.Filled.Build,
    "profile" to Icons.Filled.Person,
)

@Composable
private fun SectionHeader(title: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 4.dp, height = 14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.size(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ChoiceTile(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) cnbTintSurface(0.16f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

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
                .padding(bottom = 32.dp),
        ) {
            SectionHeader("主题模式")
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                themeModes.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { (label, value) ->
                            ChoiceTile(
                                text = label,
                                selected = mode == value,
                                onClick = {
                                    ThemeState.mode = value
                                    ThemeState.save(context)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            SectionHeader("种子色")
            val seedItems: List<Triple<String, Color?, Int>> =
                listOf(Triple<String, Color?, Int>("跟随壁纸", null, 0)) +
                    KeyColors.mapIndexed { i, seed -> Triple<String, Color?, Int>("${seed.zh}  ${seed.en}", seed.color, i + 1) }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                seedItems.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { item ->
                            val label = item.first
                            val color = item.second
                            val value = item.third
                            ChoiceTile(
                                text = label,
                                selected = seedIndex == value,
                                onClick = {
                                    ThemeState.seedIndex = value
                                    ThemeState.save(context)
                                },
                                modifier = Modifier.weight(1f),
                                leading = {
                                    Box(
                                        Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(color ?: Color.Transparent)
                                            .border(
                                                1.5.dp,
                                                if (color == null) MaterialTheme.colorScheme.onSurfaceVariant
                                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                                                CircleShape,
                                            ),
                                    )
                                },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            SectionHeader("底栏")
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                bottomBarLabels.forEach { (route, label) ->
                    val visible = BottomBarState.isVisible(route)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CnbIconTile(
                            icon = bottomBarIcons[route] ?: Icons.Filled.Home,
                            size = 30.dp,
                        )
                        Text(
                            label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = visible,
                            onCheckedChange = { checked -> BottomBarState.setVisible(context, route, checked) },
                        )
                    }
                }
            }

            Text(
                "莫奈取色会跟随壁纸主色；非莫奈模式下仅替换强调色",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
}
