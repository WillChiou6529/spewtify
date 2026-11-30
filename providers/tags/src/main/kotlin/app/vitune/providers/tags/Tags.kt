package app.vitune.providers.tags

/**
 * Spewtify 的標準分類。曲風（GENRE）與心情（MOOD）各一組固定 id，
 * 不管來源是 YouTube Music 官方分類名稱還是 Last.fm 標籤，都先正規化成這裡的 id 再存進資料庫。
 */
/** 曲風、心情、年代（年代只看官方年代歌單與 Last.fm，不靠歌手推估：同一位歌手會跨很多年代） */
enum class TagKind { GENRE, MOOD, DECADE }

enum class Tag(
    val id: String,
    val kind: TagKind,
    val zhName: String,
    val enName: String,
    aliases: List<String>
) {
    // ---- 曲風 ----
    CPOP("cpop", TagKind.GENRE, "華語", "C-Pop", listOf(
        "mandopop", "mandopop & cantopop", "c-pop", "cpop", "chinese", "chinese pop",
        "taiwanese", "taiwan", "taiwan music", "華語", "中文", "國語", "華語流行"
    )),
    // Spewtify v3：台語、粵語從華語拆出來（各有自己的合輯）
    TAIWANESE("taiwanese", TagKind.GENRE, "台語", "Taiwanese", listOf(
        "hokkien", "taiwanese hokkien", "minnan", "台語", "台語歌", "台語流行", "閩南語", "台語金曲"
    )),
    CANTOPOP("cantopop", TagKind.GENRE, "粵語", "Cantopop", listOf(
        "cantopop", "canto-pop", "cantonese", "hong kong", "hong kong music", "粵語", "廣東話", "港樂"
    )),
    JPOP("jpop", TagKind.GENRE, "日語", "J-Pop", listOf(
        "j-pop", "jpop", "japanese", "anime", "j-rock", "jrock", "city pop", "vocaloid", "anisong", "日語", "日文"
    )),
    KPOP("kpop", TagKind.GENRE, "韓語", "K-Pop", listOf(
        "k-pop", "kpop", "korean", "k-indie", "k-ballad", "k-rap", "韓語", "韓文"
    )),
    LOFI("lofi", TagKind.GENRE, "Lo-fi", "Lo-fi", listOf(
        "lofi", "lo-fi", "lo fi", "chillhop", "lofi hip hop", "lo-fi beats", "jazzhop", "jazz hop"
    )),
    HIPHOP("hiphop", TagKind.GENRE, "嘻哈", "Hip-hop", listOf(
        "hip-hop", "hip hop", "hiphop", "rap", "trap", "hip-hop & rap", "drill", "嘻哈", "饒舌"
    )),
    RNB("rnb", TagKind.GENRE, "R&B", "R&B", listOf(
        "r&b", "rnb", "r and b", "r&b & soul", "soul", "neo-soul", "neo soul", "funk", "contemporary r&b"
    )),
    METAL("metal", TagKind.GENRE, "金屬", "Metal", listOf(
        "metal", "heavy metal", "metalcore", "death metal", "black metal", "nu metal", "thrash metal"
    )),
    INDIE("indie", TagKind.GENRE, "獨立", "Indie", listOf(
        "indie", "indie & alternative", "alternative", "indie pop", "indie rock", "indie folk",
        "shoegaze", "dream pop", "bedroom pop", "獨立"
    )),
    ROCK("rock", TagKind.GENRE, "搖滾", "Rock", listOf(
        "rock", "alternative rock", "hard rock", "classic rock", "punk", "pop punk", "punk rock",
        "post-rock", "rock & roll", "rock and roll", "grunge", "搖滾"
    )),
    ELECTRONIC("electronic", TagKind.GENRE, "電子", "Electronic", listOf(
        "electronic", "dance & electronic", "edm", "house", "techno", "trance", "dubstep",
        "drum and bass", "dnb", "electro", "future bass", "dance", "electronica", "電子"
    )),
    JAZZ("jazz", TagKind.GENRE, "爵士", "Jazz", listOf(
        "jazz", "smooth jazz", "bossa nova", "swing", "vocal jazz", "爵士"
    )),
    CLASSICAL("classical", TagKind.GENRE, "古典", "Classical", listOf(
        "classical", "piano", "orchestral", "instrumental", "neoclassical", "neo-classical", "古典", "鋼琴"
    )),
    FOLK("folk", TagKind.GENRE, "民謠", "Folk", listOf(
        "folk", "folk & acoustic", "acoustic", "singer-songwriter", "民謠"
    )),
    COUNTRY("country", TagKind.GENRE, "鄉村", "Country", listOf(
        "country", "country & americana", "americana", "bluegrass", "country pop", "鄉村"
    )),
    SOUNDTRACK("soundtrack", TagKind.GENRE, "原聲帶", "Soundtrack", listOf(
        "soundtrack", "soundtracks", "soundtracks & musicals", "ost", "film score", "score",
        "musical", "musicals", "game music", "video game music", "原聲帶"
    )),
    BALLAD("ballad", TagKind.GENRE, "抒情", "Ballad", listOf(
        "ballad", "ballads", "power ballad", "抒情"
    )),
    LATIN("latin", TagKind.GENRE, "拉丁", "Latin", listOf(
        "latin", "reggaeton", "latin pop", "salsa", "bachata", "latin music"
    )),
    REGGAE("reggae", TagKind.GENRE, "雷鬼", "Reggae", listOf(
        "reggae", "reggae & caribbean", "dancehall", "ska"
    )),
    BLUES("blues", TagKind.GENRE, "藍調", "Blues", listOf(
        "blues", "blues rock", "藍調"
    )),
    POP("pop", TagKind.GENRE, "流行", "Pop", listOf(
        "pop", "pop music", "dance pop", "synthpop", "synth-pop", "electropop", "teen pop", "流行"
    )),
    SOFT_POP("softpop", TagKind.GENRE, "軟式流行", "Soft pop", listOf(
        "soft pop", "soft rock", "lite pop", "adult contemporary", "軟式流行", "輕流行"
    )),
    CLASSIC("classic", TagKind.GENRE, "經典", "Classics", listOf(
        "oldies", "golden oldies", "classic hits", "evergreen", "經典", "經典老歌", "老歌", "懷舊"
    )),

    // ---- 心情 ----
    CHILL("chill", TagKind.MOOD, "放鬆", "Chill", listOf(
        "chill", "chillout", "chill out", "relax", "relaxing", "calm", "mellow", "easy listening",
        "ambient", "放鬆"
    )),
    ENERGY("energy", TagKind.MOOD, "提神", "Energy", listOf(
        "energy boosters", "energy booster", "energetic", "energy", "energize", "upbeat", "hype", "提神"
    )),
    FEEL_GOOD("feelgood", TagKind.MOOD, "心情好", "Feel good", listOf(
        "feel good", "feel-good", "feelgood", "happy", "uplifting", "fun", "summer", "快樂"
    )),
    FOCUS("focus", TagKind.MOOD, "專注", "Focus", listOf(
        "focus", "study", "studying", "concentration", "reading", "專注", "讀書"
    )),
    PARTY("party", TagKind.MOOD, "派對", "Party", listOf(
        "party", "club", "dance party", "派對"
    )),
    ROMANCE("romance", TagKind.MOOD, "浪漫", "Romance", listOf(
        "romance", "romantic", "love", "love songs", "love song", "wedding", "浪漫", "情歌"
    )),
    SAD("sad", TagKind.MOOD, "傷心", "Sad", listOf(
        "sad", "melancholy", "melancholic", "heartbreak", "breakup", "emotional", "depressing", "傷心", "悲傷"
    )),
    SLEEP("sleep", TagKind.MOOD, "睡眠", "Sleep", listOf(
        "sleep", "sleeping", "lullaby", "bedtime", "睡眠", "睡前"
    )),
    WORKOUT("workout", TagKind.MOOD, "運動", "Workout", listOf(
        "workout", "gym", "running", "fitness", "training", "運動", "健身"
    )),
    COMMUTE("commute", TagKind.MOOD, "通勤", "Commute", listOf(
        "commute", "driving", "road trip", "drive", "travel", "通勤", "開車"
    )),

    // ---- 年代（YouTube Music「年代」分類下的區塊名稱、Last.fm 的 80s 這種標籤） ----
    D1970("1970s", TagKind.DECADE, "70 年代", "1970s", listOf("1970s", "70s", "70年代", "七零年代")),
    D1980("1980s", TagKind.DECADE, "80 年代", "1980s", listOf("1980s", "80s", "80年代", "八零年代")),
    D1990("1990s", TagKind.DECADE, "90 年代", "1990s", listOf("1990s", "90s", "90年代", "九零年代")),
    D2000("2000s", TagKind.DECADE, "2000 年代", "2000s", listOf("2000s", "00s", "2000年代")),
    D2010("2010s", TagKind.DECADE, "2010 年代", "2010s", listOf("2010s", "10s", "2010年代")),
    D2020("2020s", TagKind.DECADE, "2020 年代", "2020s", listOf("2020s", "20s", "2020年代"));

    val aliases: List<String> = aliases

    companion object {
        private val byId = entries.associateBy { it.id }

        fun fromId(id: String): Tag? = byId[id]
    }
}

/** 標準化後的單一標籤，weight 介於 0～1。 */
data class WeightedTag(val tag: Tag, val weight: Float)

/**
 * 每首歌最多保留 [maxGenres] 個曲風、[maxMoods] 個心情，取權重最高的；
 * 同一個標籤出現多次時取最大權重。
 */
fun List<WeightedTag>.pickTop(maxGenres: Int = 3, maxMoods: Int = 2, maxDecades: Int = 1): List<WeightedTag> {
    val best = groupBy { it.tag }.map { (tag, list) -> WeightedTag(tag, list.maxOf { it.weight }) }
    return best.filter { it.tag.kind == TagKind.GENRE }.sortedByDescending { it.weight }.take(maxGenres) +
        best.filter { it.tag.kind == TagKind.MOOD }.sortedByDescending { it.weight }.take(maxMoods) +
        best.filter { it.tag.kind == TagKind.DECADE }.sortedByDescending { it.weight }.take(maxDecades)
}
