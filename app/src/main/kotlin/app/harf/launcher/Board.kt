package app.harf.launcher

import kotlin.math.abs

/** ما يميّز كل بلاطة عن غيرها، ولا يتغير حين تتحرك أو يتغير ما فيها. */
val Tile.mark: String
    get() = when (this) {
        is AppTile -> key
        is FolderTile -> id
        is WidgetTile -> "widget $id"
    }

private val Tile.keys: List<String>
    get() = when (this) {
        is AppTile -> listOf(key)
        is FolderTile -> keys
        is WidgetTile -> emptyList()
    }

private val Tile.small get() = across == 1 && down == 1

fun Placed.meets(other: Placed) =
    column < other.column + other.tile.across && other.column < column + tile.across &&
        row < other.row + other.tile.down && other.row < row + tile.down

private val reading = compareBy<Placed>({ it.row }, { it.column })

/** [away] تطبيقات غابت الآن (تُحدَّث، أو ملفها مقفل، أو أخفيتَها)، وخاناتها محفوظة لها. */
data class Page(val id: Int, val tiles: List<Placed> = emptyList(), val away: List<Placed> = emptyList())

/** ترتيب الرئيسية كله. كل تغيير يعيد ترتيبًا جديدًا، فما يُجرَّب أثناء السحب لا يمس الأصل، والصفحة التي لم تتغير تبقى هي نفسها. */
data class Board(
    val columns: Int,
    val rows: Int,
    val pages: List<Page>,
    val dock: List<String> = emptyList(),
    /** ما أزلتَه من الرئيسية، فلا يعود إليها كأنه جديد. */
    val off: Set<String> = emptySet(),
) {
    private val nextPage get() = pages.maxOf { it.id } + 1

    fun pageOf(mark: String) = pages.indexOfFirst { page -> page.tiles.any { it.tile.mark == mark } }
    fun find(mark: String) = pages.firstNotNullOfOrNull { page -> page.tiles.find { it.tile.mark == mark } }
    /** كل ما له مكان هنا، ومعه الغائب وما أزلتَه. */
    val keys get() = pages.flatMap { page -> (page.tiles + page.away).flatMap { it.tile.keys } } + dock + off
    /** أين التطبيق: خانته، أو خانة المجلد الذي هو فيه. */
    fun holding(key: String) = pages.firstNotNullOfOrNull { page -> page.tiles.find { key in it.tile.keys } }
    /** بلاطة أو تطبيق، في الصفحات أو في مجلد فيها أو في الشريط السفلي. */
    operator fun contains(mark: String) = mark in dock || find(mark) != null || holding(mark) != null

    private fun Placed.fits() = column >= 0 && row >= 0 && column + tile.across <= columns && row + tile.down <= rows

    /** أداة من شبكة أوسع تصغر حتى تتسع لها هذه. */
    private fun Tile.within(): Tile = when {
        across <= columns && down <= rows -> this
        this is WidgetTile -> copy(across = across.coerceAtMost(columns), down = down.coerceAtMost(rows))
        this is FolderTile -> copy(big = false)
        else -> this
    }

    private fun cells(tile: Tile) = (0..rows - tile.down).flatMap { row -> (0..columns - tile.across).map { Placed(tile, it, row) } }
    private fun List<Placed>.rooms(tile: Tile) = cells(tile).filter { spot -> none(spot::meets) }

    private fun lay(page: Int, tiles: List<Placed>) = copy(pages = pages.mapIndexed { i, old -> if (i == page) old.copy(tiles = tiles) else old })

    private fun swap(mark: String, to: (Placed) -> Placed?): Board {
        val page = pageOf(mark)
        return if (page < 0) this else lay(page, pages[page].tiles.mapNotNull { if (it.tile.mark == mark) to(it) else it })
    }

    /** مجلد لم يبقَ فيه إلا تطبيق واحد يصير هو ذلك التطبيق. */
    private fun Placed.worth(): Placed? = when {
        tile !is FolderTile || tile.keys.size > 1 -> this
        else -> tile.keys.firstOrNull()?.let { copy(tile = AppTile(it)) }
    }

    /** يُرفع من مكانه أينما كان، ولو في مجلد أو في الشريط. الصفحات تبقى بعددها. */
    fun without(tile: Tile): Board {
        val key = (tile as? AppTile)?.key ?: return swap(tile.mark) { null }
        fun Placed.holds() = key in this.tile.keys
        return copy(
            pages = pages.map { page ->
                if (page.tiles.none { it.holds() } && page.away.none { it.holds() }) page
                else page.copy(
                    tiles = page.tiles.mapNotNull { old ->
                        if (!old.holds()) old else (old.tile as? FolderTile)?.let { old.copy(tile = it.copy(keys = it.keys - key)).worth() }
                    },
                    away = page.away.filterNot { it.holds() },
                )
            },
            dock = dock - key,
        )
    }

    /** يضعه في هذه الخانة ويفسح له جيرانه. null إن لم يكن له مكان فيها. */
    fun move(tile: Tile, page: Int, column: Int, row: Int): Board? {
        val spot = Placed(tile, column, row)
        if (page !in pages.indices || !spot.fits()) return null
        val rest = without(tile)
        val tiles = rest.pages[page].tiles
        val under = tiles.filter(spot::meets)
        return when {
            under.isEmpty() -> rest.lay(page, tiles + spot)
            !tile.small -> rest.clear(page, spot, under)
            under.single().tile.small -> rest.push(page, spot)
            else -> null
        }?.let { it.copy(off = it.off - tile.keys.toSet()) }
    }

    /** خانات الصفحة بترتيب القراءة، عدا ما تحت الكبيرة: هي لا تتزحزح لأيقونة. */
    private fun line(tiles: List<Placed>): List<Placed> {
        val large = tiles.filterNot { it.tile.small }
        return cells(AppTile("")).filter { cell -> large.none(cell::meets) }
    }

    /** تتزحزح الأيقونات نحو أقرب فراغ. والصفحة المليئة يخرج آخرها إلى التي بعدها. */
    private fun push(page: Int, spot: Placed): Board {
        val tiles = pages[page].tiles
        val line = line(tiles)
        val there = line.map { cell -> tiles.find { it.column == cell.column && it.row == cell.row } }
        val at = line.indexOfFirst { it.column == spot.column && it.row == spot.row }
        // عند التساوي تتزحزح إلى الأمام.
        val gap = there.indices.filter { there[it] == null }.minWithOrNull(compareBy({ abs(it - at) }, { -it }))
        val end = gap ?: line.lastIndex
        val step = if (end >= at) 1 else -1
        val moved = tiles.mapNotNull { old ->
            val i = there.indexOf(old)
            when {
                i < 0 || (i - at) * step < 0 || (i - end) * step > 0 -> old
                i == end -> null
                else -> old.copy(column = line[i + step].column, row = line[i + step].row)
            }
        }
        val next = lay(page, moved + spot)
        return if (gap != null) next else next.enter(there.last()!!.tile, page + 1)
    }

    /** يدخل أول الصفحة [page]، كما ينتقل آخر السطر إلى أول الذي بعده. */
    private fun enter(tile: Tile, page: Int): Board {
        for (i in page until pages.size) {
            val tiles = pages[i].tiles
            val first = line(tiles).firstOrNull() ?: continue
            val spot = first.copy(tile = tile)
            return if (tiles.none(spot::meets)) lay(i, tiles + spot) else push(i, spot)
        }
        return addPage().run { lay(pages.lastIndex, listOf(Placed(tile, 0, 0))) }
    }

    /** ما تحت الكبيرة ينتقل إلى أقرب مكان يسعه في صفحته، وإلا فإلى ما بعدها. */
    private fun clear(page: Int, spot: Placed, under: List<Placed>): Board {
        var tiles = pages[page].tiles - under.toSet() + spot
        val left = mutableListOf<Tile>()
        for (old in under.sortedWith(compareBy<Placed> { -it.tile.across * it.tile.down }.then(reading))) {
            val near = tiles.rooms(old.tile).minByOrNull { abs(it.column - old.column) + abs(it.row - old.row) }
            if (near == null) left += old.tile else tiles = tiles + near
        }
        return left.fold(lay(page, tiles)) { board, tile -> board.put(tile, page + 1) }
    }

    /** أول مكان يسعه من [page] فما بعدها، وإلا فصفحة جديدة. */
    private fun put(tile: Tile, page: Int): Board {
        for (i in page.coerceAtLeast(0) until pages.size) {
            val tiles = pages[i].tiles
            tiles.rooms(tile).firstOrNull()?.let { return lay(i, tiles + it) }
        }
        return addPage().run { lay(pages.lastIndex, listOf(Placed(tile, 0, 0))) }
    }

    fun place(tile: Tile, page: Int = 0): Board {
        val fitting = tile.within()
        return without(tile).put(fitting, page).run { copy(off = off - tile.keys.toSet()) }
    }

    /** بعد آخر ما في الصفحات، فلا يملأ فراغًا تركته أنت. */
    private fun append(key: String): Board {
        val tiles = pages.last().tiles
        val end = tiles.maxOfOrNull { (it.row + it.tile.down - 1) * columns + it.column + it.tile.across - 1 } ?: -1
        val spot = tiles.rooms(AppTile(key)).find { it.row * columns + it.column > end } ?: return enter(AppTile(key), pages.size)
        return lay(pages.lastIndex, tiles + spot)
    }

    /** في الشريط السفلي قبل [before]، وإلا ففي آخره. */
    fun toDock(key: String, before: String?): Board {
        val rest = without(AppTile(key))
        val at = rest.dock.indexOf(before).takeIf { it >= 0 } ?: rest.dock.size
        return rest.copy(dock = rest.dock.take(at) + key + rest.dock.drop(at), off = off - key)
    }

    /** تطبيق فوق تطبيق يصنع مجلدًا، وفوق مجلد يدخله. */
    fun join(key: String, into: Tile): Board {
        if (key in into.keys) return this
        val number = pages.flatMap { it.tiles }.mapNotNull { (it.tile as? FolderTile)?.id?.toIntOrNull() }.maxOrNull() ?: 0
        val next = without(AppTile(key)).swap(into.mark) { old ->
            when (val tile = old.tile) {
                is AppTile -> old.copy(tile = FolderTile("${number + 1}", "", listOf(tile.key, key)))
                is FolderTile -> old.copy(tile = tile.copy(keys = tile.keys + key))
                is WidgetTile -> old
            }
        }
        return if (key in next) next.copy(off = off - key) else this
    }

    /** المجلد بعد تغييره: ما أُضيف إليه يترك مكانه، وما أُخرج منه يعود إلى الصفحات، وإن كبر أفسح له جيرانه. */
    fun edit(folder: FolderTile): Board {
        val page = pageOf(folder.id)
        val before = find(folder.id) ?: return this
        val was = before.tile.keys
        val filled = (folder.keys - was.toSet()).fold(this) { board, key -> board.without(AppTile(key)) }
        val changed = when (folder.down) {
            before.tile.down -> filled.swap(folder.id) { it.copy(tile = folder).worth() }
            else -> filled.move(folder, page, before.column.coerceAtMost(columns - folder.across), before.row.coerceAtMost(rows - folder.down)) ?: return this
        }
        return (was - folder.keys.toSet()).fold(changed.copy(off = off - folder.keys.toSet())) { board, key -> board.put(AppTile(key), page) }
    }

    /** يُزال من الرئيسية ويبقى في الدرج. */
    fun take(tile: Tile): Board {
        val keys = find(tile.mark)?.tile?.keys ?: tile.keys
        return without(tile).tidy(this).run { copy(off = off + keys) }
    }

    /** حُذف من الجوال، فلا مكان يُحفظ له. */
    fun forget(key: String) = without(AppTile(key)).tidy(this).run { copy(off = off - key) }

    /** صفحة فرغت منذ [before] أو أُضيفت بعدها ولم تُستعمل لا تبقى. أما التي أضفتها فارغة فتبقى. */
    fun tidy(before: Board): Board {
        val keep = before.pages.filter { it.tiles.isEmpty() }.map { it.id }.toSet()
        val left = pages.filter { it.tiles.isNotEmpty() || it.away.isNotEmpty() || it.id in keep }
        return if (left.size == pages.size) this else copy(pages = left.ifEmpty { pages.take(1) })
    }

    fun addPage() = copy(pages = pages + Page(nextPage))

    /** ما فيها ينتقل إلى التي قبلها فما بعدها، وإلا فإلى صفحة جديدة في الآخر. */
    fun dropPage(index: Int): Board {
        val gone = pages[index]
        if (pages.size == 1) return this
        val to = (index - 1).coerceAtLeast(0)
        val rest = copy(pages = (pages - gone).mapIndexed { i, page -> if (i == to) page.copy(away = page.away + gone.away) else page })
        return gone.tiles.sortedWith(reading).fold(rest) { board, old -> board.put(old.tile, to) }
    }

    fun movePage(from: Int, to: Int) = copy(pages = pages.toMutableList().apply { add(to, removeAt(from)) })

    /**
     * الترتيب نفسه في شبكة أخرى. الصفحات المليئة تتصل بما بعدها كنص طويل،
     * وصفحة فيها فراغ تبقى كما وضعتها ما دامت الشبكة الجديدة تسعها.
     */
    fun fit(columns: Int, rows: Int): Board {
        if (columns == this.columns && rows == this.rows) return this
        val to = copy(columns = columns, rows = rows)
        var spare = nextPage
        val done = mutableListOf<Page>()
        var run = emptyList<Page>()
        for (page in pages) {
            run = run + page
            val full = page.tiles.sumOf { it.tile.across * it.tile.down } == this.columns * this.rows
            if (full && page !== pages.last()) continue
            done += if (!full && run.size == 1 && with(to) { page.tiles.all { it.fits() } }) run
            else {
                val sheets = mutableListOf(emptyList<Placed>())
                for (old in run.flatMap { it.tiles.sortedWith(reading) }) with(to) {
                    val tile = old.tile.within()
                    val room = sheets.last().rooms(tile).firstOrNull()
                    if (room != null) sheets[sheets.lastIndex] = sheets.last() + room else sheets += listOf(Placed(tile, 0, 0))
                }
                sheets.mapIndexed { i, tiles ->
                    val away = if (i < sheets.lastIndex) run.getOrNull(i)?.away.orEmpty() else run.drop(i).flatMap { it.away }
                    Page(run.getOrNull(i)?.id ?: spare++, tiles, away)
                }
            }
            run = emptyList()
        }
        return to.copy(pages = done)
    }

    /**
     * يطابق الترتيب مع [present]، وهو ما في الجوال الآن: الغائب تُحفظ خانته، والعائد يأخذها، والجديد في الآخر حتى لا يتحرك ما اعتادت عليه يدك.
     */
    fun settle(present: Collection<String>): Board {
        fun Placed.gone() = tile is AppTile && tile.key !in present
        var board = if (pages.none { page -> page.tiles.any { it.gone() } }) this else copy(pages = pages.map { page ->
            val gone = page.tiles.filter { it.gone() }
            if (gone.isEmpty()) page else page.copy(tiles = page.tiles - gone.toSet(), away = page.away + gone)
        })
        // من آخرهم: إن حُفظت لعدة تطبيقات خانة واحدة عادت بترتيبها.
        for ((i, page) in board.pages.withIndex()) for (back in page.away.reversed()) if (!back.gone()) {
            board = board.move(back.tile, i, back.column.coerceIn(0, columns - 1), back.row.coerceIn(0, rows - 1)) ?: board.without(back.tile).put(back.tile, i)
        }
        // عاد وقد امتلأ مكانه في الشريط: ينتقل إلى الصفحات بدل أن يختفي.
        val extra = board.dock.filter { it in present }.drop(DOCK_SIZE).toSet()
        if (extra.isNotEmpty()) board = board.copy(dock = board.dock - extra)
        return (present - board.keys.toSet()).fold(board) { all, key -> all.append(key) }
    }

    /** بلا سطر جديد في آخره: أندرويد يضيف مسافات بعده حين يحفظه في الإعدادات. */
    fun text() = buildList {
        fun line(vararg parts: Any) = add(parts.joinToString("\t"))
        fun Placed.at() = "$column\t$row"
        line(HEAD, columns, rows)
        line("dock", *dock.toTypedArray())
        line("off", *off.toTypedArray())
        for (page in pages) {
            line("page")
            for (placed in page.tiles) when (val tile = placed.tile) {
                is AppTile -> line("app", placed.at(), tile.key)
                is WidgetTile -> line("widget", placed.at(), tile.id, tile.across, tile.down)
                is FolderTile -> line("folder", placed.at(), tile.id, tile.tint, tile.big, tile.name.replace(Regex("[\t\n\r]"), " "), *tile.keys.toTypedArray())
            }
            for (placed in page.away) line("away", placed.at(), (placed.tile as AppTile).key)
        }
    }.joinToString("\n")

    internal fun isSound(): Boolean {
        val all = pages.flatMap { it.tiles }.map { it.tile }
        val keys = all.flatMap { it.keys } + dock
        return columns in 1..12 && rows in 1..12 && pages.isNotEmpty() &&
            keys.size == keys.toSet().size && all.size == all.map { it.mark }.toSet().size && keys.none { it.isEmpty() } &&
            all.all { it.across > 0 && it.down > 0 && (it !is FolderTile || it.keys.isNotEmpty()) } &&
            pages.all { page -> page.tiles.all { it.fits() } && page.tiles.withIndex().all { (i, a) -> page.tiles.drop(i + 1).none(a::meets) } }
    }
}

private const val HEAD = "harf 1"

/** null إن لم يكن النص ترتيبًا سليمًا كاملًا. */
fun boardOf(text: String): Board? = try {
    val lines = text.lines().filter { it.isNotBlank() }.map { it.split('\t') }
    val (head, columns, rows) = lines.first()
    var board = Board(columns.toInt(), rows.toInt(), emptyList())
    fun add(tile: Tile, line: List<String>, away: Boolean = false) {
        val placed = Placed(tile, line[1].toInt(), line[2].toInt())
        val page = board.pages.last()
        board = board.copy(pages = board.pages.dropLast(1) + if (away) page.copy(away = page.away + placed) else page.copy(tiles = page.tiles + placed))
    }
    for (line in lines.drop(1)) when (line[0]) {
        "dock" -> board = board.copy(dock = line.drop(1))
        "off" -> board = board.copy(off = line.drop(1).toSet())
        "page" -> board = board.copy(pages = board.pages + Page(board.pages.size))
        "app" -> add(AppTile(line[3]), line)
        "away" -> add(AppTile(line[3]), line, away = true)
        "widget" -> add(WidgetTile(line[3].toInt(), line[4].toInt(), line[5].toInt()), line)
        "folder" -> add(FolderTile(line[3], line[6], line.drop(7), line[4].toInt(), line[5].toBooleanStrict()), line)
        else -> throw IllegalArgumentException(line[0])
    }
    board.takeIf { head == HEAD && it.isSound() }
} catch (_: IllegalArgumentException) {
    null
} catch (_: IndexOutOfBoundsException) {
    null
} catch (_: NoSuchElementException) {
    null
}

/** ترتيب النسخ السابقة: قائمة واحدة [order] تملأ الصفحات. الغائب الآن تُحفظ له خانة من بعده. */
fun oldBoard(columns: Int, rows: Int, order: List<String>, dock: List<String>, present: Set<String>): Board {
    val own = order.distinct() - dock.toSet()
    val shown = own.filter { it in present }
    val size = columns * rows
    val pages = shown.chunked(size).mapIndexed { i, keys -> Page(i, keys.mapIndexed { n, key -> Placed(AppTile(key), n % columns, n / columns) }) }.ifEmpty { listOf(Page(0)) }.toMutableList()
    var next = 0
    for (key in own) if (key in present) next++ else if (next < shown.size) {
        val page = pages[next / size]
        pages[next / size] = page.copy(away = page.away + Placed(AppTile(key), next % size % columns, next % size / columns))
    }
    return Board(columns, rows, pages, dock.distinct())
}
