package com.zenithmobile.app.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 底部导航 4 个主 Tab：主页 / 日志 / 插件 / 设置。
 * 其余功能页（自动登录、通知、日记、外观、公网、关于）从设置页进。
 *
 * 结构照云析 MainTab：selectedIcon / unselectedIcon 两套，选中时切换。
 */
enum class MainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    Home("主页", Icons.Filled.Home, Icons.Outlined.Home),
    Console("日志", Icons.Filled.List, Icons.Outlined.List),
    Plugins("插件", Icons.Filled.Build, Icons.Outlined.Build),
    Settings("设置", Icons.Filled.Settings, Icons.Outlined.Settings)
}
