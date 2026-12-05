package com.zenithmobile.app

/**
 * 往游戏里发东西（聊天或指令）。
 *
 * 走的是代理自带的 `sendMessage <文本>` 终端命令：它内部会把文本包成
 * ServerboundChatPacket 发出去，以 `/` 开头的会被代理转成指令包，
 * 所以 /login、/register、/tpa 这些都能直接用，不需要在 App 里另外实现协议。
 *
 * 为什么不自己往 socket 里写包：代理的聊天签名（1.19.3+）在它自己的
 * OutgoingChatHandler 里处理，绕过去会被服务器以"签名无效"踢掉。
 */
object ServerChat {

    /** 发送一条；返回是否成功交给了代理 */
    fun send(text: String): Boolean {
        val msg = text.trim().replace('\n', ' ').replace('\r', ' ')
        if (msg.isEmpty()) return false
        if (!ProxyRunner.isAlive) {
            LogBus.append("[发送] 代理没在运行，发不出去")
            return false
        }
        // 单条上限按原版聊天 256 字符算，超了服务器会整条丢掉
        val body = if (msg.length > 256) msg.substring(0, 256) else msg
        val ok = ProxyRunner.command("sendMessage $body", quiet = true)
        LogBus.append(if (ok) "[发送] ${mask(body)}" else "[发送] 失败（终端没接上）")
        return ok
    }

    /** 日志里隐藏密码：/login xxx → /login **** */
    fun mask(s: String): String {
        val lower = s.lowercase()
        val secret = listOf("/login ", "/l ", "/register ", "/reg ", "/pass ", "/pw ")
        if (secret.any { lower.startsWith(it) }) {
            return s.substringBefore(' ') + " ****"
        }
        return s
    }
}
