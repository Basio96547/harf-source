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

    private fun judged(history: List<Opening>) = judge(history, history.map { it.app }.toSet(), 4, zone)

    /** ثمانية تطبيقات بالترتيب نفسه كل مرة: الأكثر فتحًا لا يعرف التالي، والشبكة تعرفه. */
    private fun routine() = (0 until 20).flatMap { day ->
        (0 until 3).flatMap { round -> (0 until 8).map { Opening(at(day, 8 + round * 5.0) + it * 120L, "app$it") } }
    }

    /** اختيار بلا عادة: لا يعتمد على ما سبق ولا على الساعة. */
    private fun chance(seed: Int): List<Opening> {
        val random = Random(seed)
        return (0 until 700).map { Opening(midnight + it * 2_400L + random.nextInt(500), "app${(random.nextDouble().let { r -> r * r } * 12).toInt()}") }
    }

    @Test fun networkWinsOnADailyHabit() {
        val result = accuracyOf(judged(routine()))
        println("عادة يومية: $result")
        assertEquals(300, result.openings)
        assertTrue("$result", result.net > result.most + 60)
    }

    /** بلا عادة لا يصح أن يظهر للشبكة تفوق. */
    @Test fun noPatternGivesTheNetworkNoLead() {
        for (seed in 1..5) {
            val result = accuracyOf(judged(chance(seed)))
            println("بلا عادة: $result")
            assertTrue("$result", result.net <= result.most + result.openings / 20)
        }
    }

    @Test fun laterOpeningsDoNotChangeEarlierVerdicts() {
        val history = chance(7)
        val changed = history.mapIndexed { i, it -> if (i < 610) it else Opening(it.time + 3600, "other${i % 3}") }
        val shown = (history + changed).map { it.app }.toSet()
        // نافذة الحكم تبدأ من الفتحة 400.
        assertEquals(judge(history, shown, 4, zone).take(210), judge(changed, shown, 4, zone).take(210))
        // وما أُضيف بعد السجل لا يغيّر حكمًا سبقه، ما دامت النافذة تبدأ من المكان نفسه.
        assertEquals(judge(history.take(350), shown, 4, zone), judge(history.take(400), shown, 4, zone).take(250))
    }

    @Test fun tooFewOpeningsAreCounted() {
        assertEquals(150, judged(routine().take(250)).size)
        assertTrue(judged(routine().take(100)).isEmpty())
    }

    @Test fun hiddenAppsAreNotJudged() {
        val history = routine()
        assertTrue(judge(history, emptySet(), 4, zone).isEmpty())
        val two = judge(history, setOf("app1", "app2"), 4, zone)
        assertEquals(history.takeLast(300).count { it.app == "app1" || it.app == "app2" }, two.size)
        assertTrue(two.all { it.net && it.most })
    }

    /** أثقل ما يمكن: سجل ممتلئ و128 تطبيقًا وأكثر. */
    @Test fun judgingAFullLogIsCheap() {
        val history = (0 until 2_000).map { Opening(midnight + it * 900L, "app${it * it % 251}") }
        val shown = history.map { it.app }.toSet()
        judge(history, shown, 4, zone)
        val start = System.nanoTime()
        assertEquals(300, judge(history, shown, 4, zone).size)
        println("قياس سجل ممتلئ، ${history.map { it.app }.toSet().size} تطبيقًا: ${(System.nanoTime() - start) / 1_000_000} م.ث")
    }
}
