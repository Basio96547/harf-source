package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DimmerTest {
    private val minute = 60_000L

    @Test
    fun theLimitCountsFromYourLastUse() {
        assertEquals(20 * minute, dimLeft(usedAt = 5 * minute, now = 5 * minute))
        assertEquals(8 * minute, dimLeft(usedAt = 5 * minute, now = 17 * minute))
        assertEquals(0L, dimLeft(usedAt = 5 * minute, now = 25 * minute))
    }

    @Test
    fun aNotificationAfterTheLimitDoesNotStartItAgain() = assertEquals(0L, dimLeft(usedAt = 0, now = 300 * minute))
}
