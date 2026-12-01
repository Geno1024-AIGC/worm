package com.geno1024.ai.worm.android.ui

import com.geno1024.ai.worm.android.site.Source
import com.geno1024.ai.worm.core.CrawlStamp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HistoryEntriesTest {
    private fun sourceOf(crawlerId: String): Source? = when (crawlerId) {
        "qzone", "qzone.shuoshuo" -> Source.QZONE
        "qzone/album", "qzone.album" -> Source.QZONE_ALBUM
        "zhihu.user" -> Source.ZHIHU
        "weibo.user" -> Source.WEIBO
        "facebook.user" -> Source.FACEBOOK
        else -> null
    }

    @Test
    fun `history folds renamed crawler ids and keeps the newest stamp`() {
        val entries = historyEntries(
            listOf(
                CrawlStamp("qzone.shuoshuo", "12345", lastSuccessAt = 100),
                CrawlStamp("qzone", "12345", lastSuccessAt = 300),
                CrawlStamp("weibo.user", "weibo1", lastSuccessAt = 200),
            ),
            ::sourceOf,
        )

        assertEquals(
            listOf(Source.QZONE to "12345", Source.WEIBO to "weibo1"),
            entries.map { it.source to it.subject },
        )
        assertEquals(300, entries.first().lastSuccessAt)
        assertEquals(2, entries.size)
    }

    @Test
    fun `history drops unknown crawlers and blank subjects`() {
        val entries = historyEntries(
            listOf(
                CrawlStamp("unknown.crawler", "x", lastSuccessAt = 100),
                CrawlStamp("qzone", "  ", lastSuccessAt = 200),
            ),
            ::sourceOf,
        )

        assertEquals(emptyList<HistoryEntry>(), entries)
    }
}
