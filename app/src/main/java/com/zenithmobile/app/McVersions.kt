package com.zenithmobile.app

/**
 * MC 版本 -> 协议号（ViaVersion 使用的 protocolVersion）。
 * 数据来源：minecraft-data / ViaVersion ProtocolVersion 注册表（已核到 26.3）。
 * 一个协议号通常对应一个小版本组，例如 1.21.7 与 1.21.8 都是 772。
 */
object McVersions {

    const val DEFAULT = "1.21.4"

    data class Entry(val name: String, val protocol: Int)

    /** 从新到旧排列，界面顺序就是这个 */
    val LIST: List<Entry> = listOf(
        Entry("26.3", 777),
        Entry("26.2", 776),
        Entry("26.1.2", 775),
        Entry("26.1.1", 775),
        Entry("26.1", 775),
        Entry("1.21.11", 774),
        Entry("1.21.10", 773),
        Entry("1.21.9", 773),
        Entry("1.21.8", 772),
        Entry("1.21.7", 772),
        Entry("1.21.6", 771),
        Entry("1.21.5", 770),
        Entry(DEFAULT, 769),
        Entry("1.21.3", 768),
        Entry("1.21.2", 768),
        Entry("1.21.1", 767),
        Entry("1.21", 767),
        Entry("1.20.6", 766),
        Entry("1.20.5", 766),
        Entry("1.20.4", 765),
        Entry("1.20.3", 765),
        Entry("1.20.2", 764),
        Entry("1.20.1", 763),
        Entry("1.20", 763),
        Entry("1.19.4", 762),
        Entry("1.19.3", 761),
        Entry("1.19.2", 760),
        Entry("1.19.1", 760),
        Entry("1.19", 759),
        Entry("1.18.2", 758),
        Entry("1.18.1", 757),
        Entry("1.18", 757),
        Entry("1.17.1", 756),
        Entry("1.17", 755),
        Entry("1.16.5", 754),
        Entry("1.16.4", 754),
        Entry("1.16.3", 753),
        Entry("1.16.2", 751),
        Entry("1.16.1", 736),
        Entry("1.16", 736),
        Entry("1.15.2", 578),
        Entry("1.14.4", 498),
        Entry("1.13.2", 404),
        Entry("1.12.2", 340),
        Entry("1.8.9", 47)
    )

    /** 真正的版本名（写进配置、存进 Prefs 的都是这个） */
    val NAMES: List<String> = LIST.map { it.name }

    /** 下拉框里显示的文字（原生版本多一个标记，避免误选） */
    val DISPLAY: List<String> = LIST.map {
        if (it.name == DEFAULT) "${it.name}（原生 · 最稳）" else it.name
    }

    /** 版本名 -> 列表下标；兼容老配置里带后缀的写法 */
    fun indexOf(name: String): Int {
        val exact = NAMES.indexOf(name)
        if (exact >= 0) return exact
        val loose = NAMES.indexOfFirst { name.startsWith(it) }
        return if (loose >= 0) loose else NAMES.indexOf(DEFAULT)
    }

    fun nameAt(position: Int): String = NAMES.getOrElse(position) { DEFAULT }

    fun protocolOf(name: String): Int? =
        LIST.firstOrNull { name == it.name }?.protocol
            ?: LIST.firstOrNull { name.startsWith(it.name) }?.protocol
            ?: name.filter { it.isDigit() }.toIntOrNull()?.takeIf { name.all { c -> c.isDigit() } }

    /** 这个版本是不是代理构建的原生版本（不需要 ViaVersion 改写协议） */
    fun isNative(name: String): Boolean = name == DEFAULT || name.startsWith("$DEFAULT ")

    /** 选了这个版本之后，是否需要提示用户"已自动重设 viaversion" */
    fun needsViaOverrides(name: String): Boolean = !isNative(name)

    /** 各 MC 版本对应的官方构建通道（GitHub release 后缀） */
    val CHANNELS: List<String> = listOf("java.1.21.4", "java.26.3.0")

    /** 26.x 服务器建议换成 26.3 的构建，原生就懂新协议 */
    fun suggestChannel(name: String): String =
        if (name.startsWith("26.")) "java.26.3.0" else "java.1.21.4"
}
