package io.github.kingofpoptart.duodock

import android.graphics.Bitmap
import android.graphics.Color

/** Finds out how much of a display's width a game really uses, by looking at a tiny copy now and then. */
class EdgeWatch(val displayId: Int) {
    private val copy = Hidden.mirror(displayId)
    private var margin: Float? = null
    private var next = 0L

    /** Dark scenes say nothing about the edges, so only the widest picture so far counts. */
    fun margin(w: Int, h: Int, now: Long): Float? {
        if (now >= next && margin != 0f) {
            next = now + if (margin == null) 200 else 1000
            Hidden.thumbnail(copy, w, h, SCALE)?.let { b ->
                empty(b)?.let { m -> margin = minOf(margin ?: 1f, m) }
                b.recycle()
            }
        }
        return margin
    }

    fun close() = copy.release()

    private fun empty(b: Bitmap): Float? {
        val row = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return emptySides(b.width, b.height) { x, y -> row[y * b.width + x].let { maxOf(Color.red(it), Color.green(it), Color.blue(it)) > DARK } }
    }

    companion object {
        private const val SCALE = 0.05f
        private const val DARK = 24

        /** Share of empty columns on the narrower side, null for a completely empty picture. */
        fun emptySides(w: Int, h: Int, lit: (Int, Int) -> Boolean): Float? {
            val used = (0 until w).filter { x -> (0 until h).any { y -> lit(x, y) } }
            if (used.isEmpty()) return null
            return minOf(used.first(), w - 1 - used.last()) / w.toFloat()
        }
    }
}

/** Whether a raw RGBA screenshot, as screencap writes it, has no picture at all. False for anything incomplete. */
fun isBlack(raw: ByteArray, pixels: Int): Boolean {
    val header = raw.size - pixels * 4
    if (pixels <= 0 || header !in 12..16) return false
    return (header until raw.size).all { (it - header) % 4 == 3 || (raw[it].toInt() and 255) < 8 }
}
