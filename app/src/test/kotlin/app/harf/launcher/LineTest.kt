package app.harf.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** الخط الذي ينزل من كلمة اليوم إلى الرف ثم اللوحة والدرج. */
class LineTest {
    private val word = Line(right = Offset(300f, 100f), left = Offset(100f, 120f), thick = 14f)
    private val shelf = Line(right = Offset(340f, 700f), left = Offset(20f, 700f), thick = 5f)

    @Test fun `يُقص من اليمين ويبقى على ميله`() {
        val half = word.cut(0f, .5f)
        assertEquals(word.right, half.right)
        assertEquals(Offset(200f, 110f), half.left)
        assertEquals(word.at(.75f), word.cut(.5f, 1f).at(.5f))
        assertEquals(word.thick, half.thick, 0f)
    }

    @Test fun `ينتقل من مكان إلى آخر بلا قفزة في الطرفين`() {
        assertEquals(word, lerp(word, shelf, 0f))
        assertEquals(shelf, lerp(word, shelf, 1f))
        assertEquals(0f, smooth(-1f), 0f)
        assertEquals(1f, smooth(2f), 0f)
        assertTrue(smooth(.02f) < .02f)
        assertTrue(smooth(.98f) > .98f)
    }

    @Test fun `الرف بين طرفي الشاشة وفوق أسفل خاناته`() = with(Density(3f)) {
        val line = shelf(left = 0f, right = 1080f, bottom = 2000f)
        assertEquals(60f, line.left.x, 0f)
        assertEquals(1020f, line.right.x, 0f)
        assertEquals(line.left.y, line.right.y, 0f)
        // وسطه ثابت مهما كانت سماكته، وموجته لا تخرج من فراغ ما تحت الأيقونات.
        assertEquals(2000f - 6.5f * 3, line.bounds.center.y, .01f)
        assertTrue(line.bounds.top > 2000f - 14 * 3 && line.bounds.bottom < 2000f)
    }

    @Test fun `حدوده تسع سماكته وميله`() {
        assertEquals(100f, word.bounds.left, 0f)
        assertEquals(100f, word.bounds.top, 0f)
        assertEquals(134f, word.bounds.bottom, 0f)
        assertEquals(200f, word.length, 0f)
    }
}
