package sk.pdf.app.elementeditor

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.pdf.app.elementeditor.ui.PageTransform

class PageTransformTest {

    // toPdf must undo toPixel for every page rotation, with and without a crop
    // origin, because ink is captured in pixels and stored in user space.
    @Test
    fun toPdfInvertsToPixel() {
        for (rotation in listOf(0, 90, 180, 270, -90, 450)) {
            val t = PageTransform(50f, 30f, 500f, 300f, rotation, 2f)
            val p = t.toPixel(123f, 93f)
            val back = t.toPdf(p.x, p.y)
            assertEquals("x @ rotation $rotation", 123f, back.x, 0.001f)
            assertEquals("y @ rotation $rotation", 93f, back.y, 0.001f)
        }
    }

    @Test
    fun upright_pageOriginIsBottomLeft() {
        val t = PageTransform(0f, 0f, 612f, 792f, 0, 2f)
        val p = t.toPixel(0f, 0f)
        assertEquals(0f, p.x, 0.001f)
        assertEquals(792f * 2f, p.y, 0.001f)
    }
}
