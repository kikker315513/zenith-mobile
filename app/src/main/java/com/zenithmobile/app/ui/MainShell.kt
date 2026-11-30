package com.zenithmobile.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zenithmobile.app.ui.navigation.MainTab
import com.zenithmobile.app.ui.screens.AppearanceScreen
import com.zenithmobile.app.ui.screens.AutoLoginScreen
import com.zenithmobile.app.ui.screens.ConsoleScreen
import com.zenithmobile.app.ui.screens.EventsScreen
import com.zenithmobile.app.ui.screens.HomeScreen
import com.zenithmobile.app.ui.screens.NotifyScreen
import com.zenithmobile.app.ui.screens.PluginsScreen
import com.zenithmobile.app.ui.screens.PublicScreen
import com.zenithmobile.app.ui.screens.SettingsScreen
import com.zenithmobile.app.ui.web.WebContentPage

/**
 * 主壳子：单 Activity + 4 Tab —— 完全照云析 MainScreen 架构。
 *
 * ★ 关键（这才是"流畅"的根因）：
 *  - 不用 NavHost。主 Tab 就是 currentTab state + AnimatedContent，点击即 state 变化，零导航图开销；
 *  - SaveableStateHolder 保存每个 Tab 状态，切回来不重建、不白屏；
 *  - 子页是 subRoute overlay state，不压导航栈；
 *  - 动画走 MaterialTheme.motionScheme 的 spatial/effects 弹簧，横向 1/4 位移。
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun MainShell(
    vm: MainViewModel = viewModel()
) {
    var subRoute by rememberSaveable { mutableStateOf<String?>(null) }

    // ★ 导航栏的「按下反馈」和「页面内容切换」拆开。
    //
    //   之前点击导航栏 → currentTab 立刻变 → 同一帧里 AnimatedContent 要
    //   组合新页面的全部内容（设置页 20 个表单字段 / 日志页 1500 行 LazyColumn），
    //   而 M3 Expressive 的 ShortNavigationBarItem 选中动画要排在这次组合之后，
    //   于是图标半天不动 —— 体感就是「导航栏很卡」。
    //
    //   现在：selectedTab 立刻变 → 图标/指示器动画马上开始；
    //   页面内容延后一帧再切 → 动画帧不用跟重组合抢时间。
    //
    //   用 rememberSaveable：旋转屏幕后要回到原来的 Tab。
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Home) }
    var contentTab by rememberSaveable { mutableStateOf(MainTab.Home) }

    // 页面内容延后一帧切换：让导航栏的选中动画先跑起来
    androidx.compose.runtime.LaunchedEffect(selectedTab) {
        if (contentTab != selectedTab) {
            // 下一帧再切内容。16ms 足够让导航栏把选中态画出来。
            kotlinx.coroutines.delay(16)
            contentTab = selectedTab
        }
    }

    // 主页可见性控制：非主页或切换动画期间，ticker 不写 ui → 零重组干扰，切换恒定流畅
    androidx.compose.runtime.LaunchedEffect(selectedTab, subRoute) {
        // 动画规格是 spring，约 300ms 收敛；延迟 400ms 后恢复写入
        kotlinx.coroutines.delay(400)
        vm.endSwitch(selectedTab == MainTab.Home && subRoute == null)
    }

    val saveableStateHolder = rememberSaveableStateHolder()

    // 云析：motionScheme 是 @Composable 属性，先取好再捕获进 transition lambda
    val motionScheme = MaterialTheme.motionScheme
    val tabSlideSpec: FiniteAnimationSpec<IntOffset> = motionScheme.defaultSpatialSpec()
    val tabFadeSpec: FiniteAnimationSpec<Float> = motionScheme.defaultEffectsSpec()
    // 系统返回键：子页优先退出
    BackHandler(enabled = subRoute != null) { subRoute = null }

    fun goRoute(route: String) {
        val tab = MainTab.entries.firstOrNull { it.name.equals(route, ignoreCase = true) }
        // ★ 只有真的会发生切换才冻结写入。
        //   冻结的恢复依赖 LaunchedEffect(selectedTab, subRoute) 重启，
        //   如果目标跟当前一样，effect 不会重启，switching 就卡在 true，
        //   ticker 从此不再写 ui（界面看着不动了）。
        val willChange = if (tab != null) (tab != selectedTab || subRoute != null) else (route != subRoute)
        if (!willChange) return

        vm.beginSwitch()
        if (tab != null) {
            subRoute = null
            selectedTab = tab
        } else {
            subRoute = route
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (subRoute == null) {
                MainBottomBar(currentTab = selectedTab, onTabSelected = { target ->
                    // 离开「设置」且表单有未保存改动 → 先问要不要保存
                    if (selectedTab == MainTab.Settings && target != MainTab.Settings && vm.settingsDirty) {
                        vm.dialog = UiDialog(
                            title = "设置有未保存的改动",
                            body = "你在「设置」里改了内容，还没点底部的「保存并应用」。\n\n要先保存再切换吗？",
                            positive = "保存并切换" to {
                                // 校验不过时 save() 会 toast 原因，这里就不切走
                                if (vm.saveSettingsNow()) {
                                    vm.beginSwitch()
                                    selectedTab = target
                                }
                            },
                            neutral = "不保存" to {
                                vm.settingsDirty = false
                                vm.beginSwitch()
                                selectedTab = target
                            },
                            negative = "取消" to null
                        )
                    } else {
                        // ★ 点当前已选中的 Tab：不切任何东西，也别冻结。
                        //   原来这里无条件 beginSwitch()，而恢复写入的
                        //   LaunchedEffect(selectedTab, subRoute) 只在 Tab 变化时
                        //   才会重启 —— 于是点一下当前 Tab，switching 就永远停在
                        //   true，ticker 从此不再写 ui，主页数据再也不刷新。
                        //   （表现：点一下当前图标，界面就不动了。）
                        if (target != selectedTab) {
                            vm.beginSwitch()   // 立刻冻结 ui 写入，切换全程零重组
                            selectedTab = target
                        }
                    }
                })
            }
        }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            // ---- 主 Tab 内容：AnimatedContent，方向按 Tab 顺序 ----
            AnimatedContent(
                targetState = contentTab,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    // ★ SizeTransform(clip = false)：不要做尺寸动画。
                    //   AnimatedContent 默认会在过渡期间同时测量新旧两个内容的尺寸
                    //   并做插值 —— 切到设置页（20 个表单字段 + FlowRow）时，
                    //   这一轮额外测量/布局的开销能顶掉整个动画。
                    //   页面本来就是满屏的，尺寸本来就不变，动画它纯属浪费。
                    val slide = if (forward) {
                        (fadeIn(tabFadeSpec) + slideInHorizontally(tabSlideSpec) { it / 4 })
                            .togetherWith(fadeOut(tabFadeSpec) + slideOutHorizontally(tabSlideSpec) { -it / 4 })
                    } else {
                        (fadeIn(tabFadeSpec) + slideInHorizontally(tabSlideSpec) { -it / 4 })
                            .togetherWith(fadeOut(tabFadeSpec) + slideOutHorizontally(tabSlideSpec) { it / 4 })
                    }
                    slide.using(SizeTransform(clip = false))
                },
                label = "mainTab"
            ) { tab ->
                saveableStateHolder.SaveableStateProvider(tab) {
                    when (tab) {
                        MainTab.Home -> HomeScreen(vm, onNavigate = { goRoute(it) })
                        MainTab.Console -> ConsoleScreen(vm)
                        MainTab.Plugins -> PluginsScreen(vm, onOpenBotCtl = { subRoute = "botctl" })
                        MainTab.Settings -> SettingsScreen(vm, onOpenSub = { goRoute(it) })
                    }
                }
            }

            // ---- 子页 overlay：全屏横向出入 ----
            //
            // ★ 这里不能用 `if (subRoute != null)` 包起来：
            //   那样退出会把整块直接移除，退出的滑出动画就没了（页面会「啪」地消失）。
            //   保留 AnimatedContent 常驻，退出动画才有意义。
            //   顺带去掉尺寸动画（子页是全屏的，尺寸本来就不变）。
            AnimatedContent(
                targetState = subRoute,
                transitionSpec = {
                    if (targetState != null) {
                        (fadeIn(tabFadeSpec) + slideInHorizontally(tabSlideSpec) { it })
                            .togetherWith(fadeOut(tabFadeSpec))
                            .using(SizeTransform(clip = false))
                    } else {
                        fadeIn(tabFadeSpec)
                            .togetherWith(fadeOut(tabFadeSpec) + slideOutHorizontally(tabSlideSpec) { it })
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "subPage"
            ) { route ->
                if (route != null) {
                    SubScreen(route = route, vm = vm, onBack = { subRoute = null })
                }
            }
        }
    }
}

/**
 * 子页路由分发。
 *
 * ★ 页面归属按「有没有真实功能」分，不按「看起来像不像网页」分：
 *
 *   走 WebView（纯文档，长文本排版是网页强项）：
 *     - about —— 使用说明、版本表、常见问题
 *
 *   留 Compose（有真实读写逻辑，搬过去等于重写业务）：
 *     - notify     —— 推送渠道配置、测试发送、OneBot 局域网扫描、Termux 安装
 *     - events     —— 日记的增删查、通知开关、半径选择
 *     - appearance —— 主题模式与动效开关（要触发 App.applyTheme 重绘）
 *     - autologin  —— 自动登录指令编辑
 *     - public     —— 公网接入说明
 */
@Composable
private fun SubScreen(route: String, vm: MainViewModel, onBack: () -> Unit) {
    when (route) {
        "about" -> WebContentPage(
            title = "关于 / 使用说明",
            assetPath = "index.html#/settings/about",
            vm = vm,
            onBack = onBack
        )

        "autologin" -> AutoLoginScreen(vm, onBack)
        "notify" -> NotifyScreen(vm, onBack)
        "events" -> EventsScreen(vm, onBack)
        "appearance" -> AppearanceScreen(vm, onBack)
        "public" -> PublicScreen(onBack)
        "botctl" -> com.zenithmobile.app.botctl.BotCtlScreen(onBack = onBack)
    }
}

/**
 * 底部导航条（云析 MainBottomBar 原样）：
 * ShortNavigationBar 官方高度 64dp，产品要求 80dp，外面套同色 Box 居中。
 *
 * ★ 性能：
 *   1) 图标在 lambda 里按 `currentTab == tab` 挑，会让 **4 个 item 全部重组**
 *      —— 而实际只有「刚选中的」和「刚取消的」两个需要变。
 *      改成把选中的图标算好再传进去（ImageVector 是稳定参数，值相同就不重组）。
 *   2) M3 Expressive 的 ShortNavigationBarItem 自带 LookaheadScope 动画，
 *      4 个 item 各跑一套 —— 所以别让没变化的 item 白白重组一遍。
 */
@Composable
private fun MainBottomBar(currentTab: MainTab, onTabSelected: (MainTab) -> Unit) {
    val barColor = ShortNavigationBarDefaults.containerColor
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 80.dp)
            .background(barColor),
        contentAlignment = Alignment.Center
    ) {
        ShortNavigationBar(containerColor = barColor) {
            MainTab.entries.forEach { tab ->
                val selected = currentTab == tab
                // ★ 提前算好：selectedIcon / unselectedIcon 都是稳定的 ImageVector，
                //   没变化的 item 参数相同 → Compose 直接跳过重组。
                //   原来写在 icon lambda 里，currentTab 一变，4 个 item 全被拖下水。
                val iconVec = if (selected) tab.selectedIcon else tab.unselectedIcon
                ShortNavigationBarItem(
                    selected = selected,
                    onClick = { onTabSelected(tab) },
                    icon = {
                        Icon(
                            imageVector = iconVec,
                            contentDescription = tab.label
                        )
                    },
                    label = { Text(tab.label) }
                )
            }
        }
    }
}
