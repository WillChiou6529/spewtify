package app.vitune.android.service

import app.vitune.providers.innertube.utils.from
import android.util.Log
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.bodies.SearchBody
import app.vitune.providers.innertube.requests.officialMusicVideo
import app.vitune.providers.innertube.requests.searchPage

private const val TAG = "AlternativeSource"

/**
 * Spewtify：某首歌這個版本取不到串流（地區限制、下架、年齡限制…）時，找「同一首歌」的其他版本頂上：
 * 先找其他上傳的歌曲版本（歌名要對得上），再找官方 MV 的聲音。找不到回 null（呼叫端就跳下一首）。
 */
internal object AlternativeSource {
    suspend fun find(mediaId: String, title: String?, artist: String?): String? {
        val name = title?.takeIf { it.isNotBlank() } ?: return null
        val want = normalize(name)
        if (want.isEmpty()) return null
        val query = listOfNotNull(artist?.takeIf { it.isNotBlank() }, name).joinToString(" ")

        val songs = Innertube.searchPage(
            body = SearchBody(query = query, params = Innertube.SearchFilter.Song.value),
            fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
        )?.getOrNull()?.items.orEmpty()

        songs.firstNotNullOfOrNull { song ->
            val id = song.info?.endpoint?.videoId ?: return@firstNotNullOfOrNull null
            val got = normalize(song.info?.name.orEmpty())
            id.takeIf { it != mediaId && got.isNotEmpty() && (want in got || got in want) }
        }?.let {
            Log.i(TAG, "$name：改用其他歌曲版本 $it")
            return it
        }

        return Innertube.officialMusicVideo(name, artist, mediaId)
            ?.getOrNull()
            ?.takeIf { it != mediaId }
            ?.also { Log.i(TAG, "$name：改用官方 MV 的聲音 $it") }
    }

    private fun normalize(s: String) = s.lowercase()
        .replace(Regex("[（(\\[【].*?[)）\\]】]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
}
