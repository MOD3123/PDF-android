package sk.pdf.app.elementeditor

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.util.Matrix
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
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.TextFamily
import sk.pdf.app.elementeditor.engine.TextFlow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class TextFlowTest {

    private lateinit var context: Context
    private lateinit var doc: PDDocument
    private lateinit var page: PDPage

    private val body = listOf(
        "Lorem ipsum dolor sit amet, consectetur adipiscing",
        "elit, sed do eiusmod tempor incididunt ut labore et",
        "dolore magna aliqua. Ut enim ad minim veniam, quis",
        "nostrud exercitation ullamco laboris nisi ut ali-",
        "quip ex ea commodo consequat.",
    )

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(context)
        doc = PDDocument()
        page = PDPage(PDRectangle.LETTER)
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText(); cs.setFont(PDType1Font.HELVETICA_BOLD, 20f); cs.newLineAtOffset(72f, 720f)
            cs.showText("Report Title"); cs.endText()
            for ((i, line) in body.withIndex()) {
                cs.beginText(); cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                cs.newLineAtOffset(72f, 690f - i * 14.4f); cs.showText(line); cs.endText()
            }
            // a second column on the same baselines
            cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 12f); cs.newLineAtOffset(350f, 690f)
            for (i in 1..3) { cs.showText("Right column line $i"); cs.newLineAtOffset(0f, -14.4f) }
            cs.endText()
        }
    }

    @After
    fun tearDown() {
        doc.close()
    }

    private fun runs() = ContentStreamEngine.parse(page).leaves
        .filter { it.kind == NodeKind.TEXT }.flatMap { it.children }

    @Test
    fun wrappedLinesBecomeOneParagraphAndStayInTheirColumn() {
        val parsed = ContentStreamEngine.parse(page)
        val tapped = runs().first { it.text!!.startsWith("dolore magna") }
        val para = TextFlow.paragraph(parsed, tapped.id)
        assertNotNull(para)
        assertEquals(5, para!!.runs.size)
        assertTrue(para.text.startsWith("Lorem ipsum"))
        assertTrue(para.text.contains("aliquip"))
        assertTrue(para.text.endsWith("consequat."))
        assertFalse(para.text.contains("Right column"))
        assertEquals(TextFamily.SERIF, para.family)
        assertEquals(72f, para.x, 0.6f)
        assertEquals(690f, para.firstBaseline, 0.6f)
        assertEquals(1.2f, para.lineHeight, 0.03f)
    }

    @Test
    fun aHeadingAndAColumnAreNotSwallowed() {
        val parsed = ContentStreamEngine.parse(page)
        val title = TextFlow.paragraph(parsed, runs().first { it.text == "Report Title" }.id)!!
        assertEquals(1, title.runs.size)
        assertTrue(title.bold)
        val column = TextFlow.paragraph(parsed, runs().first { it.text!!.startsWith("Right column line 2") }.id)!!
        assertEquals(3, column.runs.size)
        assertEquals(TextFamily.SANS, column.family)
    }

    @Test
    fun removingAParagraphLeavesTheRestOfThePageAlone() {
        val parsed = ContentStreamEngine.parse(page)
        val para = TextFlow.paragraph(parsed, runs().first { it.text!!.startsWith("dolore magna") }.id)!!
        ElementEditor.rewriteContent(doc, page, TextFlow.remove(parsed.tokens, para))
        val left = runs().map { it.text!! }
        assertTrue(left.none { it.startsWith("Lorem") || it.startsWith("dolore") || it.startsWith("quip") })
        assertTrue(left.contains("Report Title"))
        assertTrue(left.any { it.startsWith("Right column line 3") })
    }

    private val prose = listOf(
        "The quick brown fox jumps over the lazy dog and keeps",
        "running through the meadow while the sun is setting",
        "behind the hills far away from the noisy city, where",
        "nobody can hear it.",
    )

    private fun freshPage(): PDPage {
        val p = PDPage(PDRectangle.LETTER)
        doc.addPage(p)
        return p
    }

    private fun textRuns(p: PDPage) = ContentStreamEngine.parse(p).leaves
        .filter { it.kind == NodeKind.TEXT }.flatMap { it.children }

    // Printers such as Chrome or "Microsoft Print to PDF" emit every word on its own,
    // with a font size of 1 scaled up by the text matrix and a flipped page matrix.
    @Test
    fun printedStyleWordRunsFormAParagraph() {
        val font = PDType1Font.TIMES_ROMAN
        val p = freshPage()
        PDPageContentStream(doc, p).use { cs ->
            cs.transform(Matrix(1f, 0f, 0f, -1f, 0f, 792f))
            cs.beginText(); cs.setFont(font, 1f)
            for ((i, line) in prose.withIndex()) {
                var x = 72f
                for (word in line.split(' ')) {
                    cs.setTextMatrix(Matrix(11f, 0f, 0f, -11f, x, 792f - (690f - i * 13.5f)))
                    cs.showText(word)
                    x += (font.getStringWidth(word) + font.getStringWidth(" ")) / 1000f * 11f
                }
            }
            cs.endText()
        }
        val parsed = ContentStreamEngine.parse(p)
        val para = TextFlow.paragraph(parsed, textRuns(p).first { it.text == "meadow" }.id)
        assertNotNull(para)
        assertEquals(prose.joinToString(" "), para!!.text)
        assertEquals(11f, para.sizePt, 0.2f)
    }

    // Word justifies text with word spacing (Tw); the measured width must include it,
    // otherwise every line looks short and the paragraph is cut apart.
    @Test
    fun justifiedLinesUsingWordSpacingStayOneParagraph() {
        val font = PDType1Font.TIMES_ROMAN
        val p = freshPage()
        PDPageContentStream(doc, p).use { cs ->
            for ((i, line) in prose.withIndex()) {
                cs.beginText(); cs.setFont(font, 11f); cs.newLineAtOffset(72f, 690f - i * 13.5f)
                if (i < prose.size - 1) {
                    val natural = font.getStringWidth(line) / 1000f * 11f
                    cs.appendRawCommands("${(300f - natural) / line.count { it == ' ' }} Tw\n")
                }
                cs.showText(line); cs.endText()
            }
        }
        val parsed = ContentStreamEngine.parse(p)
        assertEquals(372f, textRuns(p).first().bounds!!.maxX, 1.5f)
        val para = TextFlow.paragraph(parsed, textRuns(p)[1].id)!!
        assertEquals(4, para.runs.size)
        assertEquals(prose.joinToString(" "), para.text)
    }
}
