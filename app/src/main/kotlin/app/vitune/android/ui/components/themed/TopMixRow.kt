package app.vitune.android.ui.components.themed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitune.android.R
import app.vitune.android.charts.GenreCovers
import app.vitune.android.tagging.MixKind
import app.vitune.android.tagging.TagSources
import app.vitune.android.tagging.TopMix
import app.vitune.android.utils.bold
import app.vitune.android.utils.secondary
import app.vitune.android.utils.thumbnail
import app.vitune.core.ui.LocalAppearance
import app.vitune.core.ui.utils.px
import app.vitune.core.ui.utils.roundedShape
import coil3.compose.AsyncImage

private val MixCard = 150.dp

/**
 * 首頁「你的熱門合輯」：一排方形卡片。封面＝收藏裡前 4 首拼四格；歌手合輯用歌手照；
 * 收藏裡還沒有這類歌時，用這類歌單第一首歌的封面（快取 7 天）。卡片下半部暗漸層＋白色「XX 合輯」。
 */
@Composable
fun TopMixRow(
    mixes: List<TopMix>,
    loadingId: String?,
    onClick: (TopMix) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues()
) = LazyRow(modifier = modifier, contentPadding = contentPadding) {
    items(items = mixes, key = { it.id }) { mix ->
        TopMixCard(
            mix = mix,
            loading = loadingId == mix.id,
            onClick = { if (loadingId == null) onClick(mix) },
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}

@Composable
private fun TopMixCard(
    mix: TopMix,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (colorPalette, typography) = LocalAppearance.current
    val context = LocalContext.current
    val px = MixCard.px
    val title = stringResource(R.string.format_top_mix, mix.name)

    Column(modifier = modifier.width(MixCard)) {
        Box(
            modifier = Modifier
                .size(MixCard)
                .clip(6.dp.roundedShape)
                .background(colorPalette.background2)
                .clickable(onClick = onClick)
        ) {
            when {
                mix.kind == MixKind.ARTIST -> AsyncImage(
                    model = mix.artistThumbnail?.thumbnail(px),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                mix.ownCovers.isNotEmpty() -> PlaylistMosaic(urls = mix.ownCovers, size = MixCard)

                else -> {
                    val tag = mix.tag
                    val cover by produceState(initialValue = GenreCovers.peek("mix:${mix.id}"), mix.id) {
                        if (value == null && tag != null) value = GenreCovers.cached(context.applicationContext, "mix:${mix.id}") {
                            TagSources.coverUrl(tag)
                        }
                    }
                    cover?.let { url ->
                        AsyncImage(
                            model = url.thumbnail(px),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.45f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.75f)
                        )
                    )
            )
            BasicText(
                text = title,
                style = typography.s.bold.copy(color = Color.White, fontSize = 15.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
            )
            if (loading) Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
            }
        }
        BasicText(
            text = if (mix.ownCount > 0) stringResource(R.string.format_top_mix_subtitle, mix.ownCount)
            else stringResource(R.string.top_mix_discover),
            style = typography.xs.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
