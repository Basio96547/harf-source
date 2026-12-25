package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetSizeTest {
    private val on = Cells(4, 6, 98f, 120f)
    private fun reach(least: Float, shrinks: Float = 0f, grows: Float = 0f, cells: Int = 0, flexible: Boolean = true) = Reach(least, shrinks, grows, cells, flexible)
    private fun widget(across: Int, down: Int, column: Int, row: Int) = Placed(WidgetTile(7, across, down), column, row)

    @Test fun startsWithWhatHoldsIt() {
        assertEquals(1, reach(98f).start(98f, 4))
        assertEquals(2, reach(110f).start(98f, 4))
        assertEquals("لا مقاس له", 1, reach(0f).start(98f, 4))
        assertEquals("أعرض من الشاشة", 4, reach(900f).start(98f, 4))
    }

    @Test fun suggestedCellsWinInsideTheRange() {
        assertEquals(3, reach(110f, cells = 3).start(98f, 4))
        assertEquals("أكبر من الشاشة", 2, reach(110f, cells = 5).start(98f, 4))
        assertEquals("أكثر من أقصاه", 2, reach(110f, grows = 200f, cells = 4).start(98f, 4))
        assertEquals("ثابت", 3, reach(110f, cells = 3, flexible = false).start(98f, 4))
        assertEquals(4, reach(110f, cells = 5, flexible = false).start(98f, 4))
    }

    @Test fun rangeFollowsTheProvider() {
        assertEquals(2..4, reach(110f).range(98f, 4))
        assertEquals(1..4, reach(200f, shrinks = 60f).range(98f, 4))
        assertEquals("أصغر مقاس أكبر من الأول", 2..4, reach(110f, shrinks = 300f).range(98f, 4))
        assertEquals(1..3, reach(60f, grows = 300f).range(98f, 4))
        assertEquals("أكبر مقاس أقل من أصغره", 2..2, reach(110f, grows = 50f).range(98f, 4))
        assertEquals(2..2, reach(110f, flexible = false).range(98f, 4))
    }

    @Test fun oppositeEdgeStaysWhenPulled() {
        val any = 1..6
        assertEquals(widget(3, 2, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Left, 1, any, any, on))
        assertEquals(widget(3, 2, 0, 1), widget(2, 2, 1, 1).pulled(Edge.Right, 1, any, any, on))
        assertEquals(widget(1, 2, 2, 1), widget(2, 2, 1, 1).pulled(Edge.Right, -1, any, any, on))
        assertEquals(widget(2, 3, 1, 0), widget(2, 2, 1, 1).pulled(Edge.Top, 1, any, any, on))
        assertEquals(widget(2, 1, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Bottom, -1, any, any, on))
    }

    @Test fun pullStopsAtScreenAndLimits() {
        assertEquals("حافة الشاشة", widget(3, 2, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Left, 9, 1..4, 1..6, on))
        assertEquals(widget(2, 5, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Bottom, 9, 1..4, 1..6, on))
        assertEquals("أقصاه", widget(2, 2, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Left, 9, 1..2, 1..6, on))
        assertEquals("أقله", widget(2, 2, 1, 1), widget(2, 2, 1, 1).pulled(Edge.Right, -9, 2..4, 1..6, on))
        assertEquals("أصغر مما يقبله وقد ضاق المكان", widget(1, 2, 3, 1), widget(1, 2, 3, 1).pulled(Edge.Left, 1, 2..4, 1..6, on))
        val app = Placed(AppTile("a"), 0, 0)
        assertEquals(app, app.pulled(Edge.Left, 1, 1..4, 1..4, on))
    }

    @Test fun sideRowsHoldWhatFits() {
        fun tiles(vararg across: Int) = across.map { WidgetTile(it, it, 2) }
        fun rows(vararg across: Int) = tiles(*across).inRows(4).map { row -> row.map { it.across } }
        assertEquals(listOf(listOf(4), listOf(2, 2), listOf(3), listOf(2)), rows(4, 2, 2, 3, 2))
        assertEquals("أعرض من الشبكة", listOf(listOf(5), listOf(1, 1)), rows(5, 1, 1))
        assertEquals(emptyList<List<Int>>(), rows())
    }

    @Test fun sideTilesSurviveSaving() {
        val tiles = listOf(WidgetTile(7, 4, 2), WidgetTile(12, 2, 2))
        assertEquals(tiles, widgetsOf(widgetText(tiles)))
        assertEquals(emptyList<WidgetTile>(), widgetsOf(""))
        assertEquals(listOf(WidgetTile(3, 1, 1)), widgetsOf("7 4\nx y z\n3 1 1\n5 0 2"))
    }
}
