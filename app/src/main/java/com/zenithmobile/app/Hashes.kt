package com.zenithmobile.app

import java.io.File
import java.security.MessageDigest

/** 文件 / 字节的 SHA-256（统一小写十六进制） */
object Hashes {

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    fun sha256(bytes: ByteArray): String =
        hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun hex(d: ByteArray): String = d.joinToString("") { "%02x".format(it) }
}
