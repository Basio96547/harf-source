package app.harf.launcher

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardTest {
    private fun app(key: String, column: Int, row: Int) = Placed(AppTile(key), column, row)
    private fun board(columns: Int, rows: Int, vararg pages: List<Placed>) = Board(columns, rows, pages.mapIndexed { i, tiles -> Page(i, tiles) })
    private fun keys(count: Int) = List(count) { "k$it" }
    private fun dense(columns: Int, rows: Int, count: Int) = oldBoard(columns, rows, keys(count), emptyList(), keys(count).toSet())

    /** الصفحة كما تُقرأ: صفًا صفًا من اليمين، والفراغ نقطة. */
    private fun Board.read(page: Int) = (0 until rows).joinToString("/") { row ->
        (0 until columns).joinToString(" ") { column ->
            val there = pages[page].tiles.find { column in it.column until it.column + it.tile.across && row in it.row until it.row + it.tile.down }
            when (val tile = there?.tile) {
                null -> "."
                is AppTile -> tile.key
                is FolderTile -> "F${tile.id}"
                is WidgetTile -> "W${tile.id}"
            }
        }
    }

    private fun Board.apps() = pages.flatMap { page -> (page.tiles + page.away).flatMap { placed -> (placed.tile as? FolderTile)?.keys ?: listOfNotNull((placed.tile as? AppTile)?.key) } } + dock

    @Test fun oldListKeepsItsOrderAndPages() {
        val order = keys(27)
        val board = oldBoard(4, 6, order, listOf("d1", "d2"), order.toSet() + "d1")
        assertEquals(listOf(24, 3), board.pages.map { it.tiles.size })
        assertEquals(order.chunked(24), board.pages.map { page -> page.tiles.map { (it.tile as AppTile).key } })
        assertEquals("k24 k25 k26 .", board.read(1).substringBefore('/'))
        assertEquals(listOf("d1", "d2"), board.dock)
        assertTrue(board.isSound())
    }

    @Test fun missingAppsComeBackBetweenTheirNeighbours() {
        val order = keys(8)
        val board = oldBoard(3, 2, order, emptyList(), (order - "k1" - "k2").toSet()).settle(order - "k1" - "k2")
        assertEquals("k0 k3 k4/k5 k6 k7", board.read(0))
        val back = board.settle(order)
        assertEquals("k0 k1 k2/k3 k4 k5", back.read(0))
        assertEquals("k6 k7 ./. . .", back.read(1))
    }

    @Test fun aMissingAppLeavesItsCellAndReturnsToIt() {
        val board = dense(3, 2, 5)
        val without = board.settle(keys(5) - "k1")
        assertEquals("k0 . k2/k3 k4 .", without.read(0))
        assertEquals(board.read(0), without.settle(keys(5)).read(0))
        // أخذ مكانه غيره: يعود بينهم ولا يضيع.
        val taken = without.move(AppTile("k4"), 0, 1, 0)!!.settle(keys(5))
        assertEquals(keys(5).toSet(), taken.apps().toSet())
        assertTrue(taken.isSound())
    }

    @Test fun newAppsGoAfterTheLastOneAndRemovedOnesStayOff() {
        val gaps = board(3, 2, listOf(app("k0", 2, 0)), listOf(app("k1", 0, 0), app("k2", 0, 1)))
        val next = gaps.settle(listOf("k0", "k1", "k2", "new"))
        assertEquals("k1 . ./k2 new .", next.read(1))
        assertEquals("a", (dense(1, 1, 1).settle(listOf("k0", "a")).pages[1].tiles.single().tile as AppTile).key)
        val less = next.take(AppTile("k1"))
        assertFalse("k1" in less)
        assertSame(less, less.settle(listOf("k0", "k1", "k2", "new")))
        assertTrue("k1" in less.place(AppTile("k1")))
        assertTrue("k1" in less.forget("k1").settle(listOf("k0", "k1", "k2", "new")))
    }

    @Test fun movingInAFullPageShiftsTheOnesBetween() {
        val board = dense(4, 2, 8)
        assertEquals("k1 k2 k3 k0/k4 k5 k6 k7", board.move(AppTile("k0"), 0, 3, 0)!!.read(0))
        assertEquals("k0 k6 k1 k2/k3 k4 k5 k7", board.move(AppTile("k6"), 0, 1, 0)!!.read(0))
    }

    @Test fun aFullPagePushesItsLastToTheNext() {
        val board = dense(2, 2, 6)
        val moved = board.move(AppTile("k5"), 0, 0, 0)!!
        assertEquals("k5 k0/k1 k2", moved.read(0))
        assertEquals("k3 k4/. .", moved.read(1))
        val alone = dense(2, 2, 4).toDock("k0", null).place(AppTile("x")).move(AppTile("y"), 0, 1, 0)!!
        assertEquals(2, alone.pages.size)
        assertEquals("k3 ./. .", alone.read(1))
    }

    @Test fun gapsStayWhereNothingPushes() {
        val board = board(4, 2, listOf(app("a", 0, 0), app("b", 3, 0), app("c", 1, 1)))
        assertEquals(". . . b/a c . .", board.move(AppTile("a"), 0, 0, 1)!!.read(0))
        // أقرب فراغ إلى المكان، لا آخر الصفحة.
        assertEquals(". . . a/b c . .", board.move(AppTile("a"), 0, 3, 0)!!.read(0))
        assertSame(board.pages[0], board.addPage().move(AppTile("z"), 1, 0, 0)!!.pages[0])
    }

    @Test fun largeTilesMakeRoomWithoutOverlap() {
        val board = dense(4, 3, 9)
        val widget = WidgetTile(7, 2, 2)
        val placed = board.move(widget, 0, 0, 0)!!
        assertTrue(placed.isSound())
        assertEquals(keys(9).toSet(), placed.apps().toSet())
        assertEquals(2, placed.pages.size) // تسعة وأربع خانات في اثنتي عشرة.
        assertNull(placed.move(AppTile("k8"), 0, 1, 1))
        assertNull(placed.move(widget, 0, 3, 0))
        val wide = placed.move(widget.copy(across = 4, down = 3), 0, 0, 0)!!
        assertEquals(1, wide.pages[0].tiles.size)
        assertTrue(wide.isSound())
        assertEquals(keys(9).toSet(), wide.apps().toSet())
    }

    @Test fun placeUsesTheFirstRoomFromThatPage() {
        val board = board(2, 1, listOf(app("a", 1, 0)), listOf(app("b", 0, 0), app("c", 1, 0)))
        assertEquals("x a", board.place(AppTile("x")).read(0))
        val later = board.place(AppTile("x"), 1)
        assertEquals(3, later.pages.size)
        assertEquals("x .", later.read(2))
        assertEquals(WidgetTile(1, 2, 1), board.place(WidgetTile(1, 5, 4)).find("widget 1")!!.tile)
    }

    @Test fun foldersFormFillAndDissolve() {
        val board = dense(4, 1, 4)
        val folder = board.join("k0", AppTile("k2"))
        assertEquals(". k1 F1 k3", folder.read(0))
        val full = folder.join("k3", folder.find("1")!!.tile)
        assertEquals(listOf("k2", "k0", "k3"), (full.find("1")!!.tile as FolderTile).keys)
        assertSame(full, full.join("k3", full.find("1")!!.tile))
        val out = full.move(AppTile("k0"), 0, 0, 0)!!
        assertEquals("k0 k1 F1 .", out.read(0))
        assertEquals("k0 k1 k3 k2", out.move(AppTile("k2"), 0, 3, 0)!!.read(0))
        assertEquals("F2", full.place(AppTile("n")).join("n", AppTile("k1")).read(0).split(' ')[1])
        assertEquals(keys(4).toSet(), full.take(full.find("1")!!.tile).off + "k1")
    }

    @Test fun editingAFolderMovesAppsAndMakesRoom() {
        val board = dense(4, 2, 8).join("k1", AppTile("k0"))
        val folder = board.find("1")!!.tile as FolderTile
        val named = board.edit(folder.copy(name = "عمل", tint = 3))
        assertEquals("عمل", (named.find("1")!!.tile as FolderTile).name)
        assertEquals(board.read(0), named.read(0))
        val swapped = board.edit(folder.copy(keys = listOf("k0", "k7")))
        assertEquals("F1 k1 k2 k3/k4 k5 k6 .", swapped.read(0))
        val big = board.edit(folder.copy(big = true))
        assertTrue(big.isSound())
        assertEquals("F1 F1", big.read(0).take(5))
        assertEquals(keys(8).toSet(), big.apps().toSet())
        assertTrue(big.edit(folder).isSound())
        assertEquals("k0", (board.edit(folder.copy(keys = listOf("k0"))).pages[0].tiles.first().tile as AppTile).key)
    }

    @Test fun anotherGridLosesNothingAndComesBack() {
        val board = dense(4, 6, 50)
        val five = board.fit(5, 6)
        assertEquals(listOf(30, 20), five.pages.map { it.tiles.size })
        assertEquals(keys(50), five.pages.flatMap { page -> page.tiles.map { (it.tile as AppTile).key } })
        assertEquals(keys(50), board.fit(3, 5).pages.flatMap { page -> page.tiles.map { (it.tile as AppTile).key } })
        assertEquals(board, five.fit(4, 6))
        assertSame(board, board.fit(4, 6))
        val gaps = board(4, 6, listOf(app("a", 0, 5), app("b", 3, 0)), listOf(Placed(WidgetTile(1, 4, 2), 0, 0)))
        assertEquals(gaps.pages, gaps.fit(5, 7).pages)
        val small = gaps.fit(3, 4)
        assertTrue(small.isSound())
        assertEquals(setOf("a", "b"), small.apps().toSet())
        assertEquals(WidgetTile(1, 3, 2), small.find("widget 1")!!.tile)
    }

    @Test fun pagesAreAddedDroppedAndReordered() {
        val board = board(2, 1, listOf(app("a", 0, 0)), listOf(app("b", 0, 0), app("c", 1, 0)), listOf(app("d", 0, 0)))
        val moved = board.movePage(2, 0)
        assertEquals(listOf("d .", "a .", "b c"), (0..2).map { moved.read(it) })
        val dropped = board.dropPage(1)
        assertEquals(listOf("a b", "d c"), (0..1).map { dropped.read(it) })
        assertEquals(3, board(1, 1, listOf(app("a", 0, 0)), listOf(app("b", 0, 0)), listOf(app("c", 0, 0))).dropPage(0).pages.size)
        val one = board(2, 1, listOf(app("a", 0, 0)))
        assertSame(one, one.dropPage(0))
        val added = one.addPage()
        assertEquals(2, added.pages.size)
        assertEquals(added, added.tidy(added)) // أضفتها أنت فارغة فتبقى.
        assertEquals(one, added.tidy(one))
        assertEquals(2, board(1, 1, listOf(app("a", 0, 0)), listOf(app("b", 0, 0)), listOf(app("c", 0, 0))).take(AppTile("b")).pages.size)
    }

    @Test fun textGoesAndComesBack() {
        val board = dense(4, 6, 40).join("k3", AppTile("k9")).place(WidgetTile(12, 4, 2)).toDock("k20", null).take(AppTile("k7")).settle(keys(40) - "k30")
            .let { it.edit((it.find("1")!!.tile as FolderTile).copy(name = "ألعاب وأدوات", tint = 2, big = true)) }
        // أندرويد يضيف مسافات بعد السطر الجديد الذي ينتهي به نص محفوظ.
        assertEquals(board.text(), board.text().trimEnd()); assertEquals(board, boardOf(board.text() + "\n    "))
        assertEquals(board, boardOf(board.text()))
        val empty = Board(4, 6, listOf(Page(0)))
        assertEquals(empty, boardOf(empty.text()))
        val odd = board.edit((board.find("1")!!.tile as FolderTile).copy(name = "سطر\nوآخر\tهنا"))
        assertEquals("سطر وآخر هنا", (boardOf(odd.text())!!.find("1")!!.tile as FolderTile).name)
    }

    @Test fun brokenTextIsRefused() {
        val good = "harf 1\t2\t2\ndock\ta\noff\npage\napp\t0\t0\tb\nwidget\t0\t1\t5\t2\t1\n"
        assertNotNull(boardOf(good))
        for (bad in listOf(
            "", "hello", "harf 2\t2\t2\npage", "harf 1\t2\t2", good.dropLast(4), good.replace("0\t1\t5", "0\t0\t5"), good.replace("\t2\t1\n", "\t3\t1\n"),
            good.replace("\tb\n", "\ta\n"), good.replace("app\t0", "app\tx"), good + "app\t1\t0\n", good + "app\t1\t0\tb\n", good + "strange\t1\n", good.replace("harf 1\t2", "harf 1\t0"),
            "harf 1\t2\t2\napp\t0\t0\tb\n", good + "folder\t1\t0\t1\t0\tfalse\tاسم\n",
        )) assertNull(bad, boardOf(bad))
    }

    /** أي سلسلة تغييرات: لا تداخل ولا خروج من الشبكة ولا تطبيق يضيع أو يتكرر. */
    @Test fun anySeriesOfChangesStaysSound() {
        val random = Random(7)
        repeat(300) { round ->
            val all = keys(random.nextInt(1, 70))
            var board = oldBoard(4, 6, all, emptyList(), all.toSet())
            repeat(60) { step ->
                val key = all.random(random)
                val tiles = board.pages.flatMap { it.tiles }.map { it.tile }
                val folder = tiles.filterIsInstance<FolderTile>().randomOrNull(random)
                val page = random.nextInt(board.pages.size)
                val before = board
                board = when (random.nextInt(12)) {
                    0, 1, 2 -> board.move(AppTile(key), page, random.nextInt(board.columns), random.nextInt(board.rows)) ?: board
                    3 -> board.move(WidgetTile(random.nextInt(4), random.nextInt(1, 5), random.nextInt(1, 4)), page, random.nextInt(board.columns), random.nextInt(board.rows)) ?: board
                    4 -> tiles.randomOrNull(random)?.let { board.join(key, it) } ?: board
                    5 -> folder?.let { board.edit(it.copy(big = !it.big, keys = (it.keys.drop(random.nextInt(2)) + all.random(random)).distinct())) } ?: board
                    6 -> folder?.let { board.move(it, page, random.nextInt(board.columns), random.nextInt(board.rows)) } ?: board
                    7 -> board.fit(random.nextInt(3, 7), random.nextInt(4, 8))
                    8 -> board.dropPage(page)
                    9 -> board.addPage().movePage(board.pages.size, page)
                    10 -> board.settle(all.filter { random.nextInt(8) > 0 })
                    else -> if (board.dock.size < DOCK_SIZE) board.toDock(key, board.dock.randomOrNull(random)) else board.place(AppTile(key), page)
                }
                assertTrue("$round/$step\n${before.text()}\n${board.text()}", board.isSound())
                assertEquals("$round/$step", all.sorted(), board.apps().sorted())
                assertEquals(board.text(), boardOf(board.text())!!.text())
            }
        }
    }
}
