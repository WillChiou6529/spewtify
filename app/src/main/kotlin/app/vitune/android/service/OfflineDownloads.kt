package app.vitune.android.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.AtomicFile
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.TreeSet

private const val TAG = "OfflineDownloads"

/**
 * Spewtify：使用者按過「下載」的歌（歌曲 id）。這些歌不算進快取上限、不會被自動清掉；
 * 一般播放時順便存的、自動預載的歌照舊「滿了先刪最久沒聽的」。存在 filesDir/pinned_downloads.txt（一行一個 id）。
 */
object PinnedDownloads {
    private const val FILE = "pinned_downloads.txt"
    private val lock = Any()
    private var file: AtomicFile? = null
    private val ids = MutableStateFlow<Set<String>>(emptySet())

    /** 給畫面用：目前有哪些歌是下載的（變動時會更新） */
    val state: StateFlow<Set<String>> = ids.asStateFlow()

    fun init(context: Context) = synchronized(lock) {
        if (file != null) return@synchronized
        val f = AtomicFile(File(context.applicationContext.filesDir, FILE))
        file = f
        ids.value = runCatching { f.readFully().decodeToString().lines().filter { it.isNotBlank() }.toSet() }
            .getOrDefault(emptySet())
        Log.i(TAG, "已下載 ${ids.value.size} 首")
    }

    /** 快取 key 是歌曲 id；保險起見也接受 youtube 網址形式 */
    fun isPinned(key: String) = key.removePrefix("https://youtube.com/watch?v=") in ids.value

    fun pin(songIds: Collection<String>) = update { it + songIds }

    fun unpin(songIds: Collection<String>) = update { it - songIds.toSet() }

    private fun update(change: (Set<String>) -> Set<String>) = synchronized(lock) {
        val next = change(ids.value)
        if (next == ids.value) return@synchronized
        ids.value = next
        val f = file ?: return@synchronized
        val out = runCatching { f.startWrite() }.getOrNull() ?: return@synchronized
        try {
            out.write(next.joinToString("\n").encodeToByteArray())
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            Log.w(TAG, "存檔失敗", e)
        }
    }
}

/**
 * 跟 LeastRecentlyUsedCacheEvictor 一樣「滿了先刪最久沒用的」，但：
 * 1. 下載的歌（PinnedDownloads）不算進上限、永遠不刪
 * 2. 只計算一般快取的大小
 */
@OptIn(UnstableApi::class)
class PinnedLruCacheEvictor(private val maxBytes: Long) : CacheEvictor {
    private val spans = TreeSet<CacheSpan> { a, b ->
        val byTime = a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp)
        if (byTime != 0) byTime else a.compareTo(b)
    }

    override fun requiresCacheSpanTouches() = true

    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.add(span)
        evict(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        spans.remove(span)
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    private fun evict(cache: Cache, required: Long) {
        var unpinned = spans.sumOf { if (PinnedDownloads.isPinned(it.key)) 0L else it.length }
        if (unpinned + required <= maxBytes) return
        val victims = ArrayList<CacheSpan>()
        for (span in spans) {
            if (unpinned + required <= maxBytes) break
            if (PinnedDownloads.isPinned(span.key)) continue
            victims += span
            unpinned -= span.length
        }
        victims.forEach { runCatching { cache.removeSpan(it) } }
    }
}

/** 整首都在快取裡（下載好或之前完整聽過），沒網路也能播 */
@OptIn(UnstableApi::class)
fun Cache.isFullyCached(songId: String): Boolean {
    val length = ContentMetadata.getContentLength(getContentMetadata(songId))
    return length > 0 && isCached(songId, 0, length)
}

/** 現在有沒有能上網的網路 */
fun Context.isOnline(): Boolean {
    val cm = getSystemService<ConnectivityManager>() ?: return true
    val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
