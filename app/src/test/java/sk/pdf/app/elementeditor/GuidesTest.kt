package sk.pdf.app.elementeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.pdf.app.elementeditor.engine.PxBox
import sk.pdf.app.elementeditor.engine.Guides

class GuidesTest {

    private val page = PxBox(0f, 0f, 600f, 800f)

    @Test
    fun snapsLeftEdgeToNeighbourLeftEdge() {
        val other = PxBox(100f, 300f, 200f, 340f)
        val moving = PxBox(103f, 100f, 173f, 140f)
        val s = Guides.snapMove(moving, listOf(other), page, 6f)
        assertEquals(-3f, s.dx, 0.001f)
        assertTrue(s.guides.any { it.vertical && it.pos == 100f })
    }

    @Test
    fun snapsCentreToPageCentre() {
        val moving = PxBox(250f, 400f, 340f, 440f) // centre x = 295
        val s = Guides.snapMove(moving, emptyList(), page, 8f)
        assertEquals(5f, s.dx, 0.001f)
        val g = s.guides.first { it.vertical }
        assertEquals(300f, g.pos, 0.001f)
        // page guides run the full page height
        assertEquals(0f, g.from, 0.001f)
        assertEquals(800f, g.to, 0.001f)
    }

    @Test
    fun noSnapBeyondThreshold() {
        val other = PxBox(100f, 300f, 200f, 340f)
        val moving = PxBox(130f, 150f, 190f, 190f)
        val s = Guides.snapMove(moving, listOf(other), page, 6f)
        assertEquals(0f, s.dx, 0.001f)
        assertEquals(0f, s.dy, 0.001f)
    }

    @Test
    fun snapsBothAxesIndependently() {
        val other = PxBox(100f, 300f, 200f, 340f)
        val moving = PxBox(98f, 344f, 158f, 384f) // left 98 -> 100, top 344 -> bottom 340
        val s = Guides.snapMove(moving, listOf(other), page, 6f)
        assertEquals(2f, s.dx, 0.001f)
        assertEquals(-4f, s.dy, 0.001f)
    }

    @Test
    fun edgeSnapOnlyMovesTheGivenAxis() {
        val other = PxBox(100f, 300f, 200f, 340f)
        val extent = PxBox(50f, 50f, 197f, 90f)
        val s = Guides.snap(floatArrayOf(197f), null, extent, listOf(other), page, 6f)
        assertEquals(3f, s.dx, 0.001f)
        assertEquals(0f, s.dy, 0.001f)
    }

    @Test
    fun pageSizedBackgroundsAreNotTargets() {
        val bg = PxBox(0f, 0f, 600f, 800f)
        val small = PxBox(10f, 10f, 50f, 50f)
        val t = Guides.targetsFor(listOf(bg, small), page)
        assertEquals(1, t.size)
    }
}
