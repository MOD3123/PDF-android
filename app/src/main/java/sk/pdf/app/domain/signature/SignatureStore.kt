// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.signature

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID

/** One point of a stroke, in the signature's own coordinate space (top-left origin, y down). */
class SigPoint(val x: Float, val y: Float)

/**
 * A signature kept as vectors, so it can be rendered sharp at any size and exported as SVG.
 * Coordinates lie in 0..width x 0..height; strokeWidth is in the same units.
 */
class StoredSignature(
    val id: String,
    val name: String,
    val createdAt: Long,
    val width: Float,
    val height: Float,
    val strokeWidth: Float,
    val argb: Int,
    val strokes: List<List<SigPoint>>,
) {
    fun renamed(newName: String) = StoredSignature(id, newName, createdAt, width, height, strokeWidth, argb, strokes)
}

enum class SignatureFormat(val extension: String, val mime: String) {
    PNG("png", "image/png"),
    JPG("jpg", "image/jpeg"),
    SVG("svg", "image/svg+xml"),
}

/** Signatures saved inside the app (private storage, one JSON file each). */
object SignatureStore {

    private const val DIR = "signature_library"
    private const val EXPORT_WIDTH_PX = 1200
    private const val MAX_POINTS = 20000

    private fun dir(context: Context): File =
        File(context.filesDir, DIR).also { it.mkdirs() }

    /** Newest first. Blocking (small files): call off the main thread. */
    fun list(context: Context): List<StoredSignature> =
        (dir(context).listFiles { f -> f.extension == "json" } ?: emptyArray())
            .mapNotNull { runCatching { parse(it.readText()) }.getOrNull() }
            .sortedByDescending { it.createdAt }

    fun get(context: Context, id: String): StoredSignature? =
        runCatching { parse(File(dir(context), "$id.json").readText()) }.getOrNull()

    fun save(context: Context, sig: StoredSignature) {
        // written to a temp file first so a crash never leaves half a signature behind
        val target = File(dir(context), "${sig.id}.json")
        val tmp = File(dir(context), "${sig.id}.tmp")
        tmp.writeText(toJson(sig).toString())
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun delete(context: Context, id: String) {
        File(dir(context), "$id.json").delete()
    }

    /** "Signature 3": the first number not in use. */
    fun nextName(context: Context, prefix: String): String {
        val used = list(context).map { it.name }.toSet()
        var n = 1
        while ("$prefix $n" in used) n++
        return "$prefix $n"
    }

    /**
     * Turns what was drawn on a pad (any pixel space) into a signature trimmed to its ink.
     * Returns null when there is nothing worth keeping.
     */
    fun fromDrawing(
        name: String,
        strokes: List<List<SigPoint>>,
        strokePx: Float,
        argb: Int,
    ): StoredSignature? {
        val pts = strokes.flatten()
        if (pts.isEmpty()) return null
        val pad = strokePx
        val minX = pts.minOf { it.x } - pad
        val minY = pts.minOf { it.y } - pad
        val w = pts.maxOf { it.x } + pad - minX
        val h = pts.maxOf { it.y } + pad - minY
        if (w < 2f || h < 2f) return null
        val moved = strokes.filter { it.isNotEmpty() }.map { s -> s.map { SigPoint(it.x - minX, it.y - minY) } }
        return StoredSignature(UUID.randomUUID().toString(), name, System.currentTimeMillis(), w, h, strokePx, argb, moved)
    }

    // ---- Rendering and export -----------------------------------------------------------

    /** A bitmap `widthPx` wide; `background` null keeps it transparent. */
    fun toBitmap(sig: StoredSignature, widthPx: Int = EXPORT_WIDTH_PX, background: Int? = null): Bitmap {
        val k = widthPx / sig.width
        val bmp = Bitmap.createBitmap(
            widthPx.coerceAtLeast(1), (sig.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bmp)
        if (background != null) canvas.drawColor(background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = sig.strokeWidth * k
            color = sig.argb
        }
        for (s in sig.strokes) {
            if (s.isEmpty()) continue
            val path = Path()
            path.moveTo(s[0].x * k, s[0].y * k)
            if (s.size == 1) path.lineTo(s[0].x * k + 0.1f, s[0].y * k)
            for (i in 1 until s.size) {
                // curve through the midpoints: smoother than straight segments
                val mx = (s[i - 1].x + s[i].x) / 2f * k
                val my = (s[i - 1].y + s[i].y) / 2f * k
                path.quadTo(s[i - 1].x * k, s[i - 1].y * k, mx, my)
            }
            path.lineTo(s.last().x * k, s.last().y * k)
            canvas.drawPath(path, paint)
        }
        return bmp
    }

    fun toSvg(sig: StoredSignature): String {
        fun f(v: Float) = String.format(Locale.US, "%.2f", v)
        val color = String.format(Locale.US, "#%06X", sig.argb and 0xFFFFFF)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${f(sig.width)}\" height=\"${f(sig.height)}\" ")
        sb.append("viewBox=\"0 0 ${f(sig.width)} ${f(sig.height)}\">\n")
        sb.append("  <title>").append(escape(sig.name)).append("</title>\n")
        sb.append("  <g fill=\"none\" stroke=\"$color\" stroke-width=\"${f(sig.strokeWidth)}\" ")
        sb.append("stroke-linecap=\"round\" stroke-linejoin=\"round\">\n")
        for (s in sig.strokes) {
            if (s.isEmpty()) continue
            if (s.size == 1) {
                sb.append("    <path d=\"M${f(s[0].x)} ${f(s[0].y)}l0.01 0\"/>\n")
                continue
            }
            sb.append("    <path d=\"M${f(s[0].x)} ${f(s[0].y)}")
            for (i in 1 until s.size) {
                val mx = (s[i - 1].x + s[i].x) / 2f
                val my = (s[i - 1].y + s[i].y) / 2f
                sb.append("Q${f(s[i - 1].x)} ${f(s[i - 1].y)} ${f(mx)} ${f(my)}")
            }
            sb.append("L${f(s.last().x)} ${f(s.last().y)}\"/>\n")
        }
        sb.append("  </g>\n</svg>\n")
        return sb.toString()
    }

    /** The file content for an export. JPG gets a white background (it has no transparency). */
    fun export(sig: StoredSignature, format: SignatureFormat): ByteArray = when (format) {
        SignatureFormat.SVG -> toSvg(sig).toByteArray(Charsets.UTF_8)
        SignatureFormat.PNG -> encode(toBitmap(sig), Bitmap.CompressFormat.PNG, 100)
        SignatureFormat.JPG -> encode(toBitmap(sig, background = android.graphics.Color.WHITE), Bitmap.CompressFormat.JPEG, 92)
    }

    /** A safe file name for an export, e.g. "Signature_1.png". */
    fun fileName(sig: StoredSignature, format: SignatureFormat): String {
        val base = sig.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").trim('_').ifEmpty { "signature" }
        return "$base.${format.extension}"
    }

    private fun encode(bmp: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(format, quality, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    // ---- JSON -----------------------------------------------------------------------------

    private fun toJson(sig: StoredSignature): JSONObject {
        val strokes = JSONArray()
        for (s in sig.strokes) {
            // flat [x0, y0, x1, y1, ...] keeps the file small
            val arr = JSONArray()
            for (p in s.take(MAX_POINTS)) {
                arr.put(Math.round(p.x * 100f) / 100.0)
                arr.put(Math.round(p.y * 100f) / 100.0)
            }
            strokes.put(arr)
        }
        return JSONObject()
            .put("v", 1)
            .put("id", sig.id)
            .put("name", sig.name)
            .put("created", sig.createdAt)
            .put("w", sig.width.toDouble())
            .put("h", sig.height.toDouble())
            .put("sw", sig.strokeWidth.toDouble())
            .put("color", sig.argb)
            .put("strokes", strokes)
    }

    private fun parse(text: String): StoredSignature {
        val o = JSONObject(text)
        val arr = o.getJSONArray("strokes")
        val strokes = ArrayList<List<SigPoint>>()
        for (i in 0 until arr.length()) {
            val flat = arr.getJSONArray(i)
            val pts = ArrayList<SigPoint>(flat.length() / 2)
            var j = 0
            while (j + 1 < flat.length()) {
                pts.add(SigPoint(flat.getDouble(j).toFloat(), flat.getDouble(j + 1).toFloat()))
                j += 2
            }
            strokes.add(pts)
        }
        return StoredSignature(
            id = o.getString("id"),
            name = o.optString("name", "Signature"),
            createdAt = o.optLong("created", 0L),
            width = o.getDouble("w").toFloat(),
            height = o.getDouble("h").toFloat(),
            strokeWidth = o.getDouble("sw").toFloat(),
            argb = o.optInt("color", android.graphics.Color.BLACK),
            strokes = strokes,
        )
    }
}
