package app.vitune.android.tagging

import android.util.Log
import app.vitune.android.Database
import app.vitune.android.models.Song
import app.vitune.providers.tags.Tag
import app.vitune.providers.tags.TagKind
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
                ownCovers = if (own > 0) Database.songsWithTag(tag.id, 4).mapNotNull { it.thumbnailUrl } else emptyList()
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
