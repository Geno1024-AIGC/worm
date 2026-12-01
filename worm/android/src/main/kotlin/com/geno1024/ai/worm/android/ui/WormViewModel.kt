package com.geno1024.ai.worm.android.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geno1024.ai.worm.android.site.Site
import com.geno1024.ai.worm.android.site.SiteCookies
import com.geno1024.ai.worm.android.site.Source
import com.geno1024.ai.worm.android.storage.ManifestMediaSink
import com.geno1024.ai.worm.android.storage.SafMediaSink
import com.geno1024.ai.worm.android.storage.createMediaSink
import com.geno1024.ai.worm.core.CrawlJournal
import com.geno1024.ai.worm.core.CrawlListener
import com.geno1024.ai.worm.core.CrawlProgress
import com.geno1024.ai.worm.core.CrawlRequest
import com.geno1024.ai.worm.core.CrawlStamp
import com.geno1024.ai.worm.core.ALL_PAGES
import com.geno1024.ai.worm.core.CrawlSession
import com.geno1024.ai.worm.core.Crawler
import com.geno1024.ai.worm.core.DirectoryMediaSink
import com.geno1024.ai.worm.core.HttpPortal
import com.geno1024.ai.worm.core.JdkHttpPortal
import com.geno1024.ai.worm.core.MediaAsset
import com.geno1024.ai.worm.core.MediaSink
import com.geno1024.ai.worm.core.MediaTimeManifest
import com.geno1024.ai.worm.core.ResumeQueue
import com.geno1024.ai.worm.core.ResumeRunner
import com.geno1024.ai.worm.core.SEEN_ID_LIMIT
import com.geno1024.ai.worm.core.sinceOf
import com.geno1024.ai.worm.core.qzone.normalizeUin
import com.geno1024.ai.worm.core.qzone.requireQzoneAuth
import com.geno1024.ai.worm.qzone.album.AlbumCrawler
import com.geno1024.ai.worm.qzone.shuoshuo.ShuoshuoCrawler
import com.geno1024.ai.worm.zhihu.ZhihuCrawler
import com.geno1024.ai.worm.zhihu.normalizeZhihuSubject
import com.geno1024.ai.worm.weibo.WeiboCrawler
import com.geno1024.ai.worm.weibo.normalizeWeiboSubject
import com.geno1024.ai.worm.facebook.FacebookCrawler
import com.geno1024.ai.worm.facebook.normalizeFacebookSubject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections

data class UiState(
    val source: Source = Source.QZONE,
    val subject: String = "",
    val albumFilter: String = "",
    val qqCookies: Map<String, String> = emptyMap(),
    val zhihuCookies: Map<String, String> = emptyMap(),
    val weiboCookies: Map<String, String> = emptyMap(),
    val facebookCookies: Map<String, String> = emptyMap(),
    val storageLabel: String = "应用私有目录",
    val storageUri: String? = null,
    val running: Boolean = false,
    val progress: CrawlProgress? = null,
    val warnings: List<String> = emptyList(),
    val result: String? = null,
    val resume: String? = null,
    val error: String? = null,
    val lastRun: String? = null,
    val forceAll: Boolean = false,
    val upgradeZhihuImages: Boolean = false,
    val history: List<HistoryEntry> = emptyList(),
    val historySelection: Set<String> = emptySet(),
    val historyStatus: String? = null,
    /** URL of a JS/browser check the last run was stopped by; open it in a WebView. */
    val browserCheckUrl: String? = null,
    val browserCheckStatus: String? = null,
) {
    val cookies: Map<String, String>
        get() = when (source.site) {
            Site.QQ -> qqCookies
            Site.ZHIHU -> zhihuCookies
            Site.WEIBO -> weiboCookies
            Site.FACEBOOK -> facebookCookies
        }

    val loginReady: Boolean get() = SiteCookies.hasLogin(source.site, cookies)
}

class WormViewModel(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("worm", Context.MODE_PRIVATE)
    private val storedTreeUri = prefs.getString(KEY_STORAGE, null)
    private val _state = MutableStateFlow(UiState(storageUri = storedTreeUri))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val mediaTimes = MediaTimeManifest(File(app.filesDir, "worm/media-times.json"))
    private var sink: MediaSink = createMediaSink(app, storedTreeUri, mediaTimes)
    private val queue = ResumeQueue(File(app.filesDir, "worm/resume-queue.json"))
    private val journal = CrawlJournal(File(app.filesDir, "worm/crawl-journal.json"))

    init {
        refreshCookies()
        refreshLastRun()
        refreshHistory()
        resumePending()
    }

    /**
     * Replays an unfinished batch before accepting a new crawl. A missing login or an
     * unreadable SAF tree keeps the queue intact, so the next launch can try again;
     * nothing is discarded just because the app started before the user logged in.
     */
    private fun resumePending() {
        val pending = queue.load() ?: return
        if (pending.assets.isEmpty()) {
            queue.clear()
            return
        }
        _state.update { it.copy(running = true, progress = null, resume = null, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val warnings = Collections.synchronizedList(mutableListOf<String>())
            try {
                val source = sourceFor(pending.crawlerId)
                    ?: throw IllegalStateException("未知续传任务：${pending.crawlerId}")
                val session = sessionFor(_state.value.copy(source = source))
                val listener = object : CrawlListener {
                    override fun onProgress(progress: CrawlProgress) {
                        _state.update { it.copy(progress = progress) }
                    }
                    override fun onWarning(message: String) {
                        warnings.add(message)
                    }
                }
                val saved = ResumeRunner(
                    queue = queue,
                    http = httpPortal(),
                    session = session,
                    sink = sinkFor(pending.sink),
                    cacheDir = File(app.cacheDir, "downloads"),
                    listener = listener,
                    delayMs = 800L,
                ).drain()
                _state.update {
                    it.copy(
                        running = false,
                        progress = null,
                        resume = "续传完成：新下载 ${saved.count { item -> !item.existed }} 项",
                        warnings = warnings.toList(),
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        running = false,
                        progress = null,
                        resume = "待续传 ${pending.assets.size} 项：${e.message ?: e.javaClass.simpleName}",
                        warnings = warnings.toList(),
                    )
                }
            }
        }
    }

    fun refreshCookies() {
        // A check page may have written its cookie only for its own deep path, so read
        // that exact URL too (and only for the site it belongs to).
        val checkUrl = _state.value.browserCheckUrl
        fun extra(site: Site): List<String> =
            if (checkUrl != null && SiteCookies.matches(site, checkUrl)) listOf(checkUrl) else emptyList()
        _state.update {
            it.copy(
                qqCookies = SiteCookies.read(Site.QQ, extra(Site.QQ)),
                zhihuCookies = SiteCookies.read(Site.ZHIHU, extra(Site.ZHIHU)),
                weiboCookies = SiteCookies.read(Site.WEIBO, extra(Site.WEIBO)),
                facebookCookies = SiteCookies.read(Site.FACEBOOK, extra(Site.FACEBOOK)),
            )
        }
    }

    /** Drops only the current site's WebView cookies; a running crawl is left alone. */
    fun clearLogin(): Int {
        if (_state.value.running) return -1
        val removed = SiteCookies.clear(_state.value.source.site)
        refreshCookies()
        return removed
    }

    /** The journal key follows the crawler's own normalisation, not the user's spelling. */
    private fun journalSubject(source: Source, raw: String): String = when (source) {
        Source.QZONE, Source.QZONE_ALBUM -> normalizeUin(raw).takeIf { it != "0" } ?: ""
        Source.ZHIHU -> normalizeZhihuSubject(raw)
        Source.WEIBO -> normalizeWeiboSubject(raw)
        Source.FACEBOOK -> normalizeFacebookSubject(raw)
    }

    private fun refreshLastRun() {
        val current = _state.value
        val stamp = journal.lastSuccess(
            crawlerIdFor(current.source),
            journalSubject(current.source, current.subject),
        )
        _state.update {
            it.copy(lastRun = stamp?.let { s -> "上次成功抓取：${formatMinuteTime(s.lastSuccessAt)}" })
        }
    }

    /** Rebuilds the "抓取历史" list for the current source; old crawler ids are folded in. */
    private fun refreshHistory() {
        val source = _state.value.source
        val entries = historyEntries(journal.all().values, ::sourceFor)
            .filter { it.source == source }
        _state.update {
            val keys = entries.map { entry -> entry.key }.toSet()
            it.copy(
                history = entries,
                historySelection = it.historySelection.filter { key -> key in keys }.toSet(),
            )
        }
    }

    fun toggleHistory(key: String) = _state.update {
        it.copy(
            historySelection = if (key in it.historySelection) {
                it.historySelection - key
            } else {
                it.historySelection + key
            },
        )
    }

    fun toggleAllHistory() = _state.update {
        val all = it.history.map { entry -> entry.key }.toSet()
        it.copy(historySelection = if (it.historySelection.containsAll(all)) emptySet() else all)
    }

    private fun crawlerIdFor(source: Source): String = when (source) {
        Source.QZONE -> "qzone"
        Source.QZONE_ALBUM -> "qzone/album"
        Source.ZHIHU -> "zhihu.user"
        Source.WEIBO -> "weibo.user"
        Source.FACEBOOK -> "facebook.user"
    }

    /** Switching source is a fresh page: no stale target, filter, result or progress. */
    fun selectSource(source: Source) {
        if (_state.value.running) return
        _state.update {
            it.copy(
                source = source,
                subject = "",
                albumFilter = "",
                running = false,
                progress = null,
                warnings = emptyList(),
                result = null,
                resume = null,
                error = null,
                lastRun = null,
                forceAll = false,
                upgradeZhihuImages = false,
                browserCheckUrl = null,
                browserCheckStatus = null,
            )
        }
        refreshLastRun()
        refreshHistory()
    }

    fun setForceAll(value: Boolean) = _state.update { it.copy(forceAll = value) }

    fun setUpgradeZhihuImages(value: Boolean) = _state.update { it.copy(upgradeZhihuImages = value) }

    fun updateSubject(value: String) {
        _state.update { it.copy(subject = value) }
        refreshLastRun()
    }

    fun updateAlbumFilter(value: String) {
        _state.update { it.copy(albumFilter = value) }
    }

    fun useStorage(context: Context, uri: Uri?) {
        if (uri != null) {
            val tree = DocumentFile.fromTreeUri(context, uri)
            if (tree == null || !tree.canWrite()) {
                _state.update { it.copy(error = "所选目录不可写，请换一个目录") }
                return
            }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        }
        val value = uri?.toString()
        prefs.edit { putString(KEY_STORAGE, value) }
        sink = createMediaSink(context.applicationContext, value, mediaTimes)
        _state.update {
            it.copy(
                storageLabel = uri?.let { DocumentFile.fromTreeUri(context, it)?.name }?.takeIf { name ->
                    name.isNotBlank()
                } ?: "应用私有目录",
                storageUri = value,
                error = null,
            )
        }
    }

    /** The "force all" checkbox ignores the saved watermark and replays every page. */
    fun start() {
        if (_state.value.running) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(
                    running = true, progress = null, warnings = emptyList(), result = null,
                    resume = null, error = null, historyStatus = null,
                    browserCheckUrl = null, browserCheckStatus = null,
                )
            }
            try {
                val current = _state.value
                val outcome = performCrawl(
                    source = current.source,
                    subject = current.subject,
                    albumFilter = current.albumFilter,
                    upgradeZhihuImages = current.upgradeZhihuImages,
                    forceAll = current.forceAll,
                )
                refreshLastRun()
                refreshHistory()
                _state.update {
                    it.copy(
                        running = false,
                        result = outcome.text,
                        warnings = outcome.warnings,
                        browserCheckUrl = outcome.browserCheckUrl,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        running = false,
                        error = e.message?.takeIf { text -> text.isNotBlank() }
                            ?: "抓取失败：${e.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    /**
     * Re-crawls each selected history target with the full history, so pages a
     * previous run missed come back. The sink skips existing files, so this mostly
     * downloads the gap.
     */
    fun updateHistory() {
        if (_state.value.running) return
        val selected = _state.value.history.filter { it.key in _state.value.historySelection }
        if (selected.isEmpty()) {
            _state.update { it.copy(error = "请先选择要更新的历史目标") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(
                    running = true, progress = null, warnings = emptyList(), result = null,
                    resume = null, error = null, historyStatus = null,
                    browserCheckUrl = null, browserCheckStatus = null,
                )
            }
            val lines = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            var failed = 0
            var attempted = 0
            var pausedUrl: String? = null
            for ((index, entry) in selected.withIndex()) {
                _state.update {
                    it.copy(historyStatus = "更新历史 ${index + 1}/${selected.size}：${entry.subject}")
                }
                attempted++
                try {
                    val outcome = performCrawl(
                        source = entry.source,
                        subject = entry.subject,
                        albumFilter = "",
                        upgradeZhihuImages = _state.value.upgradeZhihuImages,
                        forceAll = true,
                    )
                    lines += outcome.text
                    warnings += outcome.warnings
                    // Every target on the same site will hit the same wall; stop here and
                    // let the user finish the web check before replaying the rest.
                    if (outcome.browserCheckUrl != null) {
                        pausedUrl = outcome.browserCheckUrl
                        break
                    }
                } catch (e: Exception) {
                    failed++
                    warnings += "${entry.subject} 更新失败：" +
                        (e.message?.takeIf { text -> text.isNotBlank() } ?: e.javaClass.simpleName)
                }
            }
            refreshLastRun()
            refreshHistory()
            _state.update {
                it.copy(
                    running = false,
                    progress = null,
                    historyStatus = null,
                    result = "更新历史：成功 ${attempted - failed} 个，失败 $failed 个" +
                        (if (pausedUrl != null) {
                            "，剩余 ${selected.size - attempted} 个暂停（需先完成网页校验）"
                        } else {
                            ""
                        }) +
                        (if (lines.isEmpty()) "" else "\n" + lines.joinToString("\n")),
                    warnings = warnings.distinct(),
                    browserCheckUrl = pausedUrl,
                )
            }
        }
    }

    /** Called when the in-app check WebView closes: its cookies are the point of the trip. */
    fun onBrowserCheckFinished() {
        refreshCookies()
        _state.update {
            it.copy(browserCheckStatus = "已刷新网页 Cookie；请重新抓取。")
        }
    }

    private data class CrawlOutcome(
        val text: String,
        val warnings: List<String>,
        val browserCheckUrl: String? = null,
    )

    /** One crawl run shared by the main button and the history updater. */
    private suspend fun performCrawl(
        source: Source,
        subject: String,
        albumFilter: String,
        upgradeZhihuImages: Boolean,
        forceAll: Boolean,
    ): CrawlOutcome {
        val state = _state.value.copy(
            source = source,
            subject = subject,
            albumFilter = albumFilter,
            upgradeZhihuImages = upgradeZhihuImages,
        )
        val session = sessionFor(state)
        val http = httpPortal()
        val crawler = crawlerFor(state, http, File(app.cacheDir, "downloads"))
        val displayName = crawler.displayName
        val trimmed = subject.trim()
        val keySubject = journalSubject(source, trimmed)
        val stamp = if (forceAll) null else journal.lastSuccess(crawler.id, keySubject)
        val since = sinceOf(stamp)
        val seenIds = if (forceAll) emptySet() else stamp?.seenIds?.toSet().orEmpty()
        val liveWarnings = Collections.synchronizedList(mutableListOf<String>())
        val listener = appListener(crawler.id, trimmed, liveWarnings)
        queue.clear()
        val report = crawler.collect(
            CrawlRequest(trimmed, since = since, seenIds = seenIds),
            session,
            sink,
            listener,
        )
        val seen = (stamp?.seenIds.orEmpty() + report.items.map { it.identity() })
            .distinct().takeLast(SEEN_ID_LIMIT)
        // A run stopped by a web check did not finish the list. Advancing the watermark
        // would make the skipped pages look crawled, so keep the previous stamp instead.
        if (report.browserCheckUrl == null) {
            journal.record(
                CrawlStamp(crawler.id, keySubject, System.currentTimeMillis() / 1000, report.newestItemAt, seen),
            )
        }
        queue.clear()
        val fresh = report.saved.count { !it.existed }
        val existing = report.saved.count { it.existed }
        val text = "${if (since == null) "全量" else "增量"}抓取 $displayName：发现 ${report.items.size} 项，" +
            "新下载 $fresh 项，已存在 $existing 项，跳过 ${report.items.size - report.saved.size} 项" +
            (if (report.browserCheckUrl != null) "；列表未跑完（需网页校验）" else "")
        return CrawlOutcome(text, (liveWarnings + report.warnings).distinct(), report.browserCheckUrl)
    }

    /** Checkpoints the discovered batch and drops each settled asset from the queue. */
    private fun appListener(
        crawlerId: String,
        subject: String,
        warnings: MutableList<String>,
    ): CrawlListener = object : CrawlListener {
        val pending = mutableListOf<MediaAsset>()
        override fun onProgress(progress: CrawlProgress) {
            _state.update { it.copy(progress = progress) }
        }

        override fun onWarning(message: String) {
            warnings.add(message)
        }

        override fun onAssetFound(asset: MediaAsset) {
            pending += asset
            // Checkpoint every 20 discoveries: a crash mid-listing keeps a usable tail.
            if (pending.size % 20 == 0) {
                queue.save(ResumeQueue.Batch(crawlerId, subject, sinkRef(), pending.size, pending.toList()))
            }
        }

        override fun onDiscovered(assets: List<MediaAsset>) {
            if (assets.isNotEmpty()) {
                queue.save(ResumeQueue.Batch(crawlerId, subject, sinkRef(), assets.size, assets))
            }
        }

        override fun onAssetDone(asset: MediaAsset) {
            queue.remove(asset)
        }
    }

    private fun sinkRef(): ResumeQueue.SinkRef {
        val tree = prefs.getString(KEY_STORAGE, null)
        return if (!tree.isNullOrBlank()) {
            ResumeQueue.SinkRef(ResumeQueue.SinkRef.SAF, tree)
        } else {
            ResumeQueue.SinkRef(
                ResumeQueue.SinkRef.DIRECTORY,
                File(app.filesDir, "worm-media").absolutePath,
            )
        }
    }

    /** Rebuilds the exact sink the interrupted run used; a revoked SAF grant is not silently redirected. */
    private fun sinkFor(ref: ResumeQueue.SinkRef): MediaSink = ManifestMediaSink(when (ref.kind) {
        ResumeQueue.SinkRef.DIRECTORY -> DirectoryMediaSink(File(ref.root))
        ResumeQueue.SinkRef.SAF -> {
            val uri = runCatching { ref.root.toUri() }.getOrNull()
                ?: throw IllegalStateException("续传目录无效，请重新选择保存目录")
            val tree = DocumentFile.fromTreeUri(app, uri)
            if (tree == null || !tree.canWrite()) {
                throw IllegalStateException("续传目录权限已失效，请重新选择保存目录")
            }
            SafMediaSink(app, uri)
        }
        else -> throw IllegalStateException("未知的续传目标：${ref.kind}")
    }, mediaTimes)

    private fun sourceFor(crawlerId: String): Source? = when (crawlerId) {
        "qzone", "qzone.shuoshuo" -> Source.QZONE // old queues keep working
        "qzone/album", "qzone.album" -> Source.QZONE_ALBUM
        "zhihu.user" -> Source.ZHIHU
        "weibo.user" -> Source.WEIBO
        "facebook.user" -> Source.FACEBOOK
        else -> null
    }

    private fun httpPortal(): HttpPortal = JdkHttpPortal(
        // Never advertise the crawler: a site that spots a bot may answer with a
        // captcha SVG instead of JSON (same trap the login WebView used to hit).
        userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36",
        delayMs = 800L,
    )

    private fun sessionFor(state: UiState): CrawlSession {
        val cookies = state.cookies
        if (cookies.isEmpty()) {
            throw IllegalStateException("尚未获取登录 Cookie：请先登录 ${state.source.site.label}")
        }
        when (state.source.site) {
            Site.QQ -> runCatching { requireQzoneAuth(CrawlSession(cookies)) }
                .onFailure { throw IllegalStateException("QQ 登录态缺少 p_skey/skey，请重新登录空间") }
            Site.ZHIHU -> if (cookies["z_c0"].isNullOrBlank()) {
                throw IllegalStateException("知乎登录态缺少 z_c0，请重新登录知乎")
            }
            Site.WEIBO -> if (cookies["SUB"].isNullOrBlank() && cookies["SUBP"].isNullOrBlank()) {
                throw IllegalStateException("微博登录态缺少 SUB/SUBP，请重新登录微博")
            }
            Site.FACEBOOK -> if (cookies["access_token"].isNullOrBlank() && cookies["xs"].isNullOrBlank()) {
                throw IllegalStateException("Facebook 需要 access_token 或网页 Cookie（xs），请重新登录或手动输入")
            }
        }
        return CrawlSession(cookies, cookies["uin"] ?: cookies["p_uin"])
    }

    /** No page knob in the app: full crawls run to the API's end (bounded by ALL_PAGES). */
    private fun crawlerFor(state: UiState, http: HttpPortal, cacheDir: File): Crawler {
        val cap = ALL_PAGES
        return when (state.source) {
            Source.QZONE -> ShuoshuoCrawler(http, cacheDir, maxPages = cap)
            Source.QZONE_ALBUM -> AlbumCrawler(
                http, cacheDir,
                maxPagesPerAlbum = cap,
                albumFilter = state.albumFilter.trim().ifBlank { null },
            )
            Source.ZHIHU -> ZhihuCrawler(
                http, cacheDir, maxPagesPerKind = cap,
                upgradeImages = state.upgradeZhihuImages,
            )
            Source.WEIBO -> WeiboCrawler(http, cacheDir, maxPages = cap)
            Source.FACEBOOK -> FacebookCrawler(http, cacheDir, maxPages = cap)
        }
    }

    private companion object {
        const val KEY_STORAGE = "storageTreeUri"
    }
}
