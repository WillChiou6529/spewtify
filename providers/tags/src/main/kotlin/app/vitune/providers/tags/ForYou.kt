package app.vitune.providers.tags

import kotlin.math.pow

/** 一筆播放紀錄（Event 表）：哪首、什麼時候、播了幾毫秒。 */
data class PlayRecord(val songId: String, val timestamp: Long, val playTimeMs: Long)

/** 「為你推薦」這次要抽哪些分類、各抽幾首；explore＝相近風格（探索） */
data class ForYouQuota(val tag: Tag, val count: Int, val explore: Boolean)

/**
 * Spewtify 首頁「為你推薦」的演算法（純計算，不碰網路與資料庫，方便單元測試）：
 * 1. 聽歌時間 × 時間衰減（每 14 天減半，只看近 180 天）× 歌曲的分類權重 → 每個曲風／心情的偏好分數
 * 2. 前 4 名分到 8 成名額（依分數比例），2 成給「相近風格」：
 *    在聽過的歌裡常跟前幾名同時出現、但自己不在前幾名的分類
 * 3. 合併各分類抽到的歌：去重、同一歌手最多 2 首、依名額比例交錯排列，名額不夠的由其他分類補
 */
object ForYou {
    const val HALF_LIFE_DAYS = 14.0
    const val WINDOW_DAYS = 180L
    /** 播放累計超過這麼久才算「聽過」（不會再被推薦） */
    const val HEARD_MS = 30_000L
    const val TOTAL = 30
    const val TOP_TAGS = 4
    const val NEIGHBOR_TAGS = 2
    const val EXPLORE_SHARE = 0.2
    const val MAX_PER_ARTIST = 2
    /** 近 180 天（衰減後）有效聽歌不到 10 分鐘＝資料太少，首頁改用舊推薦 */
    const val MIN_LISTEN_MS = 10 * 60_000.0

    private const val DAY_MS = 86_400_000.0

    /** 時間衰減：今天＝1、14 天前＝0.5、28 天前＝0.25 */
    fun decay(ageMs: Long): Double = 0.5.pow(ageMs.coerceAtLeast(0L) / (HALF_LIFE_DAYS * DAY_MS))

    /** 每首歌的衰減後聽歌時間（毫秒）；180 天前的不算 */
    fun songWeights(records: List<PlayRecord>, now: Long): Map<String, Double> {
        val window = WINDOW_DAYS * DAY_MS
        val out = HashMap<String, Double>()
        records.forEach {
            val age = now - it.timestamp
            if (age <= window && it.playTimeMs > 0) out.merge(it.songId, it.playTimeMs * decay(age), Double::plus)
        }
        return out
    }

    /** 衰減後的總聽歌時間：判斷資料夠不夠 */
    fun effectiveListenMs(records: List<PlayRecord>, now: Long): Double = songWeights(records, now).values.sum()

    private fun WeightedTag.counts() = weight > 0f && tag.kind != TagKind.DECADE

    /** 每個曲風／心情的偏好分數（年代不算：它是時代不是風格） */
    fun affinity(records: List<PlayRecord>, songTags: Map<String, List<WeightedTag>>, now: Long): Map<Tag, Double> {
        val out = HashMap<Tag, Double>()
        songWeights(records, now).forEach { (id, w) ->
            songTags[id].orEmpty().filter { it.counts() }.forEach { out.merge(it.tag, w * it.weight, Double::plus) }
        }
        return out
    }

    /** 分數最高的 n 個分類（同分照 id 排，結果固定） */
    fun topTags(affinity: Map<Tag, Double>, n: Int = TOP_TAGS): List<Pair<Tag, Double>> =
        affinity.entries.filter { it.value > 0.0 }
            .sortedWith(compareByDescending<Map.Entry<Tag, Double>> { it.value }.thenBy { it.key.id })
            .take(n)
            .map { it.key to it.value }

    /**
     * 相近風格：聽過的歌裡，跟前幾名分類出現在同一首歌上的其他分類（依該首的聽歌時間加權）；
     * 找不到就用偏好排名在前幾名之後的分類。
     */
    fun neighborTags(
        records: List<PlayRecord>,
        songTags: Map<String, List<WeightedTag>>,
        top: Set<Tag>,
        now: Long,
        n: Int = NEIGHBOR_TAGS
    ): List<Tag> {
        val score = HashMap<Tag, Double>()
        songWeights(records, now).forEach { (id, w) ->
            val tags = songTags[id].orEmpty().filter { it.counts() }
            if (tags.none { it.tag in top }) return@forEach
            tags.filter { it.tag !in top }.forEach { score.merge(it.tag, w * it.weight, Double::plus) }
        }
        val co = topTags(score, n).map { it.first }
        if (co.size >= n) return co
        val rest = topTags(affinity(records, songTags, now), top.size + n + co.size)
            .map { it.first }
            .filter { it !in top && it !in co }
        return (co + rest).take(n)
    }

    /** 把 total 依權重分配成整數（最大餘數法，總和一定等於 total）；權重全 0 就平均分 */
    fun allocate(total: Int, weights: List<Double>): List<Int> {
        if (weights.isEmpty() || total <= 0) return List(weights.size) { 0 }
        val sum = weights.sum()
        val w = if (sum > 0) weights else List(weights.size) { 1.0 }
        val s = w.sum()
        val exact = w.map { total * it / s }
        val base = exact.map { it.toInt() }.toMutableList()
        var left = total - base.sum()
        exact.indices.sortedByDescending { exact[it] - base[it] }.forEach { i ->
            if (left > 0) {
                base[i]++
                left--
            }
        }
        return base
    }

    /** 這次的名額：前幾名分 8 成（依分數），相近風格平分 2 成；沒有相近風格就全給前幾名 */
    fun quotas(top: List<Pair<Tag, Double>>, neighbors: List<Tag>, total: Int = TOTAL): List<ForYouQuota> {
        if (top.isEmpty()) return emptyList()
        val explore = if (neighbors.isEmpty()) 0 else Math.round(total * EXPLORE_SHARE).toInt()
        val main = allocate(total - explore, top.map { it.second })
        val ex = allocate(explore, neighbors.map { 1.0 })
        return top.mapIndexed { i, (tag, _) -> ForYouQuota(tag, main[i], false) } +
            neighbors.mapIndexed { i, tag -> ForYouQuota(tag, ex[i], true) }
    }

    /**
     * 合併各分類抽到的候選（每組已經打亂、已排除聽過的）：
     * 依名額取、跨組去重、同一歌手最多 maxPerArtist 首；名額沒填滿的由其他組剩下的補；
     * 依名額比例交錯排列（不會一整排都是同一類）。回傳（歌, 來自第幾組）。
     */
    fun <T> assemble(
        groups: List<Pair<List<T>, Int>>,
        id: (T) -> String,
        artist: (T) -> String?,
        total: Int = TOTAL,
        maxPerArtist: Int = MAX_PER_ARTIST
    ): List<Pair<T, Int>> {
        val usedIds = HashSet<String>()
        val perArtist = HashMap<String, Int>()
        val picked = List(groups.size) { mutableListOf<T>() }

        fun tryTake(g: Int, item: T): Boolean {
            if (id(item) in usedIds) return false
            val a = artist(item)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (a != null && (perArtist[a] ?: 0) >= maxPerArtist) return false
            usedIds += id(item)
            if (a != null) perArtist.merge(a, 1, Int::plus)
            picked[g] += item
            return true
        }

        val cursor = IntArray(groups.size)
        groups.forEachIndexed { g, (items, quota) ->
            while (picked[g].size < quota && cursor[g] < items.size) tryTake(g, items[cursor[g]++])
        }
        // 名額沒填滿：依組別順序用其他組剩下的候選補
        var count = picked.sumOf { it.size }
        groups.forEachIndexed { g, (items, _) ->
            while (count < total && cursor[g] < items.size) if (tryTake(g, items[cursor[g]++])) count++
        }

        // 交錯：第 g 組第 i 首排在 (i + 0.5) / 該組首數 的位置
        return picked.flatMapIndexed { g, list ->
            list.mapIndexed { i, item -> Triple(item, g, (i + 0.5) / list.size) }
        }
            .sortedWith(compareBy<Triple<T, Int, Double>> { it.third }.thenBy { it.second })
            .take(total)
            .map { it.first to it.second }
    }
}
