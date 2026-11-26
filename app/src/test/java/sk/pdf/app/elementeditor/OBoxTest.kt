package sk.pdf.app.elementeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.pdf.app.elementeditor.engine.Affine
import sk.pdf.app.elementeditor.engine.FrameOps
import sk.pdf.app.elementeditor.engine.Handle
import sk.pdf.app.elementeditor.engine.OBox
import sk.pdf.app.elementeditor.engine.Vec
import kotlin.math.PI

class OBoxTest {

    private fun box(x: Float, y: Float, w: Float, h: Float) = OBox(Vec(x, y), Vec(w, 0f), Vec(0f, h))

    private fun assertVec(msg: String, x: Float, y: Float, v: Vec) {
        assertEquals("$msg x", x, v.x, 0.01f)
        assertEquals("$msg y", y, v.y, 0.01f)
    }

    @Test
    fun cornerResizeKeepsOppositeCornerFixed() {
        val b = box(10f, 20f, 100f, 50f)
        val corner = Handle.CORNERS[2] // (1,1): far corner
        val r = FrameOps.resize(b, corner, Vec(30f, 10f), lockAspect = false, minLen = 2f)
        assertVec("origin", 10f, 20f, r.o)
        assertEquals(130f, r.width, 0.01f)
        assertEquals(60f, r.height, 0.01f)
    }

    @Test
    fun draggingTheNearCornerMovesTheOriginAndKeepsTheFarCorner() {
        val b = box(10f, 20f, 100f, 50f)
        val near = Handle.CORNERS[0] // (0,0)
        val r = FrameOps.resize(b, near, Vec(20f, 5f), lockAspect = false, minLen = 2f)
        assertVec("far corner", 110f, 70f, r.at(1f, 1f))
        assertEquals(80f, r.width, 0.01f)
        assertEquals(45f, r.height, 0.01f)
    }

    @Test
    fun edgeHandleOnlyChangesOneAxis() {
        val b = box(0f, 0f, 100f, 50f)
        val right = Handle.RIGHT_MID
        val r = FrameOps.resize(b, right, Vec(40f, 999f), lockAspect = false, minLen = 2f)
        assertEquals(140f, r.width, 0.01f)
        assertEquals(50f, r.height, 0.01f)
        assertVec("origin", 0f, 0f, r.o)
    }

    @Test
    fun lockedCornerKeepsAspectRatio() {
        val b = box(0f, 0f, 100f, 50f)
        val r = FrameOps.resize(b, Handle.CORNERS[2], Vec(50f, 0f), lockAspect = true, minLen = 2f)
        assertEquals(r.width / r.height, 2f, 0.001f)
        assertTrue(r.width > 100f)
        assertVec("origin", 0f, 0f, r.o)
    }

    @Test
    fun resizeNeverCollapsesOrFlips() {
        val b = box(0f, 0f, 100f, 50f)
        val r = FrameOps.resize(b, Handle.RIGHT_MID, Vec(-500f, 0f), lockAspect = false, minLen = 4f)
        assertEquals(4f, r.width, 0.01f)
        assertTrue(r.e1.x > 0f)
    }

    @Test
    fun rotatedBoxResizesAlongItsOwnAxes() {
        val upright = box(0f, 0f, 100f, 40f)
        val rot = FrameOps.rotate(upright, upright.center, (PI / 2).toFloat())
        // after 90 degrees the box's first axis points along +y; dragging the right-mid
        // handle "outward" along that axis must lengthen the width, not shear the box
        val out = Vec(0f, 30f)
        val r = FrameOps.resize(rot, Handle.RIGHT_MID, out, lockAspect = false, minLen = 2f)
        assertEquals(130f, r.width, 0.01f)
        assertEquals(40f, r.height, 0.01f)
        // still perpendicular
        assertEquals(0f, r.e1.dot(r.e2), 0.01f)
    }

    @Test
    fun rotationKeepsCentreAndSize() {
        val b = box(10f, 10f, 80f, 20f)
        val r = FrameOps.rotate(b, b.center, 0.7f)
        assertVec("centre", b.center.x, b.center.y, r.center)
        assertEquals(80f, r.width, 0.01f)
        assertEquals(20f, r.height, 0.01f)
    }

    @Test
    fun transformBetweenMapsOldCornersOntoNewOnes() {
        val a = box(10f, 20f, 100f, 50f)
        val b = FrameOps.rotate(FrameOps.resize(a, Handle.CORNERS[2], Vec(40f, 20f), false, 2f), Vec(50f, 50f), 0.5f)
        val t = FrameOps.transformBetween(a, b)
        assertNotNull(t)
        for (s in listOf(0f, 0.3f, 1f)) for (u in listOf(0f, 0.6f, 1f)) {
            val p = a.at(s, u)
            val q = b.at(s, u)
            assertEquals(q.x, t!!.mapX(p.x, p.y), 0.01f)
            assertEquals(q.y, t.mapY(p.x, p.y), 0.01f)
        }
    }

    @Test
    fun snapRotationLandsOnRightAnglesButLeavesOthersAlone() {
        val b = box(0f, 0f, 100f, 40f)
        val near = FrameOps.snapRotation(b, (88.0 * PI / 180.0).toFloat())
        assertEquals(90f, FrameOps.angleDeg(FrameOps.rotate(b, b.center, near)), 0.01f)
        val free = (37.0 * PI / 180.0).toFloat()
        assertEquals(free, FrameOps.snapRotation(b, free), 0.0001f)
    }

    @Test
    fun ofLocalFollowsTheCtmRotation() {
        // 90 degree rotation matrix: local x -> page y
        val ctm = Affine(0f, 1f, -1f, 0f, 100f, 0f)
        val b = OBox.ofLocal(ctm, 0f, 0f, 30f, 10f)
        assertEquals(30f, b.width, 0.01f)
        assertEquals(10f, b.height, 0.01f)
        assertEquals(90f, FrameOps.angleDeg(b), 0.01f)
    }

    @Test
    fun ofPointsIsTightAlongTheGivenAngle() {
        // a 40x10 rectangle rotated 30 degrees
        val a = (30.0 * PI / 180.0)
        val c = Math.cos(a).toFloat()
        val s = Math.sin(a).toFloat()
        fun p(x: Float, y: Float) = floatArrayOf(x * c - y * s, x * s + y * c)
        val pts = p(0f, 0f) + p(40f, 0f) + p(40f, 10f) + p(0f, 10f)
        val b = OBox.ofPoints(pts, 4, a.toFloat())!!
        assertEquals(40f, b.width, 0.01f)
        assertEquals(10f, b.height, 0.01f)
    }

    @Test
    fun containsHonoursSlopAndRotation() {
        val b = FrameOps.rotate(box(0f, 0f, 100f, 10f), Vec(50f, 5f), (PI / 4).toFloat())
        assertTrue(b.contains(b.center))
        // a corner of the axis-aligned bounds lies well outside the rotated box itself
        assertFalse(b.contains(Vec(b.center.x + 35f, b.center.y - 35f)))
        assertTrue(b.contains(Vec(b.center.x, b.center.y + 8f), slop = 6f))
    }

    @Test
    fun inflatedToMinKeepsCentre() {
        val hair = box(0f, 100f, 200f, 2f)
        val i = hair.inflatedToMin(40f)
        assertEquals(hair.center.x, i.center.x, 0.01f)
        assertEquals(hair.center.y, i.center.y, 0.01f)
        assertEquals(200f, i.width, 0.01f)
        assertEquals(40f, i.height, 0.01f)
    }

    @Test
    fun rotateKnobSitsAboveTheHighestEdge() {
        val b = box(100f, 100f, 80f, 40f) // y down: top edge is y = 100
        val k = FrameOps.rotateKnob(b, 30f)
        assertEquals(140f, k.x, 0.01f)
        assertEquals(70f, k.y, 0.01f)
    }

    // The chain the editor really uses: frame from the element's CTM, resize + rotate on the
    // canvas, then a `cm` wrapper c = m * T * m^-1 written before the element. The wrapped
    // element must end up exactly on the new frame.
    @Test
    fun wrapperMatrixLandsTheElementOnTheNewFrame() {
        // an image drawn rotated 20 degrees, scaled 120x60, somewhere on the page
        val a = 20.0 * PI / 180.0
        val m = Affine(
            (120 * Math.cos(a)).toFloat(), (120 * Math.sin(a)).toFloat(),
            (-60 * Math.sin(a)).toFloat(), (60 * Math.cos(a)).toFloat(), 200f, 300f,
        )
        val from = OBox.ofLocal(m, 0f, 0f, 1f, 1f)
        val resized = FrameOps.resize(from, Handle.CORNERS[2], Vec(30f, -10f), lockAspect = true, minLen = 2f)
        val to = FrameOps.rotate(resized, resized.center, 0.6f)
        val t = FrameOps.transformBetween(from, to)!!
        val c = m.then(t).then(m.inverse()!!)
        val newCtm = c.then(m)
        for (u in listOf(0f, 0.5f, 1f)) for (v in listOf(0f, 0.25f, 1f)) {
            val expected = to.at(u, v)
            assertEquals(expected.x, newCtm.mapX(u, v), 0.01f)
            assertEquals(expected.y, newCtm.mapY(u, v), 0.01f)
        }
    }
}
