package app.harf.launcher

/** ما يوضع في خانات الشاشة الرئيسية. [across] و[down] كم خانة يأخذ. */
sealed interface Tile {
    val across: Int
    val down: Int
}

data class AppTile(val key: String) : Tile {
    override val across get() = 1
    override val down get() = 1
}

/** [tint] رقم لون من ألوان المجلدات، و[big] يأخذ خانتين في خانتين وتُفتح تطبيقاته منه مباشرة. */
data class FolderTile(val id: String, val name: String, val keys: List<String>, val tint: Int = 0, val big: Boolean = false) : Tile {
    override val across get() = if (big) 2 else 1
    override val down get() = if (big) 2 else 1
}

/** [id] رقم الأداة عند النظام. */
data class WidgetTile(val id: Int, override val across: Int, override val down: Int) : Tile

/** العمود يُعد من اليمين والصف من الأعلى، من 0. */
data class Placed(val tile: Tile, val column: Int, val row: Int)
