package app.vitune.android.models

import androidx.compose.runtime.Immutable

/** 「為你推薦」算偏好用：一筆播放紀錄（Event 表的查詢結果，不是資料表）。 */
@Immutable
data class PlayEventRow(
    val songId: String,
    val timestamp: Long,
    val playTime: Long
)
