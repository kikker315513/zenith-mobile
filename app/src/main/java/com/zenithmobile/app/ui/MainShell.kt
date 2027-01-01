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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.remember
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
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.animation.core.animateFloatAsState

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

    // 主页可见性控制：非主页或切换动画期间，ticker 不写 ui → 零重组干扰，切换恒定流畅
    androidx.compose.runtime.LaunchedEffect(selectedTab, subRoute) {
        // 动画规格是 spring，约 300ms 收敛；延迟 400ms 后恢复写入
        kotlinx.coroutines.delay(400)
        vm.endSwitch(selectedTab == MainTab.Home && subRoute == null)
    }

    // ★ 收起键盘不等于输入框失去焦点。4 个 Tab 常驻在组合树里，日志页的输入框就算
    //   滑出屏幕也还占着焦点，一切回来（或从别的 App 回来）系统又把键盘弹出来。
    //   所以两种情况都主动放开焦点：换页面时、键盘被收起时。对所有页面的输入框都生效。
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    androidx.compose.runtime.LaunchedEffect(selectedTab, subRoute) {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    val ime = androidx.compose.foundation.layout.WindowInsets.ime
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.LaunchedEffect(ime, density) {
        var wasOpen = false
        androidx.compose.runtime.snapshotFlow { ime.getBottom(density) > 0 }.collectLatest { open ->
            if (open) {
                wasOpen = true
            } else if (wasOpen) {
                // 在两个输入框之间切换时，有的输入法会先收一下再弹，稍等确认是真的收了
                kotlinx.coroutines.delay(200)
                wasOpen = false
                focus.clearFocus()
            }
        }
    }

    val saveableStateHolder = rememberSaveableStateHolder()

    // 云析：motionScheme 是 @Composable 属性，先取好再捕获进 transition lambda
    val motionScheme = MaterialTheme.motionScheme
    val tabSlideSpec: FiniteAnimationSpec<IntOffset> = motionScheme.defaultSpatialSpec()
    // 同一个空间弹簧，但作用在 Float（位移倍数）上
    val tabShiftSpec: FiniteAnimationSpec<Float> = motionScheme.defaultSpatialSpec()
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
        // consumeWindowInsets：告诉子页的 Scaffold 这些边距已经让过了，不要再让一次；
        // imePadding：全面屏模式下系统不会替我们避开键盘，不加的话输入框会被盖住
        Box(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .consumeWindowInsets(inner)
                .imePadding()
        ) {
            // ---- 主 Tab 内容：常驻组合，只切换可见性 ----
            //
            // ★ 为什么不用 AnimatedContent：
            //   AnimatedContent 在过渡结束后会把旧页面的组合树 dispose 掉。
            //   于是「切走 → 等几秒 → 切回来」必须从零重建整个页面
            //   （设置页 20 个表单字段，重建一次就是一次可见的卡顿）。
            //   Fragment/ViewPager 之所以顺滑，就是因为页面常驻内存。
            //
            //   这里改成：访问过的 Tab 全部保留在组合树里，
            //   切换只改 graphicsLayer 的 alpha 和 translationX —— 零组合开销。
            // ★ 4 个 Tab 全部「开局就组合好并常驻」—— 等价于 ViewPager 的
            //   offscreenPageLimit = 全部。之后任何一次切换都只是改 alpha /
            //   translationX，不会再有「第一次进某个 Tab 要现场组合」的卡顿。
            //   代价：冷启动时一次性组合 4 个页面（本来也躲不掉，只是提前了）。
            // ★ 必须自己铺底色：页面平移时两侧会露出父容器的缝，
            //   不铺的话透到 Activity 的 window background（还是旧主题的颜色），
            //   切换瞬间就是一半新色、一半旧色的「半黑半白」。
            Box(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                MainTab.entries.forEach { tab ->
                    val visible = tab == selectedTab
                    // ★ 云析 / ViewPager 同款：4 个 Tab 按顺序排在一条横轨上，
                    //   当前页在 0，左边的页整体停在 -1 屏，右边的页停在 +1 屏。
                    //   切换 = 整条轨道平移一格，只看得到位移，不存在两页叠在一起。
                    //
                    //   之前那版用 alpha 交叉淡入 + 1/4 位移，两页同时半透明地
                    //   叠在屏幕上，看着就是「分裂」；这里彻底去掉透明度混合。
                    val targetShift = when {
                        visible -> 0f
                        tab.ordinal < selectedTab.ordinal -> -1f
                        else -> 1f
                    }
                    val shift by animateFloatAsState(
                        targetShift,
                        tabShiftSpec,
                        label = "tabShift${tab.name}"
                    )

                    Box(
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (visible) 1f else 0f)
                            .background(MaterialTheme.colorScheme.background)
                            .graphicsLayer {
                                // 整屏位移，不做淡入淡出
                                translationX = shift * size.width
                            }
                            // 不可见的页面必须拦掉触摸，否则会误触到下面那层
                            .then(if (visible) Modifier else Modifier.consumeAllTouches())
                    ) {
                        saveableStateHolder.SaveableStateProvider(tab) {
                            when (tab) {
                                MainTab.Home -> HomeScreen(vm, onNavigate = { goRoute(it) })
                                MainTab.Console -> ConsoleScreen(vm)
                                MainTab.Plugins -> PluginsScreen(vm, onOpenBotCtl = { subRoute = "botctl" })
                                MainTab.Settings -> SettingsScreen(vm, onOpenSub = { goRoute(it) })
                            }
                        }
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
            // ★ 必须带 web/ 前缀：静态文件在 assets/web/ 下，
            //   而 AssetsPathHandler 映射的是 assets 根目录。
            //   写成 "index.html" 会请求 /assets/index.html → 404 → WebView 报 ERR_INVALID_RESPONSE。
            assetPath = "web/index.html#/settings/about",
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
    // ★ 换回稳定的 NavigationBar（原来是 M3 Expressive 的 ShortNavigationBar，alpha18）。
    //   ShortNavigationBarItem 的选中动画走 LookaheadScope + 图标形变 + 弹簧指示器，
    //   4 个 item 各跑一套，在低端机/切页时明显掉帧；标准 NavigationBar 的
    //   指示器动画是简单淡入淡出+缩放，开销小一个量级。
    //   视觉上高度仍保持 80dp，与原来一致。
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        modifier = Modifier.heightIn(min = 80.dp)
    ) {
        MainTab.entries.forEach { tab ->
            val selected = currentTab == tab
            val iconVec = if (selected) tab.selectedIcon else tab.unselectedIcon
            NavigationBarItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                icon = { Icon(imageVector = iconVec, contentDescription = tab.label) },
                label = { Text(tab.label) },
                alwaysShowLabel = true
            )
        }
    }
}

/** 拦截所有触摸事件，让不可见的常驻页面不接收输入 */
private fun Modifier.consumeAllTouches(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        }
    }
}
