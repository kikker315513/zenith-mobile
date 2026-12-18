package com.zenithmobile.app

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** 进程输出环形缓冲 + 监听器，UI 与 Service 解耦 */
object LogBus {

    /**
     * 800 行 ≈ 每行 120 字符，常驻不到 100 KB。
     * 原来 1500 行在长跑（挂一天）时只是白占内存 —— 界面一次也看不到那么多，
     * 真要看历史用「导出日志」。
     */
    private const val MAX = 800
    private val buffer = ArrayDeque<String>()
    private val listeners = mutableListOf<(String) -> Unit>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    @Synchronized
    fun append(line: String, accountId: String = Scope.current()) {
        val t = fmt.format(Date())
        // 多开时每条前面带账号名，单账号不加（保持原来的观感）
        val item = "[$t] " + Accounts.tagOf(accountId) + line
        buffer.addLast(item)
        while (buffer.size > MAX) buffer.removeFirst()
        listeners.toList().forEach { runCatching { it(item) } }
    }

    @Synchronized
    fun snapshot(): List<String> = buffer.toList()

    /**
     * 找出最后一条匹配 [re] 的行，不复制整个缓冲。
     *
     * ★ 为什么不要用 snapshot().lastOrNull { ... }：
     *   snapshot() 会把 1500 行全部复制成新 List，而主页每 2.5 秒就要查一次
     *   「排队位置」，代理日志一多就是每秒几千次字符串复制，纯浪费。
     *
     * ★ 用 descendingIterator 而不是索引倒序：
     *   ArrayDeque 不是随机访问结构，get(i) 是 O(i)，
     *   索引倒序遍历会变成 O(n²)；迭代器每步 O(1)。
     */
    @Synchronized
    fun lastMatch(re: Regex): String? {
        val it = buffer.descendingIterator()
        while (it.hasNext()) {
            val line = it.next()
            if (re.containsMatchIn(line)) return line
        }
        return null
    }

    @Synchronized
    fun clear() = buffer.clear()

    @Synchronized
    fun addListener(l: (String) -> Unit) {
        listeners.add(l)
    }

    @Synchronized
    fun removeListener(l: (String) -> Unit) {
        listeners.remove(l)
    }
}
