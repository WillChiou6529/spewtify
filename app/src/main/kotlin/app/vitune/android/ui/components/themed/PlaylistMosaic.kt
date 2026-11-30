package app.vitune.android.ui.components.themed

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vitune.android.Database
import app.vitune.android.R
import app.vitune.android.utils.thumbnail
import app.vitune.core.ui.Dimensions
import app.vitune.core.ui.LocalAppearance
import app.vitune.core.ui.utils.isLandscape
import app.vitune.core.ui.utils.px
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import java.util.concurrent.ConcurrentHashMap

/** 上次查到的封面網址：再回到音樂庫時直接用，不用等資料庫（不會先閃一下音符） */
private val thumbnailCache = ConcurrentHashMap<Long, List<String>>()

/** 自建播放清單前 4 首歌的封面網址（照清單順序）；null＝第一次、還在查。 */
@Composable
fun rememberPlaylistThumbnails(playlistId: Long): List<String>? {
    val urls by produceState(initialValue = thumbnailCache[playlistId], playlistId) {
        value = thumbnailCache[playlistId]
        Database.playlistThumbnailUrls(playlistId)
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
            .collect {
                thumbnailCache[playlistId] = it
                value = it
            }
    }
    return urls
}

/**
 * Spotify 式播放清單封面：前 4 首歌的封面拼成 2×2；不到 4 首（或 4 張都一樣）就用第一首的封面；
 * 空清單顯示音符；urls＝null（還在查）只畫底色，不先閃音符。size＝整塊的邊長，用來決定要抓多大的圖。
 */
@Composable
fun PlaylistMosaic(
    urls: List<String>?,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val colorPalette = LocalAppearance.current.colorPalette
    val px = size.px
    val distinct = remember(urls) { urls?.distinct() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .background(colorPalette.background2)
    ) {
        when {
            distinct == null -> Unit   // 還在查：只有底色

            distinct.size >= 4 -> Column(modifier = Modifier.fillMaxSize()) {
                listOf(distinct.take(2), distinct.drop(2).take(2)).forEach { pair ->
                    Row(modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)) {
                        pair.forEach { url ->
                            AsyncImage(
                                model = url.thumbnail(px / 2),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                            )
                        }
                    }
                }
            }

            distinct.isNotEmpty() -> AsyncImage(
                model = distinct.first().thumbnail(px),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            else -> Image(
                painter = painterResource(R.drawable.musical_notes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(colorPalette.textDisabled),
                modifier = Modifier.size(size / 3)
            )
        }
    }
}

/** 播放清單頁上方的大封面（跟 adaptiveThumbnailContent 一樣大小與留白），內容用四格拼圖。 */
fun adaptiveMosaicContent(urls: List<String>?): @Composable () -> Unit = {
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)
    ) {
        val thumbnailShape = LocalAppearance.current.thumbnailShape
        val thumbnailSize =
            if (isLandscape) (maxHeight - 96.dp - Dimensions.items.collapsedPlayerHeight)
            else maxWidth
        PlaylistMosaic(
            urls = urls,
            size = thumbnailSize,
            modifier = Modifier.clip(thumbnailShape)
        )
    }
}
