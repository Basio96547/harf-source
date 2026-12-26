package app.harf.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource.Companion.SideEffect
import androidx.compose.ui.input.nestedscroll.NestedScrollSource.Companion.UserInput
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** لوحة فيها قائمة بقي من تمريرها [left]. والحركة لأعلى سالبة. */
class ListEdgeTest {
    private var left = 100f
    private var raised = 0f
    private var thrown: Float? = null
    private val edge = ListEdge({ raised > 0 }, { it < 0 }, { dy -> raised = (raised - dy).coerceAtLeast(0f); dy }, { thrown = it })

    private fun drag(dy: Float) {
        val rest = dy - edge.onPreScroll(Offset(0f, dy), UserInput).y
        val scrolled = rest.coerceIn(-left, 0f)
        left += scrolled
        edge.onPostScroll(Offset(0f, scrolled), Offset(0f, rest - scrolled), UserInput)
    }

    private fun lift(speed: Float = 0f) = runBlocking { edge.onPreFling(Velocity(0f, speed)) }

    @Test fun longScrollDoesNotRaiseThePanel() {
        repeat(10) { drag(-40f) }
        assertEquals(0f, left)
        assertEquals(0f, raised)
        lift(-3_000f)
        assertEquals(null, thrown)
    }

    @Test fun nextDragFromTheEndDoes() {
        repeat(3) { drag(-40f) }
        lift()
        drag(-40f)
        assertEquals(40f, raised)
        lift(-3_000f)
        assertEquals(-3_000f, thrown)
    }

    @Test fun whatMovesTakesTheFingerBeforeTheList() {
        left = 0f
        drag(-40f)
        left = 100f
        drag(-40f)
        assertEquals(100f, left)
        assertEquals(80f, raised)
    }

    @Test fun flingAndSidewaysAreNotADrag() {
        assertEquals(Offset.Zero, edge.onPostScroll(Offset.Zero, Offset(0f, -40f), SideEffect))
        raised = 40f
        assertEquals(Offset.Zero, edge.onPreScroll(Offset(30f, 0f), UserInput))
        runBlocking { assertEquals(Velocity.Zero, edge.onPreFling(Velocity(2_000f, 0f))) }
    }
}
