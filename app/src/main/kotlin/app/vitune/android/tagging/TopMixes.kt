package app.vitune.android.tagging

import android.util.Log
import app.vitune.android.Database
import app.vitune.android.models.Song
import app.vitune.providers.tags.Tag
import app.vitune.providers.tags.TagKind
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.NavigationEndpoint
import app.vitune.providers.innertube.models.bodies.BrowseBody
import app.vitune.providers.innertube.requests.artistPage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

private const val TAG = "TopMixes"

/** 熱門合輯種類（排序：同樣收藏數時歌手 > 曲風 > 年代 > 心情） */
enum class MixKind { ARTIST, GENRE, DECADE, MOOD }

/**
 * 首頁「你的熱門合輯」的一張卡片。
 * name＝顯示名稱（不含「合輯」兩字）；ownCount＝收藏裡符合的首數；ownCovers＝收藏裡前 4 首的封面（拼四格用）。
 */
data class TopMix(
    val id: String,
    val kind: MixKind,
    val tag: Tag?,
    val artistId: String?,
    val name: String,
    val ownCount: Int,
    val ownCovers: List<String>,
    val artistThumbnail: String? = null
)

/**
 * Spotify「你的熱門合輯」加強版：每一個曲風、心情、年代都有一個合輯（收藏不夠就用官方／搜尋歌單補滿），
 * 再加上收藏最多的歌手各一個歌手合輯。清單只查資料庫、不連網路；點了才產生歌單。
 */
object TopMixes {
    private const val TOTAL = 50
    private const val MAX_ARTISTS = 12
    private const val ARTIST_MIN_SONGS = 2
    private const val FRESH_TIMEOUT_MS = 10_000L

    /** 上次的清單（記憶體）：首頁重建時先顯示，不會閃 */
    @Volatile
    var lastList: List<TopMix> = emptyList()
        private set

    suspend fun list(): List<TopMix> = withContext(Dispatchers.IO) {
        val counts = Database.favoriteTagCountsNow().associate { it.tag to it.count }
        // 一次查完所有分類的封面（原本每個分類各查一次，開首頁要 40 幾次查詢）
        val covers = catching { Database.likedTagThumbnailsNow() }.getOrDefault(emptyList())
            .groupBy({ it.tag }, { it.thumbnailUrl })
        val tagMixes = Tag.entries.map { tag ->
            val own = counts[tag.id] ?: 0
            TopMix(
                id = "tag:${tag.id}",
                kind = when (tag.kind) {
                    TagKind.GENRE -> MixKind.GENRE
                    TagKind.MOOD -> MixKind.MOOD
                    TagKind.DECADE -> MixKind.DECADE
                },
                tag = tag,
                artistId = null,
                name = tagDisplayName(tag.id),
                ownCount = own,
                ownCovers = covers[tag.id].orEmpty().distinct().take(4)
            )
        }
        val artistMixes = catching { Database.topLikedArtistsNow(MAX_ARTISTS) }.getOrDefault(emptyList())
            .filter { it.count >= ARTIST_MIN_SONGS && !it.name.isNullOrBlank() }
            .map { a ->
                TopMix(
                    id = "artist:${a.id}",
                    kind = MixKind.ARTIST,
                    tag = null,
                    artistId = a.id,
                    name = a.name.orEmpty(),
                    ownCount = a.count,
                    ownCovers = emptyList(),
                    artistThumbnail = a.thumbnailUrl
                )
            }
        (artistMixes + tagMixes)
            .sortedWith(compareByDescending<TopMix> { it.ownCount }.thenBy { it.kind.ordinal })
            .also { lastList = it }
    }

    /** 合輯頁的內容：歌單（約 50 首）＋歌手合輯播完要接的電台 */
    data class MixContent(
        val songs: List<MixSong>,
        val ownCount: Int,
        val freshCount: Int,
        val radio: NavigationEndpoint.Endpoint.Watch? = null
    )

    /** 產生過的合輯內容（記憶體，App 關掉前有效）：回上一頁再點進來不用重抓、歌單也不會變 */
    private val contents = ConcurrentHashMap<String, MixContent>()

    fun find(mixId: String): TopMix? = lastList.firstOrNull { it.id == mixId }

    /** 產生時間：超過 30 分鐘就重新產生（收藏變了、離線時產生的只有收藏歌） */
    private val contentTimes = ConcurrentHashMap<String, Long>()
    private const val CONTENT_TTL_MS = 30 * 60 * 1000L

    fun cachedContent(mixId: String): MixContent? {
        val at = contentTimes[mixId] ?: return null
        if (System.currentTimeMillis() - at > CONTENT_TTL_MS) return null
        return contents[mixId]
    }

    /** 合輯頁要顯示的歌；refresh＝重新產生（換一批） */
    suspend fun content(mixId: String, refresh: Boolean = false): MixContent? {
        if (!refresh) cachedContent(mixId)?.let { return it }
        val mix = find(mixId) ?: list().firstOrNull { it.id == mixId } ?: return null
        val result = if (mix.kind == MixKind.ARTIST) artistContent(mix)
        else songs(mix).let { MixContent(it.songs, it.ownCount, it.freshCount) }
        // 離線時產生的（一首新歌都沒有）不記住，上線後再點會重新抓
        if (result.songs.isNotEmpty() && (result.freshCount > 0 || mix.kind == MixKind.ARTIST)) {
            contents[mixId] = result
            contentTimes[mixId] = System.currentTimeMillis()
        }
        return result
    }

    /** 歌手合輯：收藏裡他的歌（洗牌）＋他的熱門歌曲；播完接他的電台 */
    private suspend fun artistContent(mix: TopMix): MixContent = withContext(Dispatchers.IO) {
        val artistId = mix.artistId ?: return@withContext MixContent(emptyList(), 0, 0)
        val own = artistSongs(artistId).shuffled()
            .map { MixSong(it.id, it.title, it.artistsText, it.durationText, it.thumbnailUrl, own = true) }
        val page = withTimeoutOrNull(FRESH_TIMEOUT_MS) {
            catching { Innertube.artistPage(BrowseBody(browseId = artistId))?.getOrNull() }.getOrNull()
        }
        val ownIds = own.mapTo(HashSet()) { it.id }
        val top = page?.songs.orEmpty().mapNotNull { it.toMixSong() }.filter { it.id !in ownIds }
        MixContent(
            songs = DailyMixes.interleave(own, top, ownRun = 2, recRun = 1),
            ownCount = own.size,
            freshCount = top.size,
            radio = page?.radioEndpoint
        )
    }

    /** 歌手合輯：收藏裡這位歌手的歌（最常聽的在前，播放時會洗牌） */
    suspend fun artistSongs(artistId: String): List<Song> = withContext(Dispatchers.IO) {
        catching { Database.likedSongsOfArtistNow(artistId) }.getOrDefault(emptyList())
    }

    /**
     * 曲風／心情／年代合輯：約 1/3 收藏裡符合的歌＋2/3 官方或搜尋歌單的新歌，交錯排列、每次洗牌；
     * 收藏不夠用新歌補滿，沒網路就全用收藏。
     */
    suspend fun songs(mix: TopMix, total: Int = TOTAL): VibeResult = withContext(Dispatchers.IO) {
        val tag = mix.tag ?: return@withContext VibeResult(emptyList(), 0, 0)
        val random = Random(System.nanoTime())
        val blocked = Database.blacklistedIds().toHashSet()
        val liked = Database.likedSongsNow().mapTo(HashSet()) { it.id }
        val ownAll = Database.songsWithTag(tag.id, 300).filter { it.id !in blocked }

        val fresh = withTimeoutOrNull(FRESH_TIMEOUT_MS) {
            catching { TagSources.songs(tag, exclude = liked + blocked, limit = total, random = random) }
                .onFailure { Log.w(TAG, "抓 ${tag.id} 歌單失敗", it) }
                .getOrDefault(emptyList())
        } ?: emptyList<MixSong>().also { Log.w(TAG, "抓 ${tag.id} 歌單逾時") }

        val ownTarget = (total + 2) / 3
        val ownCount = minOf(ownAll.size, maxOf(ownTarget, total - fresh.size))
        val own = ownAll.shuffled(random).take(ownCount)
            .map { MixSong(it.id, it.title, it.artistsText, it.durationText, it.thumbnailUrl, own = true) }
        val freshPick = fresh.take(total - own.size)
        Log.i(TAG, "${tag.id}：收藏 ${own.size}（可選 ${ownAll.size}）＋新歌 ${freshPick.size}")
        VibeResult(
            songs = DailyMixes.interleave(own, freshPick, ownRun = 1, recRun = 2),
            ownCount = own.size,
            freshCount = freshPick.size
        )
    }
}
