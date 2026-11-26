package sk.pdf.app.elementeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.pdf.app.elementeditor.engine.PxBox
import sk.pdf.app.elementeditor.engine.TextSnap
import sk.pdf.app.elementeditor.engine.Vec

class TextSnapTest {

    // Three lines of 12px text, 20px pitch, one run per line spanning x 50..350.
    private val runs = listOf(
        PxBox(50f, 100f, 350f, 112f),
        PxBox(50f, 120f, 350f, 132f),
        PxBox(50f, 140f, 350f, 152f),
    )

    @Test
    fun dragAlongALineMarksOnlyThatStretch() {
        val spans = TextSnap.spans(listOf(Vec(120f, 109f), Vec(200f, 104f), Vec(260f, 111f)), runs)
        assertEquals(1, spans.size)
        assertEquals(120f, spans[0].x0, 0.01f)
        assertEquals(260f, spans[0].x1, 0.01f)
        // snapped to the line, not to where the finger wobbled
        assertEquals(106f, spans[0].y, 0.01f)
        assertTrue(spans[0].height >= 12f)
    }

    @Test
    fun dragDownAcrossLinesRunsLikeATextSelection() {
        val spans = TextSnap.spans(listOf(Vec(200f, 106f), Vec(210f, 128f), Vec(150f, 146f)), runs)
        assertEquals(3, spans.size)
        // first line: from the start point to the end of the line
        assertEquals(200f, spans[0].x0, 0.01f)
        assertEquals(350f, spans[0].x1, 0.01f)
        // middle line: whole line
        assertEquals(50f, spans[1].x0, 0.01f)
        assertEquals(350f, spans[1].x1, 0.01f)
        // last line: from the start of the line to the end point
        assertEquals(50f, spans[2].x0, 0.01f)
        assertEquals(150f, spans[2].x1, 0.01f)
    }

    @Test
    fun draggingUpwardGivesTheSameSelection() {
        val down = TextSnap.spans(listOf(Vec(200f, 106f), Vec(150f, 146f)), runs)
        val up = TextSnap.spans(listOf(Vec(150f, 146f), Vec(200f, 106f)), runs)
        assertEquals(down.size, up.size)
        for (i in down.indices) {
            assertEquals(down[i].x0, up[i].x0, 0.01f)
            assertEquals(down[i].x1, up[i].x1, 0.01f)
        }
    }

    @Test
    fun wordSizedRunsOnOneLineAreBridged() {
        val words = listOf(
            PxBox(50f, 100f, 90f, 112f), PxBox(94f, 100f, 140f, 112f), PxBox(144f, 100f, 200f, 112f),
        )
        val spans = TextSnap.spans(listOf(Vec(52f, 106f), Vec(198f, 106f)), words)
        assertEquals(1, spans.size)
        assertEquals(52f, spans[0].x0, 0.01f)
        assertEquals(198f, spans[0].x1, 0.01f)
    }

    @Test
    fun columnsAreNotBridgedAndOnlyTheTouchedColumnIsMarked() {
        val cols = listOf(
            PxBox(50f, 100f, 200f, 112f), PxBox(260f, 100f, 410f, 112f),
            PxBox(50f, 120f, 200f, 132f), PxBox(260f, 120f, 410f, 132f),
        )
        val spans = TextSnap.spans(listOf(Vec(60f, 106f), Vec(180f, 126f)), cols)
        assertTrue(spans.isNotEmpty())
        assertTrue(spans.all { it.x1 <= 200f })
    }

    @Test
    fun dragOnBlankPageFallsBack() {
        assertTrue(TextSnap.spans(listOf(Vec(100f, 400f), Vec(300f, 400f)), runs).isEmpty())
        assertTrue(TextSnap.spans(listOf(Vec(100f, 106f), Vec(300f, 106f)), emptyList()).isEmpty())
    }

    @Test
    fun strokeEndsInsetForRoundCaps() {
        val s = TextSnap.spans(listOf(Vec(100f, 106f), Vec(200f, 106f)), runs)[0]
        val e = s.strokeEnds()
        assertEquals(100f + s.height / 2f, e[0], 0.01f)
        assertEquals(200f - s.height / 2f, e[2], 0.01f)
    }
}
