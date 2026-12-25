package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeUpTest {
    private val swipe = SwipeUp(914f)

    /** إصبع يبدأ من أسفل المنتصف ويصل إلى ([side], [rise]) في [ms]، بنقطة كل 8 م.ث. */
    private var x = 0f
    private var y = 0f

    private fun move(toX: Float, toY: Float, at: Long) { x = toX; y = toY; swipe.move(x, y, at) }

    private fun go(rise: Float, ms: Long, side: Float = 0f): Long {
        swipe.down(205f, 905f, 0)
        for (at in 8..ms step 8) move(205f + side * at / ms, 905f - rise * at / ms, at)
        return ms - ms % 8
    }

    private fun up(at: Long) = swipe.up(x, y, at)

    @Test fun flickGoesHome() = assertEquals(SwipeEnd.Home, up(go(90f, 96)))
    @Test fun slowButFarGoesHome() = assertEquals(SwipeEnd.Home, up(go(300f, 1_600)))
    @Test fun slowAndShortStays() = assertEquals(SwipeEnd.Stay, up(go(60f, 800)))

    @Test fun tapIsNotASwipe() {
        val end = go(4f, 80)
        assertFalse(swipe.moving)
        assertEquals(SwipeEnd.Stay, up(end))
    }

    @Test fun pullingBackStays() {
        val end = go(250f, 400)
        for (i in 1..10) move(205f, 655f + i * 12, end + i * 8L)
        assertEquals(SwipeEnd.Stay, up(end + 80))
    }

    @Test fun holdingOpensRecents() {
        val end = go(220f, 260)
        assertFalse("ما زال يتحرك", swipe.paused(end))
        assertTrue(swipe.paused(end + 120))
    }

    @Test fun holdingNearTheEdgeDoesNot() {
        val end = go(30f, 100)
        assertFalse(swipe.paused(end + 400))
    }

    /** إصبع يرتجف قليلًا وهو واقف. */
    @Test fun shakingFingerIsStillAPause() {
        val end = go(220f, 260)
        for (i in 1..15) move(205f + i % 2, 685f + i % 3, end + i * 8L)
        assertTrue(swipe.paused(end + 122))
    }

    @Test fun alongTheEdgeSwitchesApps() {
        assertEquals(SwipeEnd.Older, up(go(12f, 160, side = 130f)))
        assertEquals(SwipeEnd.Newer, up(go(12f, 160, side = -130f)))
    }

    @Test fun slantedFlickStillGoesHome() = assertEquals(SwipeEnd.Home, up(go(160f, 140, side = 90f)))

    /** الجوال مشغول: وصل أول اللمسة وآخرها فقط. */
    @Test fun flickWithoutMovesGoesHome() {
        swipe.down(205f, 905f, 0)
        assertEquals(SwipeEnd.Home, swipe.up(205f, 780f, 150))
        swipe.down(205f, 905f, 0)
        assertEquals(SwipeEnd.Stay, swipe.up(205f, 903f, 150))
    }

    @Test fun liftingAfterARestStays() = assertEquals(SwipeEnd.Stay, up(go(60f, 300) + 400))
}
