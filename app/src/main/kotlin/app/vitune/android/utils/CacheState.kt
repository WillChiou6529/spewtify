package app.vitune.android.utils

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.vitune.android.ui.components.themed.ConfirmationDialog
import app.vitune.android.service.isFullyCached
import app.vitune.android.service.PinnedDownloads
import androidx.compose.ui.graphics.Color
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAll
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import app.vitune.android.Database
import app.vitune.android.LocalPlayerServiceBinder
import app.vitune.android.R
import app.vitune.android.models.Format
import app.vitune.android.service.LOCAL_KEY_PREFIX
import app.vitune.android.service.PlayerService
import app.vitune.android.service.PrecacheService
import app.vitune.android.service.downloadState
import app.vitune.android.ui.components.themed.CircularProgressIndicator
import app.vitune.android.ui.components.themed.HeaderIconButton
import app.vitune.core.ui.LocalAppearance
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

@OptIn(UnstableApi::class)
@Composable
fun PlaylistDownloadIcon(
    songs: ImmutableList<MediaItem>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val binder = LocalPlayerServiceBinder.current
    val (colorPalette) = LocalAppearance.current

    val isDownloading by downloadState.collectAsState()
    val pinned by PinnedDownloads.state.collectAsState()
    val ids = remember(songs) { songs.map { it.mediaId }.filterNot { it.startsWith(LOCAL_KEY_PREFIX) } }
    // 全是手機裡的歌：本來就能離線播，不用下載鈕
    if (ids.isEmpty()) return

    // 全部下載好＝都按過下載＋整首都在快取裡（背景一次算，不要每首一個資料庫監聽）
    val allDownloaded by produceState(initialValue = false, ids, pinned, isDownloading, binder) {
        value = ids.all { it in pinned } && withContext(Dispatchers.IO) {
            val cache = binder?.cache ?: return@withContext false
            ids.all { id -> runCatching { cache.isFullyCached(id, Database.contentLengthNow(id)) }.getOrDefault(false) }
        }
    }
    var confirmRemove by remember { mutableStateOf(false) }

    val description = stringResource(if (allDownloaded) R.string.downloaded_tap_to_remove else R.string.download_songs)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .semantics { contentDescription = description }
    ) {
        AnimatedContent(
            targetState = isDownloading to allDownloaded,
            label = "",
            transitionSpec = { fadeIn() togetherWith fadeOut() }
        ) { (downloading, downloaded) ->
            // Spewtify：像 Spotify——全部下載好是綠色 ✓（再按一次會先確認再取消），否則是 ↓
            when {
                downloading -> CircularProgressIndicator(modifier = Modifier.size(22.dp))

                downloaded -> HeaderIconButton(
                    icon = R.drawable.check_circle,
                    color = Color(0xFF1ED760),
                    onClick = { confirmRemove = true }
                )

                else -> HeaderIconButton(
                    icon = R.drawable.download,
                    color = colorPalette.text,
                    onClick = {
                        // 先一次記下整批（只寫一次檔），再排下載
                        PinnedDownloads.init(context.applicationContext)
                        PinnedDownloads.pin(ids)
                        songs.forEach {
                            PrecacheService.scheduleCache(context.applicationContext, it, pin = false)
                        }
                    }
                )
            }
        }
    }

    if (confirmRemove) ConfirmationDialog(
        text = stringResource(R.string.confirm_remove_download, ids.size),
        onDismiss = { confirmRemove = false },
        onConfirm = {
            PinnedDownloads.unpin(ids)
            context.toast(context.getString(R.string.download_removed))
        }
    )
}

@OptIn(UnstableApi::class)
@Composable
fun isCached(
    mediaId: String,
    key: Any? = Unit,
    binder: PlayerService.Binder? = LocalPlayerServiceBinder.current
): Boolean {
    if (mediaId.startsWith(LOCAL_KEY_PREFIX)) return true

    var format: Format? by remember { mutableStateOf(null) }

    LaunchedEffect(mediaId, key) {
        Database
            .format(mediaId)
            .distinctUntilChanged()
            .collect { format = it }
    }

    return remember(mediaId, binder, format, key) {
        format?.contentLength?.let { len ->
            binder?.cache?.isCached(mediaId, 0, len)
        } ?: false
    }
}

@OptIn(UnstableApi::class)
class ConditionalCacheDataSourceFactory(
    private val cacheDataSourceFactory: CacheDataSource.Factory,
    private val upstreamDataSourceFactory: DataSource.Factory,
    private val shouldCache: (DataSpec) -> Boolean
) : DataSource.Factory {
    init {
        cacheDataSourceFactory.setUpstreamDataSourceFactory(upstreamDataSourceFactory)
    }

    override fun createDataSource() = object : DataSource {
        private lateinit var selectedFactory: DataSource.Factory
        private val transferListeners = mutableListOf<TransferListener>()

        private fun createSource(factory: DataSource.Factory = selectedFactory) =
            factory.createDataSource().apply {
                transferListeners.forEach { addTransferListener(it) }
            }

        private val open = AtomicBoolean(false)
        private var source by object : ReadWriteProperty<Any?, DataSource> {
            var s: DataSource? = null

            override fun getValue(thisRef: Any?, property: KProperty<*>) = s ?: run {
                val newSource = runCatching {
                    createSource()
                }.getOrElse {
                    if (it is UninitializedPropertyAccessException) throw PlaybackException(
                        /* message = */ "Illegal access of data source methods before calling open()",
                        /* cause = */ it,
                        /* errorCode = */ PlaybackException.ERROR_CODE_UNSPECIFIED
                    ) else throw it
                }
                s = newSource
                newSource
            }

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: DataSource) {
                s = value
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) =
            source.read(buffer, offset, length)

        override fun addTransferListener(transferListener: TransferListener) {
            if (::selectedFactory.isInitialized) source.addTransferListener(transferListener)

            transferListeners += transferListener
        }

        override fun open(dataSpec: DataSpec): Long {
            selectedFactory =
                if (shouldCache(dataSpec)) cacheDataSourceFactory else upstreamDataSourceFactory

            return runCatching {
                // Source is still considered 'open' even when an error occurs. See DataSource::close
                open.set(true)
                source.open(dataSpec)
            }.getOrElse {
                if (it is ReadOnlyException) {
                    source = createSource(upstreamDataSourceFactory)
                    source.open(dataSpec)
                } else throw it
            }
        }

        override fun getUri() = if (open.get()) source.uri else null
        override fun close() = if (open.compareAndSet(true, false)) {
            source.close()
        } else Unit
    }
}
