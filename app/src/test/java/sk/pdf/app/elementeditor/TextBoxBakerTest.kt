package sk.pdf.app.elementeditor

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.After
import org.junit.Assert.assertEquals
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
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.TextBoxBaker
import sk.pdf.app.elementeditor.engine.TextBoxSpec
import sk.pdf.app.elementeditor.engine.TextFamily

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class TextBoxBakerTest {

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
            cs.addRect(100f, 300f, 50f, 10f)
            cs.fill()
        }
    }

    @After
    fun tearDown() {
        doc.close()
    }

    private val spec = TextBoxSpec(
        id = "box-1", text = "Hello wide world\nSecond", family = TextFamily.SERIF, bold = true, italic = false,
        sizePt = 16f, argb = 0xFFFF0000.toInt(), align = 1, widthPt = 90f, x = 72f, topY = 700f, rotationDeg = 0,
    )

    private fun bake(s: TextBoxSpec) {
        val result = TextBoxBaker.append(page, ContentStreamEngine.readTokens(page), s, PDType1Font.HELVETICA)
        ElementEditor.rewriteContent(doc, page, result.tokens)
    }

    @Test
    fun boxIsATextLeafAndItsLayoutRoundTrips() {
        bake(spec)
        val parsed = ContentStreamEngine.parse(page)
        val ids = TextBoxBaker.boxLeafIds(parsed)
        assertEquals(1, ids.size)
        assertEquals("box-1", ids.values.first())
        assertEquals(NodeKind.TEXT, parsed.leaves.first { it.id in ids.keys }.kind)
        assertTrue(ids.keys.first() in InkBaker.inkLeafIds(parsed))

        val group = TextBoxBaker.findGroup(parsed, "box-1")
        assertNotNull(group)
        val back = TextBoxBaker.readSpec(parsed.tokens, group!!)!!
        assertEquals(spec.text, back.text)
        assertEquals(TextFamily.SERIF, back.family)
        assertTrue(back.bold)
        assertEquals(90f, back.widthPt, 0.001f)
        assertEquals(72f, back.x, 0.001f)
        assertEquals(700f, back.topY, 0.001f)
    }

    @Test
    fun chosenFontKeySurvivesSavingAndMoving() {
        val withFont = TextBoxSpec(
            id = "box-2", text = "Čučoriedky", family = TextFamily.SANS, bold = false, italic = true,
            sizePt = 12f, argb = 0xFF000000.toInt(), align = 0, widthPt = 0f, x = 50f, topY = 600f,
            rotationDeg = 0, fontKey = "OpenSans",
        )
        bake(withFont)
        val parsed = ContentStreamEngine.parse(page)
        val back = TextBoxBaker.readSpec(parsed.tokens, TextBoxBaker.findGroup(parsed, "box-2")!!)!!
        assertEquals("OpenSans", back.fontKey)
        assertEquals("OpenSans", back.moved(5f, 5f).fontKey)
        assertEquals("OpenSans", back.duplicated("box-3", 5f, 5f).fontKey)
    }

    @Test
    fun boxesSavedBeforeTheFontPickerHaveNoFontKey() {
        bake(spec)
        val parsed = ContentStreamEngine.parse(page)
        val back = TextBoxBaker.readSpec(parsed.tokens, TextBoxBaker.findGroup(parsed, "box-1")!!)!!
        assertEquals("", back.fontKey)
    }

    @Test
    fun movingReplacesTheBoxInsteadOfDuplicatingIt() {
        bake(spec)
        val parsed = ContentStreamEngine.parse(page)
        val group = TextBoxBaker.findGroup(parsed, "box-1")!!
        val moved = spec.moved(30f, -50f)
        val kept = TextBoxBaker.without(parsed.tokens, group)
        ElementEditor.rewriteContent(
            doc, page, TextBoxBaker.append(page, kept, moved, PDType1Font.HELVETICA).tokens,
        )
        val after = ContentStreamEngine.parse(page)
        assertEquals(1, TextBoxBaker.boxLeafIds(after).size)
        val back = TextBoxBaker.readSpec(after.tokens, TextBoxBaker.findGroup(after, "box-1")!!)!!
        assertEquals(102f, back.x, 0.001f)
        assertEquals(650f, back.topY, 0.001f)
    }

    @Test
    fun longTextWrapsToTheBoxWidth() {
        val lines = TextBoxBaker.layout("aaa bbb ccc ddd eee fff", PDType1Font.HELVETICA, 12f, 60f)
        assertTrue(lines.size > 1)
        assertTrue(lines.all { PDType1Font.HELVETICA.getStringWidth(it) / 1000f * 12f <= 60f || !it.contains(' ') })
    }
}
