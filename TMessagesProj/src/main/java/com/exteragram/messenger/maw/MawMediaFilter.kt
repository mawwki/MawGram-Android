package com.exteragram.messenger.maw

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_media_filter.h.
 * Preserves the Photo / Video media filter type when opening media from a profile tab.
 */
object MawMediaFilter {

    const val FILTER_NONE = -1
    const val FILTER_PHOTOS = 0
    const val FILTER_VIDEOS = 1

    @Volatile
    private var pendingType: Int = FILTER_NONE

    @JvmStatic
    fun setPendingSharedMediaType(type: Int) {
        pendingType = type
    }

    @JvmStatic
    fun takePendingSharedMediaType(): Int {
        val result = pendingType
        pendingType = FILTER_NONE
        return result
    }

    @JvmStatic
    fun peekPendingSharedMediaType(): Int = pendingType
}
