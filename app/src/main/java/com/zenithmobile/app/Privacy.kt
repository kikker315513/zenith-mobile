package com.zenithmobile.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 坐标隐藏开关（全 App 一份，不分账号）。
 *
 * ★ 只在「显示 / 导出 / 推送」时打码，存下来的日志和日记仍是原文：
 *   这样随时关掉开关，之前的内容还能看回来。
 */
object Privacy {

    private var hidden by mutableStateOf<Boolean?>(null)

    /** Compose 里直接读，切一下所有页面立即刷新 */
    val hideCoords: Boolean get() = hidden ?: Prefs.hideCoords

    fun changeHideCoords(v: Boolean) {
        Prefs.hideCoords = v
        hidden = v
    }

    /** 开关打开时打码，否则原样返回 */
    fun text(s: String): String = if (hideCoords) CoordMask.mask(s) else s
}

/** 纯文本处理，不依赖 Android */
object CoordMask {

    private const val N = """-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?"""

    /** [12, 64, -300]、[12, -300]：status / 寻路 / 路径点 / VisualRange 都是这种 */
    private val bracket = Regex("""\[\s*$N\s*,\s*$N(?:\s*,\s*$N)?\s*]""")

    /** 12 / 64 / -300：App 自己的写法。日期是 2027/01/01，没有空格，不会误伤 */
    private val slash = Regex("""(?<![\d.])$N / $N / $N(?![\d.])""")

    /** x=12, y: 64, Z = -300（寻路目标） */
    private val named = Regex("""(?<![A-Za-z0-9_])([xyzXYZ]\s*[=:]\s*)$N""")

    /** pos: 12.0 64.0 -300.0 / expected: … */
    private val spaced = Regex("""(?i)\b((?:pos|position|expected|coords?|坐标)\s*[:：]?\s*)$N[ ,]+$N(?:[ ,]+$N)?""")

    /** Offset for xxx: 1000, -2000 */
    private val offset = Regex("""(?i)(\boffset\b[^:\n]*:\s*)$N\s*,\s*$N""")

    /** 自己敲的命令：pathfinder goto 100 64 200 */
    private val command = Regex("""(?i)\b((?:goto|elytra|near|break|place|clearArea|click (?:left|right)|waypoints add \S+(?: \S+)?)\s+)$N(?:\s+$N){1,5}""")

    fun mask(s: String): String {
        if (s.none { it.isDigit() }) return s
        var o = bracket.replace(s, "[已隐藏]")
        o = slash.replace(o, "已隐藏")
        o = offset.replace(o) { it.groupValues[1] + "已隐藏" }
        o = command.replace(o) { it.groupValues[1] + "已隐藏" }
        o = spaced.replace(o) { it.groupValues[1] + "已隐藏" }
        o = named.replace(o) { it.groupValues[1] + "***" }
        return o
    }
}
