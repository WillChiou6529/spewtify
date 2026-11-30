package app.vitune.android.tagging

import android.util.Log
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.bodies.BrowseBody
import app.vitune.providers.innertube.models.bodies.SearchBody
import app.vitune.providers.innertube.requests.browse
import app.vitune.providers.innertube.requests.playlistPage
import app.vitune.providers.innertube.requests.searchPage
import app.vitune.providers.innertube.utils.from
import app.vitune.providers.tags.Tag
import app.vitune.providers.tags.TagKind
import app.vitune.providers.tags.TagNormalizer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import app.vitune.providers.innertube.models.Context as YtContext

private const val TAG = "TagSources"

/**
 * Spewtify：每個分類「去哪裡找歌」——
 * 1. YouTube Music 官方「心情與曲風」分類（OfficialPlaylists）
 * 2. 年代：官方「年代」分類頁裡的 1970s～2000s 區塊
 * 3. 都沒有的（台語、經典、軟式流行、搖滾…台灣地區沒有官方分類）：搜尋歌單
 * 熱門合輯播放、補歌，以及分類索引（YtTagIndex）都用這裡。
 */
object TagSources {
    /** 沒有官方分類時的搜尋關鍵字（中文優先找台灣常聽的；英文找國際的） */
    private val searchQueries: Map<Tag, List<String>> = mapOf(
        Tag.TAIWANESE to listOf("台語金曲", "台語歌 經典", "台語流行歌"),
        Tag.CLASSIC to listOf("華語經典老歌", "經典老歌 懷舊金曲", "oldies hits"),
        Tag.SOFT_POP to listOf("soft pop hits", "華語 輕柔流行"),
        Tag.CANTOPOP to listOf("粵語經典", "Cantopop hits"),
        Tag.ROCK to listOf("華語搖滾", "rock hits"),
        Tag.METAL to listOf("metal hits"),
        Tag.INDIE to listOf("華語獨立樂團", "indie hits"),
        Tag.LOFI to listOf("lofi hip hop"),
        Tag.FOLK to listOf("華語民謠", "folk hits"),
        Tag.SOUNDTRACK to listOf("影視原聲帶 華語", "movie soundtrack hits"),
        Tag.BALLAD to listOf("華語抒情", "ballad hits"),
        Tag.LATIN to listOf("latin hits"),
        Tag.REGGAE to listOf("reggae hits"),
        Tag.BLUES to listOf("blues classics"),
        Tag.COUNTRY to listOf("country hits"),
        Tag.D2010 to listOf("2010年代 華語流行", "2010s hits"),
        Tag.D2020 to listOf("2020年代 華語流行", "2020s hits")
    )

    private val mutex = Mutex()
    private var decadeSections: Map<Tag, List<String>>? = null
    /** 年代頁抓失敗的時間：1 分鐘內不重打（好幾個年代合輯同時要時不要排隊各打一次） */
    private var decadeFailedAt = 0L

    /** 歌單 id 快取（20 分鐘）：點合輯、換一批、抓封面不用每次重新搜尋 */
    private val idsCache = java.util.concurrent.ConcurrentHashMap<Tag, Pair<Long, List<String>>>()
    private const val IDS_TTL_MS = 20 * 60 * 1000L

    /** 這個分類的歌單 id（官方優先，沒有就年代區塊，再沒有就搜尋）；網路失敗回空清單。 */
    suspend fun playlistIds(tag: Tag, context: YtContext = YtTagIndex.ytContext()): List<String> {
        idsCache[tag]?.takeIf { System.currentTimeMillis() - it.first < IDS_TTL_MS }?.let { return it.second }
        val ids = OfficialPlaylists.playlistIds(tag, context).takeIf { it.isNotEmpty() }
            ?: (if (tag.kind == TagKind.DECADE) decadePlaylistIds(context)[tag]?.takeIf { it.isNotEmpty() } else null)
            ?: searchPlaylistIds(tag, context)
        if (ids.isNotEmpty()) idsCache[tag] = System.currentTimeMillis() to ids
        return ids
    }

    /** 搜尋歌單（每個關鍵字前 4 個）；不在 searchQueries 裡的用「英文名 hits」 */
    suspend fun searchPlaylistIds(tag: Tag, context: YtContext = YtTagIndex.ytContext()): List<String> = coroutineScope {
        val queries = searchQueries[tag] ?: listOf("${tag.enName} hits")
        queries.map { query ->
            async {
                catching {
                    Innertube.searchPage(
                        body = SearchBody(context = context, query = query, params = Innertube.SearchFilter.CommunityPlaylist.value),
                        fromMusicShelfRendererContent = Innertube.PlaylistItem.Companion::from
                    )?.getOrNull()?.items.orEmpty()
                        .mapNotNull { it.info?.endpoint?.browseId }
                        .take(PER_QUERY)
                }.onFailure { Log.w(TAG, "搜尋歌單失敗：$query", it) }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().distinct()
    }

    /** 官方「年代」分類頁：區塊名稱（1970s…）→ 歌單 id；記憶體快取到 App 關掉 */
    suspend fun decadePlaylistIds(context: YtContext = YtTagIndex.ytContext()): Map<Tag, List<String>> = mutex.withLock {
        decadeSections?.let { return@withLock it }
        if (System.currentTimeMillis() - decadeFailedAt < 60_000L) return@withLock emptyMap()
        val root = Innertube.browse(BrowseBody(context = context, browseId = "FEmusic_moods_and_genres"))?.getOrNull()
        val decades = root?.items.orEmpty()
            .flatMap { it.items }
            .filterIsInstance<Innertube.Mood.Item>()
            .firstOrNull { it.title.equals("Decades", ignoreCase = true) || it.title == "年代" }
            ?: return@withLock emptyMap()
        val browseId = decades.endpoint.browseId ?: return@withLock emptyMap()
        val page = Innertube.browse(BrowseBody(context = context, browseId = browseId, params = decades.endpoint.params))
            ?.getOrNull() ?: return@withLock emptyMap()
        val map = page.items.mapNotNull { section ->
            val tag = TagNormalizer.normalize(section.title)?.takeIf { it.kind == TagKind.DECADE } ?: return@mapNotNull null
            tag to section.items.filterIsInstance<Innertube.PlaylistItem>().mapNotNull { it.info?.endpoint?.browseId }
        }.toMap()
        if (map.isNotEmpty()) decadeSections = map else decadeFailedAt = System.currentTimeMillis()
        Log.i(TAG, "年代區塊：${map.keys.joinToString { it.id }}")
        map
    }

    /** 從這個分類隨機抽幾個歌單的歌（排除 exclude），最多 limit 首 */
    suspend fun songs(tag: Tag, exclude: Set<String>, limit: Int, random: Random): List<MixSong> = coroutineScope {
        val context = YtTagIndex.ytContext()
        val ids = playlistIds(tag, context).shuffled(random).take(PLAYLISTS_PER_MIX)
        ids.map { id ->
            async {
                catching {
                    Innertube.playlistPage(BrowseBody(context = context, browseId = id))
                        ?.getOrNull()?.songsPage?.items.orEmpty()
                }.getOrDefault(emptyList())
            }
        }.awaitAll()
            .flatten()
            .mapNotNull { it.toMixSong() }
            .filter { it.id !in exclude }
            .distinctBy { it.id }
            .shuffled(random)
            .take(limit)
    }

    /** 合輯封面用：這個分類第一個歌單的第一首歌的封面（沒歌就歌單封面）；網路失敗回 null */
    suspend fun coverUrl(tag: Tag): String? {
        val context = YtTagIndex.ytContext()
        // 找不到歌單多半是網路問題（官方／搜尋都失敗）：回 null＝下次再試，不要記成「沒有封面」
        val id = playlistIds(tag, context).firstOrNull() ?: return null
        val page = Innertube.playlistPage(BrowseBody(context = context, browseId = id))?.getOrNull() ?: return null
        return page.songsPage?.items?.firstOrNull()?.thumbnail?.url ?: page.thumbnail?.url.orEmpty()
    }

    private const val PER_QUERY = 4
    private const val PLAYLISTS_PER_MIX = 4
}
