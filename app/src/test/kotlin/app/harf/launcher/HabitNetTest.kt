package app.harf.launcher

import java.util.TimeZone
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitNetTest {
    private val zone = TimeZone.getTimeZone("Asia/Riyadh")
    private val midnight = 1_760_043_600L // في الرياض.

    private fun at(day: Int, hour: Double) = midnight + day * 86_400L + (hour * 3600).toLong()
    private fun List<Opening>.net() = HabitNet(sortedBy { it.time }, zone)
    private fun HabitNet.ranked(now: Long) = reference(now).let { scores -> apps.indices.sortedByDescending { scores[it] }.map(apps::get) }

    @Test fun nextAppFollowsTheHabitNotTheMostOpened() {
        val history = (0 until 10).flatMap { day ->
            (0 until 6).map { Opening(at(day, 9 + it * 2.0), "most") } +
                listOf(Opening(at(day, 9.5), "a"), Opening(at(day, 9.55), "b"), Opening(at(day, 15.5), "a"), Opening(at(day, 15.55), "b"))
        }
        val now = at(10, 12.0)
        assertEquals("most", history.net().apps.first())
        assertEquals("b", (history + Opening(now, "a")).net().ranked(now + 60).first())
        // بعد أكثر من نصف ساعة انقطعت السلسلة.
        assertTrue((history + Opening(now, "a")).net().ranked(now + 3 * 3600).first() != "b")
    }

    @Test fun morningAppRanksHighInTheMorning() {
        val history = (0 until 14).flatMap { day ->
            listOf(Opening(at(day, 7.0), "morning")) + (0 until 7).flatMap { i ->
                listOf(Opening(at(day, 10 + i * 2.0), "one"), Opening(at(day, 10.8 + i * 2), "two"), Opening(at(day, 11.5 + i * 2), "three"))
            }
        }
        val net = history.net()
        assertEquals("morning", net.ranked(at(14, 7.1)).first())
        assertEquals("morning", net.ranked(at(14, 19.0)).last())
    }

    @Test fun oldHabitsFade() {
        fun habit(days: IntRange, next: String) = days.flatMap { day -> (0 until 4).flatMap { listOf(Opening(at(day, 9 + it * 3.0), "a"), Opening(at(day, 9.05 + it * 3), next)) } }
        val now = at(60, 10.0)
        assertEquals("new", (habit(0..29, "old") + habit(50..59, "new") + Opening(now, "a")).net().ranked(now + 30).first())
    }

    @Test fun weightsFitTheNpuFile() {
        val net = (0 until 300).map { Opening(midnight + it * 700L, "app${it * it % 170}") }.net()
        assertEquals(NET_INPUTS * NET_APPS, net.weights.remaining())
        assertEquals(NET_INPUTS, net.context(midnight).remaining())
        assertTrue(net.apps.size <= NET_APPS)
        assertTrue((0 until net.weights.remaining()).all { net.weights.get(it).toInt() and 0xFF in 1..255 })
    }

    /** ثلاثون تطبيقًا بعادات متسلسلة وأوقات، وثلث الفتحات عشوائي. يُتعلَّم من أول ثلاثة أسابيع ويُختبر على الرابع. */
    @Test fun beatsTheMostOpenedAppsOnUnseenDays() {
        val random = Random(5)
        fun any() = "app${(random.nextDouble().let { it * it } * 30).toInt()}"
        val history = (0 until 28).flatMap { day ->
            (7..23).flatMap { hour ->
                if (random.nextDouble() < .4) emptyList() else {
                    var time = at(day, hour + random.nextDouble() * .5)
                    var app = if (random.nextDouble() < .35) any() else "app${hour % 6 * 3}"
                    List(1 + random.nextInt(5)) {
                        Opening(time, app).also {
                            time += 20 + random.nextInt(240)
                            app = if (random.nextDouble() < .35) any() else "app${(app.drop(3).toInt() * 7 + 4) % 30}"
                        }
                    }
                }
            }
        }.sortedBy { it.time }
        val seen = history.count { it.time < at(21, 0.0) }
        val hits = IntArray(4)
        for (i in seen until history.size) {
            val past = history.subList(0, i)
            val net = HabitNet(past, zone)
            val ranked = net.ranked(history[i].time)
            listOf(ranked.take(1), ranked.take(5), net.apps.take(1), net.apps.take(5)).forEachIndexed { k, shown -> if (history[i].app in shown) hits[k]++ }
        }
        val rates = hits.map { it * 100 / (history.size - seen) }
        println("أول توقع ${rates[0]}%، وضمن الخمسة ${rates[1]}%. الأكثر فتحًا: ${rates[2]}% و${rates[3]}% (${history.size - seen} فتحة)")
        assertTrue("$rates", rates[0] > rates[2] + 20 && rates[1] > rates[3] + 20)
    }
}
