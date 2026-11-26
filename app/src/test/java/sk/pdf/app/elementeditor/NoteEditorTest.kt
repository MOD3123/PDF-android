package sk.pdf.app.elementeditor

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import sk.pdf.app.elementeditor.engine.NoteEditor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class NoteEditorTest {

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
    }

    @After
    fun tearDown() {
        doc.close()
    }

    @Test
    fun addedNoteIsListedAtItsPinCenter() {
        NoteEditor.add(page, 300f, 500f, "Hello")
        val notes = NoteEditor.list(page)
        assertEquals(1, notes.size)
        assertEquals("Hello", notes[0].text)
        assertEquals(300f, notes[0].x, 0.01f)
        assertEquals(500f, notes[0].y, 0.01f)
    }

    @Test
    fun snapshotRestoreUndoesReplaceAndRemove() {
        NoteEditor.add(page, 100f, 100f, "Original")
        val snapshot = NoteEditor.snapshot(page)

        NoteEditor.replace(page, 0, "Changed")
        assertEquals("Changed", NoteEditor.list(page)[0].text)
        NoteEditor.restore(page, snapshot)
        assertEquals("Original", NoteEditor.list(page)[0].text)

        NoteEditor.remove(page, 0)
        assertTrue(NoteEditor.list(page).isEmpty())
        NoteEditor.restore(page, snapshot)
        assertEquals(1, NoteEditor.list(page).size)
    }
}
