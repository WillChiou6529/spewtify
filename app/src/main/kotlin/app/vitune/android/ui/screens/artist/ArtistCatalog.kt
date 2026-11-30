package app.vitune.android.ui.screens.artist

import android.util.Log
import app.vitune.android.tagging.catching
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.NavigationEndpoint
import app.vitune.providers.innertube.models.bodies.BrowseBody
import app.vitune.providers.innertube.models.bodies.ContinuationBody
import app.vitune.providers.innertube.requests.albumPage
import app.vitune.providers.innertube.requests.artistPage
import app.vitune.providers.innertube.requests.itemsPage
import app.vitune.providers.innertube.utils.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "ArtistCatalog"

/** 一首歌在「所有歌曲」頁的資料：popularity＝在 YouTube 歌手「歌曲」清單裡的名次（越小越熱門） */
data class CatalogSong(
    val item: Innertube.SongItem,
    val popularity: Int
)

/** 發行資訊：year＝專輯／單曲年份；albumOrder＝在歌手作品清單的位置（越小越新）；track＝專輯內第幾首 */
data class Release(val year: Int?, val albumOrder: Int, val track: Int, val albumName: String?)

data class ArtistSongs(
    val name: String?,
    val songs: List<CatalogSong>,
    val radio: NavigationEndpoint.Endpoint.Watch?,
    val page: Innertube.ArtistPage
)

/**
 * Spewtify：歌手的所有歌曲（播放畫面點歌手名稱進來）。
 * 1. songs()：YouTube Music 歌手頁的「歌曲」清單全部翻完——這份清單本身就是依熱門排序
 * 2. releases()：把歌手的專輯、單曲逐張打開，對出每首歌的發行年份（發行日期排序用；比較慢，畫面先顯示歌再補年份）
 * 結果在記憶體快取到 App 關掉。
 */
object ArtistCatalog {
    private const val MAX_SONG_PAGES = 10
    private const val MAX_ALBUM_PAGES = 3
    private const val MAX_ALBUMS = 80
    private const val PARALLEL = 4

    private val songsCache = ConcurrentHashMap<String, ArtistSongs>()
    private val releaseCache = ConcurrentHashMap<String, Map<String, Release>>()

    fun cachedSongs(browseId: String) = songsCache[browseId]
    fun cachedReleases(browseId: String) = releaseCache[browseId]

    suspend fun songs(browseId: String): ArtistSongs? = withContext(Dispatchers.IO) {
        songsCache[browseId]?.let { return@withContext it }
        val page = Innertube.artistPage(BrowseBody(browseId = browseId))
            ?.onFailure { Log.w(TAG, "歌手頁失敗：$browseId", it) }
            ?.getOrNull() ?: return@withContext null

        val all = ArrayList<Innertube.SongItem>()
        val endpoint = page.songsEndpoint?.takeIf { it.browseId != null }
        if (endpoint != null) {
            var result = Innertube.itemsPage(
                body = BrowseBody(browseId = endpoint.browseId!!, params = endpoint.params),
                fromListRenderer = Innertube.SongItem::from
            )?.getOrNull()
            var pages = 0
            while (result != null && pages < MAX_SONG_PAGES) {
                all += result.items.orEmpty()
                pages++
                val next = result.continuation ?: break
                result = Innertube.itemsPage(
                    body = ContinuationBody(continuation = next),
                    fromListRenderer = Innertube.SongItem::from
                )?.getOrNull()
            }
        }
        if (all.isEmpty()) all += page.songs.orEmpty()

        val songs = all
            .filter { it.info?.endpoint?.videoId != null }
            .distinctBy { it.key }
            .mapIndexed { index, item -> CatalogSong(item, index) }
        Log.i(TAG, "${page.name}：${songs.size} 首")
        ArtistSongs(page.name, songs, page.radioEndpoint, page).also {
            if (songs.isNotEmpty()) songsCache[browseId] = it
        }
    }

    /**
     * 每首歌的發行資訊（key＝videoId，另外也用「正規化後的歌名」當 key，對不到 videoId 時用歌名對）。
     * 也會回傳只出現在專輯、不在「歌曲」清單裡的歌（extra）。
     */
    suspend fun releases(browseId: String, artist: ArtistSongs): Pair<Map<String, Release>, List<Innertube.SongItem>> =
        withContext(Dispatchers.IO) {
            val albums = (albumList(artist.page.albumsEndpoint) ?: artist.page.albums.orEmpty()) +
                (albumList(artist.page.singlesEndpoint) ?: artist.page.singles.orEmpty())
            val distinctAlbums = albums.distinctBy { it.key }.take(MAX_ALBUMS)
            val semaphore = Semaphore(PARALLEL)

            val tracks = coroutineScope {
                distinctAlbums.mapIndexed { order, album ->
                    async {
                        semaphore.withPermit {
                            val albumPage = catching {
                                Innertube.albumPage(BrowseBody(browseId = album.key))?.getOrNull()
                            }.getOrNull()
                            val year = yearOf(album.year) ?: yearOf(albumPage?.year)
                            albumPage?.songsPage?.items.orEmpty().mapIndexed { track, song ->
                                song to Release(year, order, track, album.info?.name ?: albumPage?.title)
                            }
                        }
                    }
                }.awaitAll().flatten()
            }

            val map = HashMap<String, Release>()
            tracks.forEach { (song, release) ->
                val id = song.info?.endpoint?.videoId ?: return@forEach
                // 同一首歌出現在好幾張（單曲＋專輯）時，取最早發行的
                map.merge(id, release) { a, b -> earlier(a, b) }
                titleKey(song.info?.name)?.let { key -> map.merge(key, release) { a, b -> earlier(a, b) } }
            }
            val known = artist.songs.mapTo(HashSet()) { it.item.key }
            val knownTitles = artist.songs.mapNotNullTo(HashSet()) { titleKey(it.item.info?.name) }
            val extra = tracks.map { it.first }
                .filter { song ->
                    song.info?.endpoint?.videoId != null && song.key !in known &&
                        titleKey(song.info?.name)?.let { it !in knownTitles } != false
                }
                .distinctBy { titleKey(it.info?.name) ?: it.key }
            Log.i(TAG, "${artist.name}：${distinctAlbums.size} 張專輯／單曲，對到 ${map.size} 筆，另外多 ${extra.size} 首")
            if (map.isNotEmpty()) releaseCache[browseId] = map
            map to extra
        }

    /** 依歌找發行資訊：先用 videoId，對不到再用歌名 */
    fun releaseOf(map: Map<String, Release>, item: Innertube.SongItem): Release? =
        item.info?.endpoint?.videoId?.let { map[it] } ?: titleKey(item.info?.name)?.let { map[it] }

    private suspend fun albumList(endpoint: NavigationEndpoint.Endpoint.Browse?): List<Innertube.AlbumItem>? {
        val browseId = endpoint?.browseId ?: return null
        val out = ArrayList<Innertube.AlbumItem>()
        var result = catching {
            Innertube.itemsPage(
                body = BrowseBody(browseId = browseId, params = endpoint.params),
                fromTwoRowRenderer = Innertube.AlbumItem::from
            )?.getOrNull()
        }.getOrNull()
        var pages = 0
        while (result != null && pages < MAX_ALBUM_PAGES) {
            out += result.items.orEmpty()
            pages++
            val next = result.continuation ?: break
            result = catching {
                Innertube.itemsPage(
                    body = ContinuationBody(continuation = next),
                    fromTwoRowRenderer = Innertube.AlbumItem::from
                )?.getOrNull()
            }.getOrNull()
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun earlier(a: Release, b: Release): Release = when {
        a.year == null -> b
        b.year == null -> a
        b.year < a.year -> b
        else -> a
    }

    private fun yearOf(text: String?): Int? =
        text?.let { Regex("(19|20)\\d{2}").find(it)?.value?.toIntOrNull() }

    private fun titleKey(title: String?): String? = title
        ?.lowercase()
        ?.replace(Regex("[（(\\[【].*?[)）\\]】]"), "")
        ?.replace(Regex("[^\\p{L}\\p{N}]"), "")
        ?.takeIf { it.isNotEmpty() }
}
