package com.zenithmobile.app

/**
 * 「当前在处理哪个账号」的线程作用域。
 *
 * 多开之后，同一个进程里会同时操作多个账号的配置和目录，
 * 谁也不能假定全局那个 `Accounts.activeId` 就是自己。
 * 约定：
 *  - UI 线程上不套作用域，读到的就是正在查看的账号（activeId）；
 *  - 每个代理实例自己的线程（输出泵、采样、自动登录）进来先 `with(id)`，
 *    里面所有 `Prefs.xxx` 和 `ConfigRepo.dir()` 自动落到那个账号。
 *
 * 用 ThreadLocal 而不是全局变量，是因为几个实例的线程是并行的，
 * 全局变量会被互相踩。
 */
object Scope {

    private val tl = ThreadLocal<String>()

    fun current(): String = tl.get() ?: Accounts.activeId

    fun <T> with(id: String, block: () -> T): T {
        val old = tl.get()
        tl.set(id)
        try {
            return block()
        } finally {
            if (old == null) tl.remove() else tl.set(old)
        }
    }
}
