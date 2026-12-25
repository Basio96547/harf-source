package app.harf.launcher

import kotlin.math.ceil

/** خانات الرئيسية، ومقاس الواحدة منها بالـ dp. */
data class Cells(val columns: Int, val rows: Int, val width: Float, val height: Float)

/**
 * ما يطلبه صاحب الأداة في اتجاه واحد بالـ dp، و0 ما لم يذكره.
 * [shrinks] و[grows] أصغر وأكبر ما يقبله حين يُغيَّر مقاسها، و[cells] عدد الخانات الذي يقترحه.
 */
class Reach(val least: Float, val shrinks: Float, val grows: Float, val cells: Int, val flexible: Boolean) {
    private fun hold(dp: Float, cell: Float) = ceil(dp / cell - .05f).toInt().coerceAtLeast(1)

    /** كم خانة تأخذ أول ما توضع. */
    fun start(cell: Float, most: Int): Int {
        val needs = hold(least, cell).coerceAtMost(most)
        if (!flexible) return if (cells > 0) cells.coerceAtMost(most) else needs
        val range = range(cell, most)
        return if (cells in range) cells else needs.coerceIn(range)
    }

    /** ما يقبله من الخانات. */
    fun range(cell: Float, most: Int): IntRange {
        if (!flexible) return start(cell, most).let { it..it }
        // أندرويد يتجاهل أصغر مقاس إن زاد عن المقاس الأول، وأكبر مقاس إن قل عن أصغره.
        val low = hold(if (shrinks > 0f) minOf(shrinks, least) else least, cell).coerceAtMost(most)
        val high = if (grows > 0f) (grows / cell + .05f).toInt() else most
        return low..high.coerceIn(low, most)
    }
}

enum class Edge { Right, Left, Top, Bottom }

/** بعد سحب حافتها [edge] إلى الخارج [cells] خانة، والسالب إلى الداخل. الحافة المقابلة لا تتحرك. */
fun Placed.pulled(edge: Edge, cells: Int, across: IntRange, down: IntRange, on: Cells): Placed {
    val widget = tile as? WidgetTile ?: return this
    fun size(now: Int, range: IntRange, room: Int): Int {
        val high = minOf(range.last, room).coerceAtLeast(1)
        return (now + cells).coerceIn(minOf(range.first, high), high)
    }
    return when (edge) {
        Edge.Left -> copy(tile = widget.copy(across = size(widget.across, across, on.columns - column)))
        Edge.Bottom -> copy(tile = widget.copy(down = size(widget.down, down, on.rows - row)))
        Edge.Right -> {
            val end = column + widget.across
            val wide = size(widget.across, across, end)
            Placed(widget.copy(across = wide), end - wide, row)
        }
        Edge.Top -> {
            val end = row + widget.down
            val tall = size(widget.down, down, end)
            Placed(widget.copy(down = tall), column, end - tall)
        }
    }
}

/** صفوف الصفحة الجانبية بترتيبها، كل صف بما يسعه عرضها. */
fun List<WidgetTile>.inRows(columns: Int): List<List<WidgetTile>> {
    val rows = mutableListOf<List<WidgetTile>>()
    for (tile in this) {
        val last = rows.lastOrNull()
        if (last != null && last.sumOf { it.across } + tile.across <= columns) rows[rows.lastIndex] = last + tile else rows += listOf(tile)
    }
    return rows
}

fun widgetText(tiles: List<WidgetTile>) = tiles.joinToString("\n") { "${it.id} ${it.across} ${it.down}" }

/** السطر التالف يُترك وحده. */
fun widgetsOf(text: String) = text.lines().mapNotNull { line ->
    val numbers = line.split(' ').mapNotNull(String::toIntOrNull)
    if (numbers.size == 3 && numbers.all { it > 0 }) WidgetTile(numbers[0], numbers[1], numbers[2]) else null
}
