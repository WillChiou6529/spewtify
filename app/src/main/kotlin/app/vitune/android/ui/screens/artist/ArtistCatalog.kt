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

/** 發行資訊對照表（map）＋只在專輯、不在「歌曲」清單裡的歌（extra） */
data class ReleaseData(val map: Map<String, Release>, val extra: List<Innertube.SongItem>)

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
    private val releaseCache = ConcurrentHashMap<String, ReleaseData>()

    fun cachedSongs(browseId: String) = songsCache[browseId]
    fun cachedReleases(browseId: String) = releaseCache[browseId]

    suspend fun songs(browseId: String): ArtistSongs? = withContext(Dispatchers.IO) {
        songsCache[browseId]?.let { return@withContext it }
        val page = Innertube.artistPage(BrowseBody(browseId = browseId))
            ?.onFailure { Log.w(TAG, "歌手頁失敗：$browseId", it) }
            ?.getOrNull() ?: return@withContext null

        val all = ArrayList<Innertube.SongItem>()
        var complete = true
        val endpoint = page.songsEndpoint?.takeIf { it.browseId != null }
        if (endpoint != null) {
            var result = Innertube.itemsPage(
                body = BrowseBody(browseId = endpoint.browseId!!, params = endpoint.params),
                fromListRenderer = Innertube.SongItem::from
            )?.getOrNull()
            if (result == null) complete = false
            var pages = 0
            while (result != null && pages < MAX_SONG_PAGES) {
                all += result.items.orEmpty()
                pages++
                val next = result.continuation ?: break
                result = Innertube.itemsPage(
                    body = ContinuationBody(continuation = next),
                    fromListRenderer = Innertube.SongItem::from
                )?.getOrNull()
                if (result == null) complete = false
            }
        }
        if (all.isEmpty()) all += page.songs.orEmpty()

        val songs = all
            .filter { it.info?.endpoint?.videoId != null }
            .distinctBy { it.key }
            .mapIndexed { index, item -> CatalogSong(item, index) }
        Log.i(TAG, "${page.name}：${songs.size} 首")
        ArtistSongs(page.name, songs, page.radioEndpoint, page).also {
            // 翻頁中途失敗的殘缺結果不快取，下次進來會重抓
            if (songs.isNotEmpty() && complete) songsCache[browseId] = it
        }
    }

    /**
     * 每首歌的發行資訊（key＝videoId，另外也用「正規化後的歌名」當 key，對不到 videoId 時用歌名對）。
     * 也會回傳只出現在專輯、不在「歌曲」清單裡的歌（extra）。
     */
    suspend fun releases(browseId: String, artist: ArtistSongs): ReleaseData =
        withContext(Dispatchers.IO) {
            val albumsResult = albumList(artist.page.albumsEndpoint)
            val singlesResult = albumList(artist.page.singlesEndpoint)
            var complete = albumsResult.complete && singlesResult.complete
            val albums = (albumsResult.items ?: artist.page.albums.orEmpty()) +
                (singlesResult.items ?: artist.page.singles.orEmpty())
            val distinctAlbums = albums.distinctBy { it.key }.take(MAX_ALBUMS)
            val semaphore = Semaphore(PARALLEL)

            val albumResults = coroutineScope {
                distinctAlbums.mapIndexed { order, album ->
                    async {
                        semaphore.withPermit {
                            // 失敗就再試一次
                            var fetched: Innertube.PlaylistOrAlbumPage? = null
                            repeat(2) {
                                if (fetched == null) fetched = catching {
                                    Innertube.albumPage(BrowseBody(browseId = album.key))?.getOrNull()
                                }.getOrNull()
                            }
                            val page = fetched
                            val year = yearOf(album.year) ?: yearOf(page?.year)
                            val list = page?.songsPage?.items.orEmpty().mapIndexed { track, song ->
                                song to Release(year, order, track, album.info?.name ?: page?.title)
                            }
                            (page != null) to list
                        }
                    }
                }.awaitAll()
            }
            if (albumResults.any { !it.first }) complete = false
            val tracks = albumResults.flatMap { it.second }

            val map = HashMap<String, Release>()
            tracks.forEach { (song, release) ->
                val id = song.info?.endpoint?.videoId ?: return@forEach
                // 同一首歌出現在好幾張（單曲＋專輯）時，取最早發行的
                map.merge(id, release) { a, b -> earlier(a, b) }
                titleKey(song.info?.name)?.let { key -> map.merge(key, release) { a, b -> earlier(a, b) } }
            }
            val known = artist.songs.mapTo(HashSet()) { it.item.key }
            val knownTitles = artist.songs.mapNotNullTo(HashSet()) { titleKey(it.item.info?.name) }
            val artistName = artist.name
            val extra = tracks
                .filter { (song, release) ->
                    song.info?.endpoint?.videoId != null && song.key !in known &&
                        titleKey(song.info?.name)?.let { it !in knownTitles } != false &&
                        belongsToArtist(song, release, browseId, artistName)
                }
                .map { it.first }
                .distinctBy { titleKey(it.info?.name) ?: it.key }
            Log.i(TAG, "${artist.name}：${distinctAlbums.size} 張專輯／單曲，對到 ${map.size} 筆，另外多 ${extra.size} 首")
            val data = ReleaseData(map, extra)
            // 有專輯或翻頁失敗的殘缺結果不快取
            if (map.isNotEmpty() && complete) releaseCache[browseId] = data
            data
        }

    /** 合輯／合唱專輯裡別的歌手的歌不收：作者要有這位歌手（browseId 或名字相符）；沒作者資料就排除「群星」類專輯 */
    private fun belongsToArtist(song: Innertube.SongItem, release: Release, browseId: String, name: String?): Boolean {
        val authors = song.authors.orEmpty()
        if (authors.isNotEmpty()) return authors.any {
            it.endpoint?.browseId == browseId || (name != null && it.name.equals(name, ignoreCase = true))
        }
        val album = release.albumName.orEmpty()
        return !album.contains("Various Artists", ignoreCase = true) && !album.contains("群星")
    }

    /** 依歌找發行資訊：先用 videoId，對不到再用歌名 */
    fun releaseOf(map: Map<String, Release>, item: Innertube.SongItem): Release? =
        item.info?.endpoint?.videoId?.let { map[it] } ?: titleKey(item.info?.name)?.let { map[it] }

    /** items＝抓到的專輯（可能為空）；complete＝false 表示翻頁途中失敗，結果殘缺 */
    private class AlbumListResult(val items: List<Innertube.AlbumItem>?, val complete: Boolean)

    private suspend fun albumList(endpoint: NavigationEndpoint.Endpoint.Browse?): AlbumListResult {
        val browseId = endpoint?.browseId ?: return AlbumListResult(null, true)
        val out = ArrayList<Innertube.AlbumItem>()
        var complete = true
        var result = catching {
            Innertube.itemsPage(
                body = BrowseBody(browseId = browseId, params = endpoint.params),
                fromTwoRowRenderer = Innertube.AlbumItem::from
            )?.getOrNull()
        }.getOrNull()
        if (result == null) complete = false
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
            if (result == null) complete = false
        }
        return AlbumListResult(out.takeIf { it.isNotEmpty() }, complete)
    }

    private fun earlier(a: Release, b: Release): Release = when {
        a.year == null -> b
        b.year == null -> a
        b.year < a.year -> b
        else -> a
    }

    private fun yearOf(text: String?): Int? =
        text?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }

    private fun titleKey(title: String?): String? = title
        ?.lowercase()
        ?.replace(BRACKET_REGEX, "")
        ?.replace(NON_WORD_REGEX, "")
        ?.takeIf { it.isNotEmpty() }
}

private val YEAR_REGEX = Regex("(19|20)\\d{2}")
private val BRACKET_REGEX = Regex("[（(\\[【].*?[)）\\]】]")
private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}]")
