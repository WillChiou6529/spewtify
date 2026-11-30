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

        // 歌手要對得上、歌名要一樣（去掉括號後完全相同），不接受翻唱／現場／混音版——寧可跳下一首也不要放錯歌
        val wantArtist = artist?.split(",", "&", "、", " x ", " X ", " feat", " ft.")?.firstOrNull()
            ?.let(::normalize).orEmpty()
        val songMatch = songs.firstNotNullOfOrNull { song ->
            val id = song.info?.endpoint?.videoId ?: return@firstNotNullOfOrNull null
            val rawName = song.info?.name.orEmpty()
            val got = normalize(rawName)
            val authors = normalize(song.authors.orEmpty().joinToString(" ") { it.name.orEmpty() })
            val artistOk = wantArtist.isEmpty() || wantArtist in authors
            val variant = VARIANT.containsMatchIn(rawName) && !VARIANT.containsMatchIn(name)
            id.takeIf { it != mediaId && got == want && artistOk && !variant }
        }
        songMatch?.let {
            Log.i(TAG, "$name：改用其他歌曲版本 $it")
            return it
        }

        return Innertube.officialMusicVideo(name, artist, mediaId)
            ?.getOrNull()
            ?.takeIf { it != mediaId }
            ?.also { Log.i(TAG, "$name：改用官方 MV 的聲音 $it") }
    }

    private val VARIANT = Regex("(?i)cover|翻唱|live|現場|remix|混音|karaoke|伴奏|inst")

    private fun normalize(s: String) = s.lowercase()
        .replace(Regex("[（(\\[【].*?[)）\\]】]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
}
