package com.example.arkmobile.pack

import java.io.File
import java.security.MessageDigest

internal object FileDigest {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val bytes = digest.digest()
        val text = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xff
            text[index * 2] = hex[value ushr 4]
            text[index * 2 + 1] = hex[value and 0x0f]
        }
        return String(text)
    }

    fun matches(file: File, sha256: String, bytes: Long): Boolean {
        if (!file.isFile || bytes < 0L || file.length() != bytes) return false
        return sha256(file).equals(sha256, ignoreCase = true)
    }
}
