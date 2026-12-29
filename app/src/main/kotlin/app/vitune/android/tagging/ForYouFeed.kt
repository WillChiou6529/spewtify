package app.vitune.android.tagging

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import app.vitune.android.Database
import app.vitune.providers.tags.ForYou
import app.vitune.providers.tags.PlayRecord
import app.vitune.providers.tags.Tag
import app.vitune.providers.tags.TitleCleaner
import app.vitune.providers.tags.WeightedTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import kotlin.random.Random

private const val TAG = "ForYou"

/** 首頁「為你推薦」的一首：tag＝因為哪個分類被推；explore＝相近風格（探索）。 */
@Serializable
data class ForYouItem(
    val song: MixSong,
    val tag: String,
    val explore: Boolean
)

@Serializable
private data class ForYouCache(
    val day: Long,
    /** 當時用了哪些分類（只是紀錄，換分類要等隔天或按「換一批」才會變，免得邊聽邊一直洗牌） */
    val tags: String,
    val batch: Int,
    val items: List<ForYouItem>,
    /** 今天已經推過的歌：「換一批」不會再出現 */
    val shown: List<String> = emptyList()
)

/**
 * Spewtify 首頁「為你推薦」：依聽歌時間算曲風偏好（ForYou 演算法），從官方曲風歌單抽「沒聽過」的歌。
 * 每天一批（存 filesDir/for_you.json），按「換一批」重抽且不重複今天推過的。
 */
object ForYouFeed {
    private const val FILE = "for_you.json"
    private const val DAY_MS = 86_400_000L
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    /** 上次的結果（記憶體）：首頁重建時先顯示，不會先空掉 */
    @Volatile
    var lastLoaded: List<ForYouItem> = emptyList()
        private set

    /**
     * 今天的推薦。回傳 null＝聽歌資料太少（近 180 天不到 10 分鐘，或聽過的歌都還沒分類），首頁改用舊推薦；
     * 空清單＝抓不到（多半是沒網路）。refresh＝使用者按了「換一批」。
     */
    suspend fun load(context: Context, refresh: Boolean = false): List<ForYouItem>? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val today = LocalDate.now().toEpochDay()
            val file = AtomicFile(File(context.filesDir, FILE))
            val cached = readCache(file)?.takeIf { it.day == today }
            val excluded = Database.heardOrExcludedIds(ForYou.HEARD_MS).toHashSet()

            // 今天已經抽過：直接用，只把剛聽過／收藏／封鎖的拿掉
            if (!refresh && cached != null && cached.items.isNotEmpty())
                return@withLock cached.items.filter { it.song.id !in excluded }.also { lastLoaded = it }

            val since = now - ForYou.WINDOW_DAYS * DAY_MS
            val records = Database.playEventsSince(since).map { PlayRecord(it.songId, it.timestamp, it.playTime) }
            if (ForYou.effectiveListenMs(records, now) < ForYou.MIN_LISTEN_MS) return@withLock null
            val songTags = Database.tagsOfSongsPlayedSince(since)
                .mapNotNull { st -> Tag.fromId(st.tag)?.let { st.songId to WeightedTag(it, st.weight) } }
                .groupBy({ it.first }, { it.second })
            val top = ForYou.topTags(ForYou.affinity(records, songTags, now))
            if (top.isEmpty()) return@withLock null
            val neighbors = ForYou.neighborTags(records, songTags, top.map { it.first }.toSet(), now)
            val quotas = ForYou.quotas(top, neighbors)
            Log.i(TAG, "偏好：${top.joinToString { "${it.first.id}=${(it.second / 60_000).toInt()}分" }}；探索：${neighbors.joinToString { it.id }}")

            val batch = (cached?.batch ?: -1) + 1
            val shown = cached?.shown.orEmpty().toHashSet()
            val exclude = excluded + shown
            val seed = today * 1_000 + batch
            // 每個分類各抽 3 倍名額當候選（同歌手上限、重複會擋掉一些），同時最多抽 3 類
            val parallel = Semaphore(3)
            val groups = coroutineScope {
                quotas.map { q ->
                    async {
                        parallel.withPermit {
                            catching {
                                TagSources.songs(q.tag, exclude, q.count * 3 + 6, Random(seed * 100 + q.tag.ordinal))
                            }.onFailure { Log.w(TAG, "抽歌失敗：${q.tag.id}", it) }.getOrDefault(emptyList())
                        }
                    }
                }.awaitAll()
            }
            val items = ForYou.assemble(
                groups = groups.mapIndexed { i, songs -> songs to quotas[i].count },
                id = { it.id },
                artist = { TitleCleaner.primaryArtist(it.artistsText) ?: it.artistsText }
            ).map { (song, g) -> ForYouItem(song, quotas[g].tag.id, quotas[g].explore) }

            // 抽不到（沒網路）：留著今天原本那批
            if (items.isEmpty()) return@withLock cached?.items.orEmpty().filter { it.song.id !in excluded }

            catching {
                writeAtomically(
                    file,
                    json.encodeToString(
                        ForYouCache.serializer(),
                        ForYouCache(today, quotas.joinToString(",") { it.tag.id }, batch, items, (shown + items.map { it.song.id }).toList())
                    )
                )
            }.onFailure { Log.w(TAG, "存檔失敗", it) }
            items
        }?.also { if (it.isNotEmpty()) lastLoaded = it }
    }

    private fun readCache(file: AtomicFile) =
        catching { json.decodeFromString(ForYouCache.serializer(), file.readFully().decodeToString()) }.getOrNull()
}
