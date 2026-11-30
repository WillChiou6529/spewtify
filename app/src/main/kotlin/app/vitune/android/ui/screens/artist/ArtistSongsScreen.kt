package app.vitune.android.ui.screens.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitune.android.LocalPlayerAwareWindowInsets
import app.vitune.android.LocalPlayerServiceBinder
import app.vitune.android.R
import app.vitune.android.ui.components.LocalMenuState
import app.vitune.android.ui.components.themed.CircularProgressIndicator
import app.vitune.android.ui.components.themed.NonQueuedMediaItemMenu
import app.vitune.android.ui.components.themed.Scaffold
import app.vitune.android.ui.components.themed.SpotifyPlayRow
import app.vitune.android.ui.items.SongItem
import app.vitune.android.ui.screens.GlobalRoutes
import app.vitune.android.ui.screens.Route
import app.vitune.android.utils.PlaylistDownloadIcon
import app.vitune.android.utils.asMediaItem
import app.vitune.android.utils.bold
import app.vitune.android.utils.center
import app.vitune.android.utils.forcePlayAtIndex
import app.vitune.android.utils.secondary
import app.vitune.android.utils.semiBold
import app.vitune.compose.routing.RouteHandler
import app.vitune.core.ui.Dimensions
import app.vitune.core.ui.LocalAppearance
import app.vitune.core.ui.utils.roundedShape
import app.vitune.providers.innertube.Innertube
import kotlinx.collections.immutable.toImmutableList

private enum class SongSort { POPULAR, RELEASE }

private val Green = Color(0xFF1ED760)

/**
 * Spewtify：歌手的所有歌曲（播放畫面點歌手名稱進來）。
 * 排序：熱門（YouTube 歌手「歌曲」清單的名次）或發行日期（專輯／單曲年份）；右邊的箭頭切換上下順序。
 */
@Route
@Composable
fun ArtistSongsScreen(browseId: String) {
    RouteHandler {
        GlobalRoutes()

        Content {
            Scaffold(
                key = "artistsongs",
                topIconButtonId = R.drawable.chevron_back,
                onTopIconButtonClick = pop,
                tabIndex = 0,
                onTabChange = { },
                tabColumnContent = {
                    tab(0, R.string.songs, R.drawable.musical_notes)
                }
            ) {
                ArtistSongsContent(browseId = browseId)
            }
        }
    }
}

@Composable
private fun ArtistSongsContent(browseId: String) {
    val (colorPalette, typography) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val insets = LocalPlayerAwareWindowInsets.current

    var sort by rememberSaveable { mutableStateOf(SongSort.POPULAR) }
    // descending＝熱門：最熱門在上；發行日期：最新在上
    var descending by rememberSaveable { mutableStateOf(true) }

    var loadFailed by remember { mutableStateOf(false) }
    val artist by produceState(initialValue = ArtistCatalog.cachedSongs(browseId), browseId) {
        if (value == null) value = ArtistCatalog.songs(browseId).also { if (it == null) loadFailed = true }
    }
    val loaded = artist

    // 發行年份：要打開每張專輯，比較慢；歌先顯示，年份之後補上
    val releaseData by produceState<Pair<Map<String, Release>, List<Innertube.SongItem>>?>(
        initialValue = ArtistCatalog.cachedReleases(browseId)?.let { it to emptyList() },
        loaded
    ) {
        val a = loaded ?: return@produceState
        if (value == null) value = ArtistCatalog.releases(browseId, a)
    }
    val releases = releaseData?.first

    val rows = remember(loaded, releaseData, sort, descending) {
        val base = loaded?.songs.orEmpty() + releaseData?.second.orEmpty().mapIndexed { i, item ->
            CatalogSong(item, Int.MAX_VALUE - 1000 + i)
        }
        val sorted = when (sort) {
            SongSort.POPULAR -> base.sortedBy { it.popularity }.let { if (descending) it else it.reversed() }
            SongSort.RELEASE -> {
                val map = releases.orEmpty()
                val withRelease = base.map { it to ArtistCatalog.releaseOf(map, it.item) }
                // 有年份的照年份排（同年再照作品清單順序、曲序）；沒年份的固定放最後
                val known = withRelease.filter { it.second?.year != null }
                    .sortedWith(
                        compareByDescending<Pair<CatalogSong, Release?>> { it.second?.year }
                            .thenBy { it.second?.albumOrder }
                            .thenBy { it.second?.track }
                    )
                    .let { if (descending) it else it.reversed() }
                val unknown = withRelease.filter { it.second?.year == null }.sortedBy { it.first.popularity }
                (known + unknown).map { it.first }
            }
        }
        sorted
    }
    val mediaItems = remember(rows) { rows.map { it.item.asMediaItem } }

    fun play(index: Int, shuffle: Boolean = false) {
        if (mediaItems.isEmpty()) return
        binder?.stopRadio()
        if (shuffle) binder?.player?.forcePlayAtIndex(mediaItems.shuffled(), 0)
        else binder?.player?.forcePlayAtIndex(mediaItems, index)
    }

    LazyColumn(
        contentPadding = insets.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal).asPaddingValues(),
        modifier = Modifier
            .background(colorPalette.background0)
            .fillMaxSize()
    ) {
        item(key = "title") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp)
            ) {
                BasicText(
                    text = loaded?.name?.let { stringResource(R.string.format_artist_all_songs, it) }
                        ?: stringResource(R.string.songs),
                    style = typography.xxl.bold.copy(fontSize = 26.sp, color = colorPalette.text),
                    maxLines = 2
                )
                if (loaded != null) BasicText(
                    text = stringResource(R.string.format_song_count, rows.size),
                    style = typography.xs.secondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        // 排序：熱門／發行日期＋上下順序
        item(key = "sort") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp)
            ) {
                listOf(
                    SongSort.POPULAR to R.string.sort_popular,
                    SongSort.RELEASE to R.string.sort_release_date
                ).forEach { (value, label) ->
                    val selected = sort == value
                    BasicText(
                        text = stringResource(label),
                        style = typography.xs.semiBold.copy(color = if (selected) Color.Black else colorPalette.text),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .clip(18.dp.roundedShape)
                            .background(if (selected) Green else colorPalette.background2)
                            .clickable { sort = value }
                            .heightIn(min = 36.dp)
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
                BasicText(
                    text = stringResource(
                        when (sort) {
                            SongSort.POPULAR -> if (descending) R.string.sort_most_popular_first else R.string.sort_least_popular_first
                            SongSort.RELEASE -> if (descending) R.string.sort_newest_first else R.string.sort_oldest_first
                        }
                    ),
                    style = typography.xs.semiBold.copy(color = colorPalette.text),
                    modifier = Modifier
                        .clip(18.dp.roundedShape)
                        .background(colorPalette.background2)
                        .clickable { descending = !descending }
                        .heightIn(min = 36.dp)
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
            if (sort == SongSort.RELEASE && releaseData == null && loaded != null) BasicText(
                text = stringResource(R.string.sort_release_loading),
                style = typography.xxs.secondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        item(key = "play") {
            SpotifyPlayRow(
                enabled = mediaItems.isNotEmpty(),
                onShuffle = { play(0, shuffle = true) },
                onPlay = { play(0) },
                leadingContent = {
                    if (mediaItems.isNotEmpty()) PlaylistDownloadIcon(songs = mediaItems.toImmutableList())
                }
            )
        }

        when {
            loaded == null && !loadFailed -> item(key = "loading") {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 32.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }

            rows.isEmpty() -> item(key = "empty") {
                BasicText(
                    text = stringResource(R.string.error_message),
                    style = typography.s.secondary.center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 24.dp)
                )
            }

            else -> itemsIndexed(items = rows, key = { _, row -> row.item.key }) { index, row ->
                val label = when (sort) {
                    SongSort.POPULAR -> if (row.popularity < Int.MAX_VALUE - 1000) "${row.popularity + 1}" else ""
                    SongSort.RELEASE -> releases?.let { ArtistCatalog.releaseOf(it, row.item)?.year?.toString() }.orEmpty()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.combinedClickable(
                        onLongClick = {
                            menuState.display {
                                NonQueuedMediaItemMenu(
                                    onDismiss = menuState::hide,
                                    mediaItem = row.item.asMediaItem
                                )
                            }
                        },
                        onClick = { play(index) }
                    )
                ) {
                    BasicText(
                        text = label,
                        style = typography.xs.semiBold.secondary.copy(textAlign = TextAlign.Center),
                        maxLines = 1,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .width(40.dp)
                    )
                    SongItem(
                        song = row.item,
                        thumbnailSize = Dimensions.thumbnails.song,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

}
