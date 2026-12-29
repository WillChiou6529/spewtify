package app.vitune.android.ui.screens.home

import app.vitune.android.tagging.TopMixes
import app.vitune.android.tagging.ForYouFeed
import app.vitune.providers.tags.ForYou
import app.vitune.android.utils.forcePlayAtIndex
import app.vitune.core.ui.utils.roundedShape
import androidx.compose.foundation.lazy.grid.itemsIndexed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.vitune.android.ui.components.themed.TopMixRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import app.vitune.android.tagging.Vibe
import app.vitune.android.tagging.catching
import app.vitune.android.ui.components.themed.VibeRow
import app.vitune.android.ui.components.themed.ArtistCircleRow
import app.vitune.android.ui.components.themed.ChartCardRow
import app.vitune.android.ui.components.themed.BigSquare
import app.vitune.android.ui.components.themed.BigSquareRow
import app.vitune.android.ui.components.themed.RadioCardRow
import app.vitune.providers.innertube.models.bodies.BrowseBody
import app.vitune.providers.innertube.requests.artistPage
import app.vitune.android.utils.bold
import androidx.compose.ui.unit.sp
import app.vitune.android.charts.ChartRegion
import app.vitune.android.charts.Charts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import app.vitune.android.ui.components.themed.Shortcut
import app.vitune.android.ui.components.themed.ShortcutGrid
import app.vitune.android.tagging.tagDisplayName
import app.vitune.android.utils.toast
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import app.vitune.android.tagging.DailyMixes
import app.vitune.android.ui.components.themed.DailyMixRow
import app.vitune.android.utils.forcePlayFromBeginning
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.vitune.android.Database
import app.vitune.android.LocalPlayerAwareWindowInsets
import app.vitune.android.LocalPlayerServiceBinder
import app.vitune.android.R
import app.vitune.android.models.Song
import app.vitune.android.preferences.DataPreferences
import app.vitune.android.query
import app.vitune.android.ui.components.LocalMenuState
import app.vitune.android.ui.components.ShimmerHost
import app.vitune.android.ui.components.themed.FloatingActionsContainerWithScrollToTop
import app.vitune.android.ui.components.themed.Header
import app.vitune.android.ui.components.themed.NonQueuedMediaItemMenu
import app.vitune.android.ui.components.themed.TextPlaceholder
import app.vitune.android.ui.items.AlbumItem
import app.vitune.android.ui.items.AlbumItemPlaceholder
import app.vitune.android.ui.items.ArtistItem
import app.vitune.android.ui.items.ArtistItemPlaceholder
import app.vitune.android.ui.items.PlaylistItem
import app.vitune.android.ui.items.PlaylistItemPlaceholder
import app.vitune.android.ui.items.SongItem
import app.vitune.android.ui.items.SongItemPlaceholder
import app.vitune.android.ui.screens.Route
import app.vitune.android.utils.asMediaItem
import app.vitune.android.utils.center
import app.vitune.android.utils.forcePlay
import app.vitune.android.utils.playingSong
import app.vitune.android.utils.rememberSnapLayoutInfo
import app.vitune.android.utils.secondary
import app.vitune.android.utils.semiBold
import app.vitune.compose.persist.persist
import app.vitune.core.ui.Dimensions
import app.vitune.core.ui.LocalAppearance
import app.vitune.core.ui.utils.isLandscape
import app.vitune.providers.innertube.Innertube
import app.vitune.providers.innertube.models.NavigationEndpoint
import app.vitune.providers.innertube.models.bodies.NextBody
import app.vitune.providers.innertube.requests.relatedPage
import kotlinx.coroutines.flow.distinctUntilChanged

@Route
@Composable
fun QuickPicks(
    onAlbumClick: (Innertube.AlbumItem) -> Unit,
    onArtistClick: (Innertube.ArtistItem) -> Unit,
    onPlaylistClick: (Innertube.PlaylistItem) -> Unit,
    onSearchClick: () -> Unit,
    onFavoritesClick: () -> Unit = {},
    onLocalPlaylistClick: (Long) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onTopMixClick: (String) -> Unit = {}
) {
    val (colorPalette, typography) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val windowInsets = LocalPlayerAwareWindowInsets.current
    val context = LocalContext.current

    // 按「重試」＋1：重抓推薦頁、排行榜、Daily Mix
    var retryKey by remember { mutableIntStateOf(0) }

    // Spewtify：頂部心情／情境小標籤選中的那個（null＝「所有」＝完整首頁）；切分頁回來還記得
    var selectedVibe by rememberSaveable { mutableStateOf<Vibe?>(null) }
    var loadingRadio by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    // Spewtify：每日 Mix（一天產生一次，存在 filesDir/daily_mix.json）
    // 初值用上次算好的（記憶體），切分頁回來不會先消失再出現、捲動位置不會被彈回上面
    val dailyMixes by produceState(initialValue = DailyMixes.lastLoaded, retryKey) {
        value = DailyMixes.load(context.applicationContext)
    }

    // Spewtify：你的熱門合輯（只查資料庫，不連網路；點了才產生歌單）
    val topMixes by produceState(initialValue = TopMixes.lastList, retryKey) {
        value = catching { TopMixes.list() }.getOrDefault(value)
    }

    // Spewtify：排行榜（台灣、全球、日韓美）與台灣熱門藝人，記憶體快取 1 小時
    val chartCards by produceState(initialValue = Charts.lastHomeCards, retryKey) {
        catching { Charts.homeCards(force = retryKey > 0) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { value = it }
    }
    val chartArtists by produceState(initialValue = Charts.peek(ChartRegion.TW)?.artists.orEmpty().take(20), retryKey) {
        catching { Charts.page(ChartRegion.TW, force = retryKey > 0)?.artists.orEmpty().take(20) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { value = it }
    }

    // Spewtify：Spotify 式首頁捷徑（收藏、Daily Mix、自己的播放清單、最近聽過的歌）
    val localPlaylists by remember { Database.playlistPreviewsByDateAddedDesc().distinctUntilChanged() }
        .collectAsState(initial = emptyList())
    val recentSongs by remember { Database.recentSongs(8).distinctUntilChanged() }
        .collectAsState(initial = emptyList())
    val favoritesTitle = stringResource(R.string.liked_songs)
    val mixFormat = stringResource(R.string.format_daily_mix)
    val shortcuts = buildList {
        add(
            Shortcut(
                key = "favorites", title = favoritesTitle, thumbnailUrl = null,
                icon = R.drawable.heart, gradient = 0xFF4527A0 to 0xFF8FA6E8, onClick = onFavoritesClick
            )
        )
        dailyMixes.take(2).forEach { mix ->
            add(
                Shortcut(
                    key = "mix:${mix.tag}",
                    title = mixFormat.format(tagDisplayName(mix.tag)),
                    thumbnailUrl = mix.songs.firstOrNull()?.thumbnailUrl,
                    icon = R.drawable.sparkles,
                    onClick = {
                        binder?.stopRadio()
                        binder?.player?.forcePlayFromBeginning(mix.songs.map { it.toSong().asMediaItem })
                    }
                )
            )
        }
        localPlaylists.take(2).forEach { playlist ->
            add(
                Shortcut(
                    key = "playlist:${playlist.id}",
                    title = playlist.name,
                    thumbnailUrl = playlist.thumbnail,
                    icon = R.drawable.playlist,
                    onClick = { onLocalPlaylistClick(playlist.id) }
                )
            )
        }
        recentSongs.forEach { song ->
            if (size >= 8) return@forEach
            add(
                Shortcut(
                    key = "song:${song.id}",
                    title = song.title,
                    thumbnailUrl = song.thumbnailUrl,
                    icon = R.drawable.musical_notes,
                    onClick = {
                        val mediaItem = song.asMediaItem
                        binder?.stopRadio()
                        binder?.player?.forcePlay(mediaItem)
                        binder?.setupRadio(NavigationEndpoint.Endpoint.Watch(videoId = mediaItem.mediaId))
                    }
                )
            )
        }
    }

    // Spewtify：為你推薦（依聽歌時間算曲風偏好，只推沒聽過的歌；一天一批，「換一批」重抽）
    var forYou by remember { mutableStateOf(ForYouFeed.lastLoaded) }
    var forYouLoading by remember { mutableStateOf(false) }
    var forYouRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(retryKey, forYouRefresh) {
        forYouLoading = true
        val result = catching { ForYouFeed.load(context.applicationContext, refresh = forYouRefresh > 0) }.getOrNull()
        when {
            result == null -> if (forYouRefresh == 0) forYou = emptyList() // 資料太少：改顯示「開始聆聽」
            result.isNotEmpty() -> forYou = result
            forYouRefresh > 0 -> context.toast(R.string.top_mix_refresh_failed)
        }
        forYouLoading = false
    }
    val forYouMediaItems = remember(forYou) { forYou.map { it.song.toSong().asMediaItem } }
    // 「開始聆聽」（資料太少時的備案）也不放聽過的歌
    val heardIds by produceState(initialValue = emptySet<String>(), retryKey) {
        value = withContext(Dispatchers.IO) {
            catching { Database.heardOrExcludedIds(ForYou.HEARD_MS).toHashSet() }.getOrDefault(value)
        }
    }

    var trending by persist<Song?>("home/trending")

    var relatedPageResult by persist<Result<Innertube.RelatedPage?>?>(tag = "home/relatedPageResult")

    LaunchedEffect(relatedPageResult, DataPreferences.shouldCacheQuickPicks) {
        if (DataPreferences.shouldCacheQuickPicks)
            relatedPageResult?.getOrNull()?.let { DataPreferences.cachedQuickPicks = it }
        else DataPreferences.cachedQuickPicks = Innertube.RelatedPage()
    }

    LaunchedEffect(DataPreferences.quickPicksSource, retryKey) {
        if (
            DataPreferences.shouldCacheQuickPicks && !DataPreferences.cachedQuickPicks.let {
                it.albums.isNullOrEmpty() &&
                    it.artists.isNullOrEmpty() &&
                    it.playlists.isNullOrEmpty() &&
                    it.songs.isNullOrEmpty()
            }
        ) relatedPageResult = Result.success(DataPreferences.cachedQuickPicks)

        suspend fun handleSong(song: Song?) {
            if (relatedPageResult == null || trending?.id != song?.id) relatedPageResult =
                Innertube.relatedPage(
                    body = NextBody(videoId = (song?.id ?: "J7p4bzqLvCw"))
                )
            trending = song
        }

        when (DataPreferences.quickPicksSource) {
            DataPreferences.QuickPicksSource.Trending ->
                Database
                    .trending()
                    .distinctUntilChanged()
                    .collect { handleSong(it.firstOrNull()) }

            DataPreferences.QuickPicksSource.LastInteraction ->
                Database
                    .events()
                    .distinctUntilChanged()
                    .collect { handleSong(it.firstOrNull()?.song) }
        }
    }

    val scrollState = rememberScrollState()
    val quickPicksLazyGridState = rememberLazyGridState()

    val endPaddingValues = windowInsets.only(WindowInsetsSides.End).asPaddingValues()

    val sectionTextModifier = Modifier
        .padding(horizontal = 16.dp)
        .padding(top = 28.dp, bottom = 12.dp)
        .padding(endPaddingValues)
    // Spotify 區塊標題：大、粗
    val sectionTitleStyle = typography.l.bold.copy(fontSize = 22.sp, color = colorPalette.text)

    val [currentMediaId, playing] = playingSong(binder)

    BoxWithConstraints {
        val quickPicksLazyGridItemWidthFactor =
            if (isLandscape && maxWidth * 0.475f >= 320.dp) 0.475f else 0.75f

        val snapLayoutInfoProvider = rememberSnapLayoutInfo(
            lazyGridState = quickPicksLazyGridState,
            positionInLayout = { layoutSize, itemSize ->
                (layoutSize * quickPicksLazyGridItemWidthFactor / 2f - itemSize / 2f)
            }
        )

        val itemInHorizontalGridWidth = maxWidth * quickPicksLazyGridItemWidthFactor

        Column(
            modifier = Modifier
                .background(colorPalette.background0)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    windowInsets
                        .only(WindowInsetsSides.Vertical)
                        .asPaddingValues()
                )
        ) {
            // 頂部：設定（Spotify 頭像的位置）＋心情／情境標籤（Spotify「所有／音樂」標籤列的位置）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(endPaddingValues)
                    .padding(top = 12.dp, bottom = 16.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(start = 16.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colorPalette.background2)
                        .clickable(onClick = onSettingsClick)
                ) {
                    Image(
                        painter = painterResource(R.drawable.settings),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(colorPalette.text),
                        modifier = Modifier.size(20.dp)
                    )
                }
                VibeRow(
                    selected = selectedVibe,
                    onSelect = { selectedVibe = it },
                    modifier = Modifier.weight(1f)
                )
            }

            val vibe = selectedVibe
            if (vibe != null) VibeHome(
                vibe = vibe,
                onPlaylistClick = onPlaylistClick,
                contentPadding = endPaddingValues
            ) else {
                ShortcutGrid(shortcuts = shortcuts, contentPadding = endPaddingValues)

                // 推薦頁（開始聆聽、熱門專輯、相似藝人、推薦播放清單）失敗時，排行榜／熱門藝人／電台／Daily Mix 照樣顯示
                if (forYou.isNotEmpty()) {
                    BasicText(
                        text = stringResource(R.string.for_you_subtitle),
                        style = typography.xs.secondary,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 24.dp)
                            .padding(endPaddingValues)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 2.dp, bottom = 8.dp)
                            .padding(endPaddingValues)
                    ) {
                        BasicText(
                            text = stringResource(R.string.for_you_title),
                            style = sectionTitleStyle,
                            modifier = Modifier.weight(1f)
                        )
                        BasicText(
                            text = stringResource(R.string.top_mix_refresh),
                            style = typography.xs.semiBold.copy(
                                color = if (forYouLoading) colorPalette.textDisabled else colorPalette.text
                            ),
                            modifier = Modifier
                                .clip(18.dp.roundedShape)
                                .background(colorPalette.background2)
                                .clickable(enabled = !forYouLoading) { forYouRefresh++ }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                    val exploreLabel = stringResource(R.string.for_you_explore)
                    LazyHorizontalGrid(
                        state = quickPicksLazyGridState,
                        rows = GridCells.Fixed(3),
                        flingBehavior = rememberSnapFlingBehavior(snapLayoutInfoProvider),
                        contentPadding = endPaddingValues,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((Dimensions.thumbnails.song + Dimensions.items.verticalPadding * 2) * 3)
                    ) {
                        itemsIndexed(items = forYou, key = { _, item -> item.song.id }) { index, item ->
                            val song = remember(item) { item.song.toSong() }
                            SongItem(
                                song = song,
                                thumbnailSize = Dimensions.thumbnails.song,
                                modifier = Modifier
                                    .combinedClickable(
                                        onLongClick = {
                                            menuState.display {
                                                NonQueuedMediaItemMenu(
                                                    onDismiss = menuState::hide,
                                                    mediaItem = forYouMediaItems[index]
                                                )
                                            }
                                        },
                                        onClick = {
                                            // 整批 30 首當播放佇列，從點的那首開始
                                            binder?.stopRadio()
                                            binder?.player?.forcePlayAtIndex(forYouMediaItems, index)
                                        }
                                    )
                                    .animateItem(fadeInSpec = null, fadeOutSpec = null)
                                    .width(itemInHorizontalGridWidth),
                                trailingContent = {
                                    BasicText(
                                        text = tagDisplayName(item.tag).let {
                                            if (item.explore) "$exploreLabel·$it" else it
                                        },
                                        style = typography.xxs.secondary,
                                        maxLines = 1
                                    )
                                },
                                showDuration = false,
                                isPlaying = playing && currentMediaId == song.id
                            )
                        }
                    }
                }

                val related = relatedPageResult?.getOrNull()
                if (related != null) {
                    if (forYou.isEmpty()) BasicText(
                        text = stringResource(R.string.home_start_listening_subtitle),
                        style = typography.xs.secondary,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 24.dp)
                            .padding(endPaddingValues)
                    )
                    if (forYou.isEmpty()) {
                    BasicText(
                        text = stringResource(R.string.home_start_listening),
                        style = sectionTitleStyle,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(top = 2.dp, bottom = 8.dp)
                            .padding(endPaddingValues)
                    )
                    LazyHorizontalGrid(
                        state = quickPicksLazyGridState,
                        rows = GridCells.Fixed(3),
                        flingBehavior = rememberSnapFlingBehavior(snapLayoutInfoProvider),
                        contentPadding = endPaddingValues,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((Dimensions.thumbnails.song + Dimensions.items.verticalPadding * 2) * 3)
                    ) {
                        items(
                            items = related.songs.orEmpty().filter { it.key !in heardIds },
                            key = Innertube.SongItem::key
                        ) { song ->
                            SongItem(
                                song = song,
                                thumbnailSize = Dimensions.thumbnails.song,
                                modifier = Modifier
                                    .combinedClickable(
                                        onLongClick = {
                                            menuState.display {
                                                NonQueuedMediaItemMenu(
                                                    onDismiss = menuState::hide,
                                                    mediaItem = song.asMediaItem
                                                )
                                            }
                                        },
                                        onClick = {
                                            val mediaItem = song.asMediaItem
                                            binder?.stopRadio()
                                            binder?.player?.forcePlay(mediaItem)
                                            binder?.setupRadio(
                                                NavigationEndpoint.Endpoint.Watch(videoId = mediaItem.mediaId)
                                            )
                                        }
                                    )
                                    .animateItem(fadeInSpec = null, fadeOutSpec = null)
                                    .width(itemInHorizontalGridWidth),
                                showDuration = false,
                                isPlaying = playing && currentMediaId == song.key
                            )
                        }
                    }
                    }

                    // Spotify 順序：開始聆聽 → 熱門專輯和單曲（大方卡）→ 排行榜 → 熱門藝人 → 為你打造
                    related.albums?.takeIf { it.isNotEmpty() }?.let { albums ->
                        BasicText(
                            text = stringResource(R.string.popular_albums_and_singles),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        BigSquareRow(
                            items = albums.map {
                                BigSquare(
                                    key = it.key,
                                    thumbnailUrl = it.thumbnail?.url,
                                    title = it.info?.name.orEmpty(),
                                    subtitle = it.authors?.joinToString(", ") { a -> a.name.orEmpty() }
                                )
                            },
                            onClick = { index -> albums.getOrNull(index)?.let(onAlbumClick) },
                            contentPadding = endPaddingValues
                        )
                    }
                } else if (relatedPageResult?.exceptionOrNull() != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(all = 16.dp)
                    ) {
                        BasicText(
                            text = stringResource(R.string.error_message),
                            style = typography.s.secondary.center
                        )
                        BasicText(
                            text = stringResource(R.string.retry),
                            style = typography.s.semiBold.copy(color = Color.Black),
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1ED760))
                                .clickable {
                                    relatedPageResult = null
                                    retryKey++
                                }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                } else ShimmerHost {
                    repeat(4) {
                        SongItemPlaceholder(thumbnailSize = Dimensions.thumbnails.song)
                    }
                    TextPlaceholder(modifier = sectionTextModifier)
                    Row {
                        repeat(2) {
                            AlbumItemPlaceholder(
                                thumbnailSize = Dimensions.thumbnails.album,
                                alternative = true
                            )
                        }
                    }
                }

                    if (chartCards.isNotEmpty()) {
                        BasicText(
                            text = stringResource(R.string.charts),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        ChartCardRow(
                            cards = chartCards,
                            onClick = onPlaylistClick,
                            contentPadding = endPaddingValues
                        )
                    }

                    if (chartArtists.isNotEmpty()) {
                        BasicText(
                            text = stringResource(R.string.popular_artists),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        ArtistCircleRow(
                            artists = chartArtists,
                            onClick = onArtistClick,
                            contentPadding = endPaddingValues
                        )
                    }

                    // 熱門電台：點了抓藝人頁的電台入口，直接開播
                    if (chartArtists.isNotEmpty()) {
                        BasicText(
                            text = stringResource(R.string.popular_radio),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        RadioCardRow(
                            artists = chartArtists.take(12),
                            loadingKey = loadingRadio,
                            onClick = { artist ->
                                loadingRadio = artist.key
                                coroutineScope.launch {
                                    val endpoint = try {
                                        catching {
                                            Innertube.artistPage(BrowseBody(browseId = artist.key))?.getOrNull()?.radioEndpoint
                                        }.getOrNull()
                                    } finally {
                                        loadingRadio = null
                                    }
                                    if (endpoint == null) {
                                        context.toast(context.getString(R.string.radio_failed))
                                        return@launch
                                    }
                                    binder?.stopRadio()
                                    binder?.playRadio(endpoint)
                                }
                            },
                            contentPadding = endPaddingValues
                        )
                    }

                    if (dailyMixes.isNotEmpty()) {
                        BasicText(
                            text = stringResource(R.string.daily_mixes),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        DailyMixRow(
                            mixes = dailyMixes,
                            contentPadding = endPaddingValues,
                            onClick = { mix ->
                                binder?.stopRadio()
                                binder?.player?.forcePlayFromBeginning(mix.songs.map { it.toSong().asMediaItem })
                            }
                        )
                    }

                    if (topMixes.isNotEmpty()) {
                        BasicText(
                            text = stringResource(R.string.top_mixes),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )
                        // 點合輯先開清單頁（看得到有哪些歌），在清單頁按播放才播
                        TopMixRow(
                            mixes = topMixes,
                            contentPadding = endPaddingValues,
                            onClick = { mix -> onTopMixClick(mix.id) }
                        )
                    }

                    related?.artists?.takeIf { it.isNotEmpty() }?.let { artists ->
                        BasicText(
                            text = stringResource(R.string.similar_artists),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )

                        LazyRow(contentPadding = endPaddingValues) {
                            items(
                                items = artists,
                                key = Innertube.ArtistItem::key
                            ) { artist ->
                                ArtistItem(
                                    artist = artist,
                                    thumbnailSize = Dimensions.thumbnails.artist,
                                    alternative = true,
                                    modifier = Modifier.clickable { onArtistClick(artist) }
                                )
                            }
                        }
                    }

                    related?.playlists?.takeIf { it.isNotEmpty() }?.let { playlists ->
                        BasicText(
                            text = stringResource(R.string.recommended_playlists),
                            style = sectionTitleStyle,
                            modifier = sectionTextModifier
                        )

                        LazyRow(contentPadding = endPaddingValues) {
                            items(
                                items = playlists,
                                key = Innertube.PlaylistItem::key
                            ) { playlist ->
                                PlaylistItem(
                                    playlist = playlist,
                                    thumbnailSize = Dimensions.thumbnails.playlist,
                                    alternative = true,
                                    modifier = Modifier.clickable { onPlaylistClick(playlist) }
                                )
                            }
                        }
                    }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        FloatingActionsContainerWithScrollToTop(
            scrollState = scrollState,
            icon = R.drawable.search,
            onClick = onSearchClick
        )
    }
}
