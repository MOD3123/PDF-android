package sk.pdf.app.elementeditor

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import sk.pdf.app.elementeditor.engine.ContentStreamEngine
import sk.pdf.app.elementeditor.engine.ElementEditor
import sk.pdf.app.elementeditor.engine.InkBaker
import sk.pdf.app.elementeditor.engine.InkStroke
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.findParent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class InkBakerTest {

    private lateinit var context: Context
    private lateinit var doc: PDDocument
    private lateinit var page: PDPage

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(context)
        doc = PDDocument()
        page = PDPage(PDRectangle.LETTER)
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.setNonStrokingColor(0f, 0f, 0f)
            cs.addRect(100f, 300f, 200f, 20f)
            cs.fill()
        }
    }

    @After
    fun tearDown() {
        doc.close()
    }

    private fun bake(stroke: InkStroke): InkBaker.Result {
        val result = InkBaker.append(page, ContentStreamEngine.readTokens(page), stroke)
        ElementEditor.rewriteContent(doc, page, result.tokens)
        return result
    }

    private val highlight = InkStroke(0, true, 0xFFFFFF00.toInt(), 14f, floatArrayOf(80f, 310f, 320f, 310f))
    private val marker = InkStroke(0, false, 0xFFFF0000.toInt(), 3f, floatArrayOf(100f, 500f, 200f, 520f, 300f, 500f))

    @Test
    fun bakedStrokeBecomesAPathLeafWithLineWidthInBounds() {
        val before = ContentStreamEngine.parse(page).leaves.size
        bake(highlight)
        val parsed = ContentStreamEngine.parse(page)
        assertEquals(before + 1, parsed.leaves.size)
        val ink = parsed.leaves.last()
        assertEquals(NodeKind.PATH, ink.kind)
        val b = ink.bounds!!
        // 14pt line: half the width sticks out on every side of the polyline
        assertEquals(14f, b.height, 0.01f)
        assertEquals(240f + 14f, b.width, 0.01f)
    }

    @Test
    fun inkIsRecognisedAndOnlyNewResourcesAreReported() {
        assertTrue(bake(highlight).resourcesChanged)
        assertFalse(bake(highlight).resourcesChanged)
        assertTrue(bake(marker).resourcesChanged)
        val parsed = ContentStreamEngine.parse(page)
        assertEquals(3, InkBaker.inkLeafIds(parsed).size)
        // the original bar is not ink
        assertFalse(parsed.leaves.first().id in InkBaker.inkLeafIds(parsed))
    }

    @Test
    fun deletingTheInkGroupLeavesNoShellBehind() {
        val before = ContentStreamEngine.parse(page)
        bake(highlight)
        val parsed = ContentStreamEngine.parse(page)
        val leaf = parsed.leaves.last()
        val parent = findParent(parsed.root, leaf.id)
        assertNotNull(parent)
        assertTrue(InkBaker.isInkGroup(parsed.tokens, parent!!))
        ElementEditor.deleteRange(doc, page, parsed.tokens, parent.startIndex, parent.endIndex)
        val after = ContentStreamEngine.parse(page)
        assertEquals(before.leaves.size, after.leaves.size)
        assertEquals(before.tokens.size, after.tokens.size)
    }

    @Test
    fun polylineAndEraserHits() {
        bake(InkStroke(0, false, 0xFF00FF00.toInt(), 4f, floatArrayOf(100f, 100f, 300f, 100f)))
        val parsed = ContentStreamEngine.parse(page)
        val leaf = parsed.leaves.last()
        val poly = InkBaker.polyline(parsed.tokens, leaf)!!
        assertEquals(listOf(100f, 100f, 300f, 100f), poly.toList())
        val width = InkBaker.groupLineWidth(parsed.tokens, findParent(parsed.root, leaf.id)!!)
        assertEquals(4f, width, 0.001f)
        // within radius + half the line width
        assertTrue(InkBaker.eraserHits(poly, width, floatArrayOf(200f, 108f, 200f, 106f), 5f))
        assertFalse(InkBaker.eraserHits(poly, width, floatArrayOf(200f, 120f, 210f, 130f), 5f))
        // a fast swipe that only has its two end points still crosses the stroke
        assertTrue(InkBaker.eraserHits(poly, width, floatArrayOf(200f, 150f, 200f, 50f), 1f))
    }

    @Test
    fun deleteRangesRemovesSeveralStrokesInOneRewrite() {
        val before = ContentStreamEngine.parse(page).leaves.size
        bake(highlight)
        bake(marker)
        val parsed = ContentStreamEngine.parse(page)
        val ranges = parsed.leaves.takeLast(2).map {
            val g = findParent(parsed.root, it.id)!!
            g.startIndex to g.endIndex
        }
        ElementEditor.deleteRanges(doc, page, parsed.tokens, ranges)
        assertEquals(before, ContentStreamEngine.parse(page).leaves.size)
    }
}
