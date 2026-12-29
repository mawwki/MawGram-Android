package com.exteragram.messenger.maw

import java.io.IOException
import java.nio.file.Files

fun main() {
    val folder = Files.createTempDirectory("mw-video-check").toFile()
    try {
        val uid = 8_111_000_000L
        val dialog = -2_111_000_000L
        check(MawChatVideoProfiles.key(0, dialog) == null)
        check(MawChatVideoProfiles.key(uid, 0L) == null)
        val first = MawChatVideoProfiles(folder, MawChatVideoProfiles.key(uid, dialog)!!)
        val second = MawChatVideoProfiles(folder, MawChatVideoProfiles.key(uid + 1, dialog)!!)
        val other = MawChatVideoProfiles(folder, MawChatVideoProfiles.key(uid, -dialog)!!)
        val file = first.importVideo("video".byteInputStream()) { it.readText() == "video" }
        check(first.resolve(file.name) { null } == file.absolutePath)
        check(second.resolve(file.name) { null } == null)
        check(other.ownedFile(file.name) == null)
        check(first.ownedFile("${first.key}_../escape.mp4") == null)
        check(first.ownedFile("/outside/clip.mp4") == null)
        check(first.resolve(null) { "not called" } == null)
        check(first.resolve("-1") { "not called" } == null)
        check(first.resolve("2") { if (it == 2) "cache.mp4" else null } == "cache.mp4")
        check(first.resolve("2") { null } == null)
        for (data in listOf("", "invalid")) {
            val exception = runCatching { first.importVideo(data.byteInputStream()) { false } }.exceptionOrNull()
            check(exception is IOException)
            check(folder.listFiles()!!.single() == file)
        }
        val later = first.importVideo("new".byteInputStream()) { true }
        check(file != later && file.readText() == "video")
        first.ownedFile(file.name)!!.delete()
        check(first.resolve(file.name) { null } == null)
        check(later.exists())
    } finally {
        folder.deleteRecursively()
    }
    println("MawChatVideoProfiles checks passed")
}
