package com.geno1024.ai.worm.android.ui

import com.geno1024.ai.worm.android.site.Source
import com.geno1024.ai.worm.core.CrawlStamp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MINUTE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun formatMinuteTime(epochSeconds: Long): String = MINUTE_TIME_FORMAT.format(
    LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.systemDefault()),
)

/** One target remembered in the crawl journal, shown in the history list. */
data class HistoryEntry(
    val source: Source,
    val subject: String,
    val lastSuccessAt: Long,
) {
    val key: String get() = "${source.name}\u0000$subject"
    val lastSuccessLabel: String get() = formatMinuteTime(lastSuccessAt)
}

/**
 * Pure aggregation of journal stamps into a deduped, newest-first history. Old
 * crawler ids (e.g. `qzone.shuoshuo`, `qzone.album`) map through [sourceOf] so the
 * same target is not shown twice after a rename.
 */
internal fun historyEntries(
    stamps: Collection<CrawlStamp>,
    sourceOf: (String) -> Source?,
): List<HistoryEntry> =
    stamps.mapNotNull { stamp ->
        val source = sourceOf(stamp.crawlerId) ?: return@mapNotNull null
        if (stamp.subject.isBlank()) return@mapNotNull null
        HistoryEntry(source, stamp.subject, stamp.lastSuccessAt)
    }
        .groupBy { it.key }
        .values
        .mapNotNull { group -> group.maxByOrNull { it.lastSuccessAt } }
        .sortedByDescending { it.lastSuccessAt }
