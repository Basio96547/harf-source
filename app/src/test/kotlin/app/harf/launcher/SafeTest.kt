package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BUILD = 7L
private const val MIN = 60_000L
private const val DAY = 24 * 60 * MIN

class SafeTest {
    private fun run(started: Long, lived: Long = 2_000, crashed: Boolean = true, build: Long = BUILD) = Run(build, started, started + lived, crashed)
    private fun safe(vararg runs: Run, now: Long, retried: Long = 0) = mustBeSafe(runs.toList(), BUILD, retried, now)

    @Test
    fun twoQuickCrashesInARow() {
        assertTrue(safe(run(DAY), run(DAY + 5_000), now = DAY + 10_000))
        assertFalse(safe(run(DAY), now = DAY + 10_000))
        assertFalse(safe(now = DAY))
    }

    @Test
    fun farApartIsNotInARow() {
        assertFalse(safe(run(DAY), run(3 * DAY), now = 3 * DAY + 5_000))
        // مضى عليهما يوم.
        assertFalse(safe(run(DAY), run(DAY + 5_000), now = 2 * DAY))
    }

    @Test
    fun healthyRunsDoNotCount() {
        assertFalse(safe(run(DAY, lived = 5 * MIN), run(DAY + 6 * MIN, lived = 3 * MIN), now = DAY + 10 * MIN))
        // تشغيل طويل بين العطلين يقطع تتاليهما.
        assertFalse(safe(run(DAY), run(DAY + 5_000, lived = 2 * MIN, crashed = false), run(DAY + 3 * MIN), now = DAY + 4 * MIN))
    }

    @Test
    fun earlyStopsNeitherCountNorBreak() {
        val stopped = run(DAY + 5_000, crashed = false)
        assertFalse(safe(run(DAY), stopped, now = DAY + 10_000))
        assertTrue(safe(run(DAY), stopped, run(DAY + 8_000), now = DAY + 12_000))
    }

    @Test
    fun openCrashDialogIsNotAHealthyRun() {
        // عطل بعد ثانيتين، وأُغلقت نافذة «توقف التطبيق» بعد ثلاث دقائق.
        val first = runOf("$BUILD $DAY ${DAY + 2_000}", DAY + 3 * MIN, crashed = true)
        assertEquals(Run(BUILD, DAY, DAY + 2_000, true), first)
        assertTrue(mustBeSafe(listOfNotNull(first, run(DAY + 4 * MIN)), BUILD, 0, DAY + 5 * MIN))
        assertEquals(DAY + 9, runOf("$BUILD $DAY", DAY + 9, crashed = false)?.died)
        assertNull(runOf("", DAY, crashed = true))
    }

    @Test
    fun anotherInstallStartsClean() {
        assertFalse(safe(run(DAY, build = 1), run(DAY + 5_000, build = 1), now = DAY + 10_000))
        assertFalse(safe(run(DAY, build = 1), run(DAY + 5_000), now = DAY + 10_000))
    }

    @Test
    fun afterTryingAgainOneCrashIsEnough() {
        val old = arrayOf(run(DAY), run(DAY + 5_000))
        val retried = DAY + MIN
        assertFalse(safe(*old, now = retried + 1_000, retried = retried))
        assertTrue(safe(*old, run(retried + 500), now = retried + 5_000, retried = retried))
        // نجحت المحاولة، وعطل واحد بعد أيام عطل واحد.
        assertFalse(safe(*old, run(3 * DAY), now = 3 * DAY + 5_000, retried = retried))
    }
}
