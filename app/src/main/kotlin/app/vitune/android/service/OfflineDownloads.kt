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
import java.util.concurrent.Executors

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

    /** 寫檔在背景單一執行緒做（按整張歌單下載時不要在畫面執行緒寫幾百次檔） */
    private val writer = Executors.newSingleThreadExecutor()

    private fun update(change: (Set<String>) -> Set<String>) = synchronized(lock) {
        val next = change(ids.value)
        if (next == ids.value) return@synchronized
        ids.value = next
        val f = file ?: return@synchronized
        writer.execute {
            // 連續好幾次變動時只寫最後一次的內容
            if (ids.value !== next) return@execute
            val out = runCatching { f.startWrite() }.getOrNull() ?: return@execute
            try {
                out.write(next.joinToString("\n").encodeToByteArray())
                f.finishWrite(out)
            } catch (e: Exception) {
                f.failWrite(out)
                Log.w(TAG, "存檔失敗", e)
            }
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

    /** 一般快取（沒下載的歌）目前占多少；增量維護，下載清單變了才整個重算（不要每加一段就全部加總） */
    private var unpinnedBytes = 0L
    private var countedWith: Set<String>? = null

    /** 下載清單變了就重算；有重算回 true */
    private fun recountIfPinsChanged(): Boolean {
        val pins = PinnedDownloads.state.value
        if (pins === countedWith) return false
        countedWith = pins
        unpinnedBytes = spans.sumOf { if (PinnedDownloads.isPinned(it.key)) 0L else it.length }
        return true
    }

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        // 下載的歌不算進上限，不用為它清掉一般快取
        if (PinnedDownloads.isPinned(key)) return
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.add(span)
        if (!recountIfPinsChanged() && !PinnedDownloads.isPinned(span.key)) unpinnedBytes += span.length
        evict(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        spans.remove(span)
        if (!recountIfPinsChanged() && !PinnedDownloads.isPinned(span.key)) unpinnedBytes -= span.length
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    private fun evict(cache: Cache, required: Long) {
        recountIfPinsChanged()
        var unpinned = unpinnedBytes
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

/**
 * 整首都在快取裡（下載好或之前完整聽過），沒網路也能播。
 * 快取本身不一定記得長度（一般播放是分段抓的），所以也接受資料庫記的長度（Format.contentLength）。
 */
@OptIn(UnstableApi::class)
fun Cache.isFullyCached(songId: String, knownLength: Long? = null): Boolean {
    val length = ContentMetadata.getContentLength(getContentMetadata(songId)).takeIf { it > 0 }
        ?: knownLength?.takeIf { it > 0 }
        ?: return false
    return isCached(songId, 0, length)
}

/**
 * 現在有沒有能上網的網路。只看「有網路、可上網」，不要求系統驗證過（某些公司／學校 Wi-Fi、VPN
 * 會擋 Google 的連線檢查，驗證永遠不過，但其實能用）。
 */
fun Context.isOnline(): Boolean {
    val cm = getSystemService<ConnectivityManager>() ?: return true
    val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/** 現在是不是不計費網路（Wi-Fi）；自動預載只在 Wi-Fi 做 */
fun Context.isUnmeteredNetwork(): Boolean {
    val cm = getSystemService<ConnectivityManager>() ?: return false
    return runCatching { !cm.isActiveNetworkMetered }.getOrDefault(false)
}
