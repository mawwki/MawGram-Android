package com.exteragram.messenger.plugins

import java.io.File
import java.security.MessageDigest

fun main() {
    val file = File.createTempFile("maw-review-", ".plugin")
    fun checkSource(content: ByteArray, hash: String? = null): String? {
        file.writeBytes(content)
        val digest = hash ?: MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        return MawPluginReview.source(file, digest)
    }
    try {
        val sample = "# пример\nprint(2 + 2)".toByteArray()
        check(checkSource(sample) == sample.decodeToString())
        check(checkSource(sample, "0".repeat(64)) == null)
        check(checkSource("".toByteArray()) == null)
        check(checkSource("   ".toByteArray()) == null)
        check(checkSource(byteArrayOf(0x41, 0x00, 0x42)) == null)
        check(checkSource(byteArrayOf(0x41, 0xc0.toByte(), 0x80.toByte())) == null)
        check(checkSource(ByteArray(7201) { 65 }) == null)
        check(checkSource(ByteArray(7200) { 65 })?.length == 7200)
        check(checkSource("PK\u0003\u0004archive".toByteArray()) == null)
        check(checkSource("a\u202eb".toByteArray()) == null)
        println("Plugin review: 10 local file checks passed")
    } finally {
        file.delete()
    }
}
