package app.vitune.android.models

import androidx.compose.runtime.Immutable

/** 首頁「你的熱門合輯」封面：某分類的一首收藏歌的封面（查詢結果，不是資料表）。 */
@Immutable
data class TagThumbnail(
    val tag: String,
    val thumbnailUrl: String
)

/** 首頁「你的熱門合輯」的歌手合輯：歌手與他在收藏裡有幾首歌（查詢結果，不是資料表）。 */
@Immutable
data class ArtistCount(
    val id: String,
    val name: String?,
    val thumbnailUrl: String?,
    val count: Int
)
