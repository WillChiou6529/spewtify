package app.vitune.android.ui.screens.home

import android.content.Context
import app.vitune.android.R
import app.vitune.android.models.Song
import app.vitune.android.service.PlayerService
import app.vitune.android.tagging.MixKind
import app.vitune.android.tagging.TopMix
import app.vitune.android.tagging.TopMixes
import app.vitune.android.tagging.catching
import app.vitune.android.utils.asMediaItem
import app.vitune.android.utils.forcePlayFromBeginning
import app.vitune.android.utils.toast
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.bodies.BrowseBody
import app.vitune.providers.innertube.requests.artistPage

/**
 * 播放一個熱門合輯：
 * - 歌手合輯：收藏裡這位歌手的歌（洗牌）先播，後面接這位歌手的電台；收藏裡沒有就直接開電台
 * - 曲風／心情／年代合輯：收藏＋官方／搜尋歌單補到約 50 首
 */
internal suspend fun playTopMix(mix: TopMix, binder: PlayerService.Binder?, context: Context) {
    if (mix.kind == MixKind.ARTIST) {
        val artistId = mix.artistId ?: return
        val own = TopMixes.artistSongs(artistId).shuffled()
        val radio = catching {
            Innertube.artistPage(BrowseBody(browseId = artistId))?.getOrNull()?.radioEndpoint
        }.getOrNull()
        binder?.stopRadio()
        when {
            own.isNotEmpty() -> {
                binder?.player?.forcePlayFromBeginning(own.map(Song::asMediaItem))
                radio?.let { binder?.setupRadio(it) }
            }

            radio != null -> binder?.playRadio(radio)
            else -> context.toast(context.getString(R.string.vibe_empty))
        }
        return
    }

    val result = TopMixes.songs(mix)
    if (result.songs.isEmpty()) {
        context.toast(context.getString(R.string.vibe_empty))
        return
    }
    if (result.freshCount == 0) context.toast(context.getString(R.string.vibe_offline))
    binder?.stopRadio()
    binder?.player?.forcePlayFromBeginning(result.songs.map { it.toSong().asMediaItem })
}
