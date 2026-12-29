package app.vitune.providers.tags

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForYouTest {
    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun wt(tag: Tag, w: Float = 1f) = WeightedTag(tag, w)

    @Test
    fun decayHalvesEvery14Days() {
        assertEquals(1.0, ForYou.decay(0), 1e-9)
        assertEquals(0.5, ForYou.decay(14 * day), 1e-9)
        assertEquals(0.25, ForYou.decay(28 * day), 1e-9)
    }

    @Test
    fun affinityWeighsRecentListeningAndIgnoresDecadeAndOldEvents() {
        // 台語歌今天聽 100 秒＝100000；韓語歌 28 天前聽 200 秒＝200000×0.25＝50000；181 天前的不算
        val records = listOf(
            PlayRecord("a", now, 100_000),
            PlayRecord("b", now - 28 * day, 200_000),
            PlayRecord("c", now - 181 * day, 9_000_000)
        )
        val tags = mapOf(
            "a" to listOf(wt(Tag.TAIWANESE), wt(Tag.D2010)),
            "b" to listOf(wt(Tag.KPOP, 0.5f)),
            "c" to listOf(wt(Tag.ROCK))
        )
        val aff = ForYou.affinity(records, tags, now)
        assertEquals(100_000.0, aff[Tag.TAIWANESE]!!, 1e-6)
        assertEquals(25_000.0, aff[Tag.KPOP]!!, 1e-6)   // 50000 × 權重 0.5
        assertEquals(null, aff[Tag.D2010])
        assertEquals(null, aff[Tag.ROCK])
        assertEquals(listOf(Tag.TAIWANESE, Tag.KPOP), ForYou.topTags(aff).map { it.first })
    }

    @Test
    fun allocateKeepsTotalAndProportions() {
        assertEquals(listOf(18, 6), ForYou.allocate(24, listOf(3.0, 1.0)))
        assertEquals(listOf(8, 8, 8), ForYou.allocate(24, listOf(1.0, 1.0, 1.0)))
        assertEquals(5, ForYou.allocate(5, listOf(1.0, 1.0, 1.0)).sum())
        assertEquals(listOf(3, 3), ForYou.allocate(6, listOf(0.0, 0.0)))
    }

    @Test
    fun quotasSplit24MainAnd6Explore() {
        val q = ForYou.quotas(listOf(Tag.TAIWANESE to 3.0, Tag.BALLAD to 1.0), listOf(Tag.CANTOPOP, Tag.CHILL))
        assertEquals(30, q.sumOf { it.count })
        assertEquals(listOf(18, 6, 3, 3), q.map { it.count })
        assertEquals(listOf(false, false, true, true), q.map { it.explore })
        // 沒有相近風格：30 首全給前幾名
        assertEquals(30, ForYou.quotas(listOf(Tag.POP to 1.0), emptyList()).single().count)
    }

    @Test
    fun neighborsAreTagsThatCoOccurWithTopTags() {
        val records = listOf(
            PlayRecord("a", now, 300_000),   // 台語＋抒情
            PlayRecord("b", now, 100_000),   // 台語＋傷心
            PlayRecord("c", now, 900_000)    // 韓語（不跟台語一起出現）
        )
        val tags = mapOf(
            "a" to listOf(wt(Tag.TAIWANESE), wt(Tag.BALLAD)),
            "b" to listOf(wt(Tag.TAIWANESE), wt(Tag.SAD)),
            "c" to listOf(wt(Tag.KPOP))
        )
        assertEquals(listOf(Tag.BALLAD, Tag.SAD), ForYou.neighborTags(records, tags, setOf(Tag.TAIWANESE), now))
        // 只有一個同時出現的：剩下的用偏好排名補（韓語）
        assertEquals(
            listOf(Tag.BALLAD, Tag.KPOP),
            ForYou.neighborTags(records.take(1) + records[2], tags, setOf(Tag.TAIWANESE), now)
        )
    }

    private data class S(val id: String, val artist: String)

    @Test
    fun assembleDedupsCapsArtistsFillsShortfallAndInterleaves() {
        val g0 = listOf(S("1", "A"), S("2", "A"), S("3", "A"), S("4", "B"))   // A 第 3 首被歌手上限擋掉
        val g1 = listOf(S("2", "A"), S("5", "C"), S("6", "D"), S("7", "E"))   // "2" 重複
        val out = ForYou.assemble(listOf(g0 to 3, g1 to 1), { it.id }, { it.artist }, total = 6)
        val ids = out.map { it.first.id }
        assertEquals(6, ids.size)
        assertEquals(ids.toSet().size, ids.size)
        assertTrue(out.count { it.first.artist == "A" } <= 2)
        assertEquals(listOf("1", "2", "4"), out.filter { it.second == 0 }.map { it.first.id })
        // 第 1 組只有 1 個名額，但總數不夠 6，剩下的由第 1 組補
        assertEquals(listOf("5", "6", "7"), out.filter { it.second == 1 }.map { it.first.id })
        // 交錯：不會前 3 首都是第 0 組
        assertTrue(out.take(3).any { it.second == 1 })
    }
}
