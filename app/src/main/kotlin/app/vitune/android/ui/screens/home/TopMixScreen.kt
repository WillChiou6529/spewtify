package app.vitune.android.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vitune.android.LocalPlayerAwareWindowInsets
import app.vitune.android.LocalPlayerServiceBinder
import app.vitune.android.R
import app.vitune.android.tagging.MixKind
import app.vitune.android.tagging.TopMixes
import app.vitune.android.tagging.catching
import app.vitune.android.ui.components.LocalMenuState
import app.vitune.android.ui.components.themed.CircularProgressIndicator
import app.vitune.android.ui.components.themed.NonQueuedMediaItemMenu
import app.vitune.android.ui.components.themed.PlaylistMosaic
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
import app.vitune.android.utils.thumbnail
import app.vitune.android.utils.toast
import app.vitune.compose.routing.RouteHandler
import app.vitune.core.ui.Dimensions
import app.vitune.core.ui.LocalAppearance
import app.vitune.core.ui.utils.px
import app.vitune.core.ui.utils.roundedShape
import coil3.compose.AsyncImage
import kotlinx.collections.immutable.toImmutableList

private val Cover = 220.dp

/**
 * 「你的熱門合輯」點進來的清單頁（像 Spotify 的合輯頁）：封面、名稱、↓下載＋隨機＋綠色播放鍵，下面列出歌；
 * 點某一首就從那首開始播。內容產生一次後會記住（回上一頁再進來一樣），按「換一批」才重新產生。
 */
@Route
@Composable
fun TopMixScreen(mixId: String) {
    RouteHandler {
        GlobalRoutes()

        Content {
            Scaffold(
                key = "topmix",
                topIconButtonId = R.drawable.chevron_back,
                onTopIconButtonClick = pop,
                tabIndex = 0,
                onTabChange = { },
                tabColumnContent = {
                    tab(0, R.string.top_mixes, R.drawable.musical_notes)
                }
            ) {
                TopMixContent(mixId = mixId)
            }
        }
    }
}

@Composable
private fun TopMixContent(mixId: String) {
    val (colorPalette, typography) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val insets = LocalPlayerAwareWindowInsets.current
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // App 被系統關掉後還原到這頁時 lastList 是空的：找不到就重新產生清單再找
    val mix by produceState(initialValue = TopMixes.find(mixId), mixId) {
        if (value == null) value = catching { TopMixes.list().firstOrNull { it.id == mixId } }.getOrNull()
    }

    // 不用 rememberSaveable：旋轉／深淺色切換後不會整份重抓（有記憶體快取就直接用）
    var reloadKey by remember { mutableIntStateOf(0) }
    var content by remember(mixId) { mutableStateOf(TopMixes.cachedContent(mixId)) }
    var loading by remember(mixId) { mutableStateOf(content == null) }
    var failed by remember(mixId) { mutableStateOf(false) }

    LaunchedEffect(mixId, reloadKey) {
        if (reloadKey == 0 && content != null) return@LaunchedEffect
        val refresh = reloadKey > 0
        val old = content
        loading = true
        val result = catching { TopMixes.content(mixId, refresh = refresh) }.getOrNull()
        if (result != null && result.songs.isNotEmpty()) {
            content = result
            failed = false
            if (refresh) listState.animateScrollToItem(0)
        } else if (old != null) {
            // 換一批失敗：保留原本的清單
            context.toast(R.string.top_mix_refresh_failed)
        } else {
            content = result
            failed = result == null
        }
        loading = false
    }

    val songs = content?.songs.orEmpty()
    val mediaItems = remember(songs) { songs.map { it.toSong().asMediaItem } }
    val downloadItems = remember(mediaItems) { mediaItems.toImmutableList() }

    fun play(index: Int, shuffle: Boolean = false) {
        if (mediaItems.isEmpty()) return
        binder?.stopRadio()
        if (shuffle) binder?.player?.forcePlayAtIndex(mediaItems.shuffled(), 0)
        else binder?.player?.forcePlayAtIndex(mediaItems, index)
        // 歌手合輯：清單播完接這位歌手的電台
        content?.radio?.let { binder?.setupRadio(it) }
    }

    LazyColumn(
        state = listState,
        contentPadding = insets.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal).asPaddingValues(),
        modifier = Modifier
            .background(colorPalette.background0)
            .fillMaxSize()
    ) {
        item(key = "cover") {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                val artistPhoto = mix?.takeIf { it.kind == MixKind.ARTIST }?.artistThumbnail
                if (artistPhoto != null) AsyncImage(
                    model = artistPhoto.thumbnail(Cover.px),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(Cover)
                        .clip(8.dp.roundedShape)
                        .background(colorPalette.background2)
                ) else PlaylistMosaic(
                    urls = (mix?.ownCovers?.takeIf { it.size >= 4 } ?: songs.mapNotNull { it.thumbnailUrl }).take(4),
                    size = Cover,
                    modifier = Modifier.clip(8.dp.roundedShape)
                )
            }
        }

        item(key = "title") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 16.dp)
            ) {
                BasicText(
                    text = stringResource(R.string.format_top_mix, mix?.name.orEmpty()),
                    style = typography.xxl.bold.copy(fontSize = 26.sp, color = colorPalette.text),
                    maxLines = 2
                )
                BasicText(
                    text = content?.takeIf { !loading }?.let {
                        stringResource(R.string.format_top_mix_count, it.songs.size, it.ownCount)
                    } ?: if (loading) stringResource(R.string.top_mix_generating) else "",
                    style = typography.xs.secondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
                // 曲風／心情／年代合輯可以換一批（重新抽官方歌單、重新洗牌）；歌手合輯不行
                if (mix?.let { it.kind != MixKind.ARTIST } == true && content != null) BasicText(
                    text = stringResource(R.string.top_mix_refresh),
                    style = typography.xs.semiBold.copy(color = colorPalette.text),
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .clip(18.dp.roundedShape)
                        .background(colorPalette.background2)
                        .clickable(enabled = !loading) { reloadKey++ }
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                )
            }
        }

        item(key = "play") {
            SpotifyPlayRow(
                enabled = mediaItems.isNotEmpty(),
                onShuffle = { play(0, shuffle = true) },
                onPlay = { play(0) },
                leadingContent = {
                    if (mediaItems.isNotEmpty()) PlaylistDownloadIcon(songs = downloadItems)
                }
            )
        }

        when {
            content == null && loading -> item(key = "loading") {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 32.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }

            mediaItems.isEmpty() -> item(key = "empty") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 24.dp)
                ) {
                    BasicText(
                        text = stringResource(if (failed) R.string.error_message else R.string.vibe_empty),
                        style = typography.s.secondary.center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BasicText(
                        text = stringResource(R.string.retry),
                        style = typography.xs.semiBold.copy(color = colorPalette.text),
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .clip(18.dp.roundedShape)
                            .background(colorPalette.background2)
                            .clickable(enabled = !loading) { reloadKey++ }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }

            else -> itemsIndexed(items = mediaItems, key = { index, item -> "$index:${item.mediaId}" }) { index, item ->
                SongItem(
                    song = item,
                    thumbnailSize = Dimensions.thumbnails.song,
                    modifier = Modifier.combinedClickable(
                        onLongClick = {
                            menuState.display {
                                NonQueuedMediaItemMenu(
                                    onDismiss = menuState::hide,
                                    mediaItem = item
                                )
                            }
                        },
                        onClick = { play(index) }
                    )
                )
            }
        }

    }
}
