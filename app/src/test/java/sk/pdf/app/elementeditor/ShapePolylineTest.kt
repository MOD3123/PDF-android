package sk.pdf.app.elementeditor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.pdf.app.elementeditor.ui.InkTool
import sk.pdf.app.elementeditor.ui.shapePolyline

class ShapePolylineTest {

    @Test
    fun rectangleIsClosed() {
        val p = shapePolyline(InkTool.RECT, Offset(10f, 20f), Offset(50f, 60f), 0f)
        assertEquals(5, p.size)
        assertEquals(p.first(), p.last())
    }

    @Test
    fun arrowHasSymmetricWingsBehindTheTip() {
        val p = shapePolyline(InkTool.ARROW, Offset(0f, 0f), Offset(100f, 0f), 20f)
        assertEquals(5, p.size)
        val (w1, w2) = p[2] to p[4]
        assertTrue(w1.x < 100f && w2.x < 100f)
        assertEquals(0f, w1.y + w2.y, 0.001f)
    }

    @Test
    fun ellipseTouchesItsBoundingBox() {
        val p = shapePolyline(InkTool.ELLIPSE, Offset(0f, 0f), Offset(40f, 20f), 0f)
        assertEquals(0f, p.minOf { it.x }, 0.01f)
        assertEquals(40f, p.maxOf { it.x }, 0.01f)
        assertEquals(20f, p.maxOf { it.y }, 0.01f)
    }
}
