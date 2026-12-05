package com.zenithmobile.app.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zenithmobile.app.Prefs

/**
 * 主题选择的 Compose 可观察状态。
 *
 * ★ 为什么不能直接读 Prefs.themeMode：
 *   Prefs.themeMode 只是 SharedPreferences 外面包了一层普通 getter，
 *   读写都不经过 Compose 的快照系统。ZenithTheme 在启动时读一次就定下了
 *   colorScheme，之后用户在外面改了 Prefs，没有任何东西会触发它重组 ——
 *   表现就是「切深色不生效，必须重启 App」。
 *
 *   （原来的写法就是 `when (Prefs.themeMode)`，等于把主题钉死在第一帧。
 *    下面 AppearanceScreen 里的单选按钮能及时变色，是因为它自己
 *    `remember { mutableStateOf(...) }` 存了份本地 state，只重绘了那一页，
 *    整个 MaterialTheme 并没有换 —— 于是出现「按钮选了深色、界面还是白的」。）
 *
 *   这里用 mutableStateOf 存一份：在组合里读它，切模式时整棵树会重组，
 *   MaterialTheme 换成新的 colorScheme，全 App 立刻热切换，不用重启。
 *
 * ★ 初始值必须从 Prefs 同步一次（App.onCreate 里调 [sync]），
 *   否则进程刚起来时会先按默认 "system" 渲染一帧。
 */
object ThemeState {

    /** system（跟随系统）| light | dark */
    var mode by mutableStateOf("system")
        private set

    /** 减少动效：关掉主页光斑飘动 / 进场动画 */
    var reduceMotion by mutableStateOf(false)
        private set

    /** 从 Prefs 载入。必须在首个 Activity/Compose 起来之前调用。 */
    fun sync() {
        mode = Prefs.themeMode
        reduceMotion = Prefs.reduceMotion
    }

    /** 切主题：同时落盘 + 通知组合，界面立刻重绘 */
    fun changeMode(v: String) {
        if (mode == v) return
        mode = v
        Prefs.themeMode = v
    }

    fun changeReduceMotion(v: Boolean) {
        if (reduceMotion == v) return
        reduceMotion = v
        Prefs.reduceMotion = v
    }
}
