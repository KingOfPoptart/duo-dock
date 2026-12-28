package io.github.kingofpoptart.duodock

/** A display to copy from. [left] skips a border, [squeeze] undoes a horizontal stretch. */
data class Source(val displayId: Int, val width: Int, val height: Int, val left: Int = 0, val squeeze: Float = 1f) {
    companion object {
        /**
         * A second screen that a game opened on the monitor, to be shown in the shape of the real one.
         * [margin] is the empty share on each side of the picture, null while unknown.
         */
        fun borrowed(displayId: Int, w: Int, h: Int, like: Source, margin: Float?): Source {
            val fit = h * like.width / like.height
            if (fit >= w) return Source(displayId, w, h)
            val centred = (w - fit) / 2
            // A picture that reaches the edges was stretched. Otherwise the game kept its shape and only the sides go.
            if (margin != null && margin < 0.02f) return Source(displayId, w, h, squeeze = fit / w.toFloat())
            val left = if (margin == null) centred else (w * margin).toInt().coerceIn(0, centred)
            return Source(displayId, w - 2 * left, h, left)
        }
    }
}

/** Where one mirrored screen lands on the monitor, in monitor pixels. */
data class Tile(val source: Source, val x: Float, val y: Float, val width: Float, val height: Float)

object Layout {
    private data class Box(val x: Float, val y: Float, val w: Float, val h: Float)

    /** [sources] is ordered top screen first. Later tiles are drawn above earlier ones. */
    fun compute(p: Profile, sources: List<Source>, outW: Int, outH: Int): List<Tile> {
        if (sources.isEmpty() || outW <= 0 || outH <= 0 || p.view == View.SYSTEM) return emptyList()
        val top = sources[0]
        val bottom = sources.getOrNull(1)
        // Lay out on a canvas with the panel's real shape, then squeeze it into the signal.
        val h = outH.toFloat()
        val w = if (p.panelAspect > 0f) h * p.panelAspect else outW.toFloat()
        val squeeze = outW / w
        val full = Box(0f, 0f, w, h)

        val placed: List<Pair<Source, Box>> = if (p.view == View.TOP || bottom == null) {
            listOf(top to full)
        } else if (p.view == View.BOTTOM) {
            listOf(bottom to full)
        } else {
            val main = if (p.swap) bottom else top
            val other = if (p.swap) top else bottom
            val s = p.split / 100f
            when (p.view) {
                View.SIDE -> listOf(main to Box(0f, 0f, w * s, h), other to Box(w * s, 0f, w * (1 - s), h))
                View.STACK -> listOf(main to Box(0f, 0f, w, h * s), other to Box(0f, h * s, w, h * (1 - s)))
                else -> {
                    val f = fit(other, Box(0f, 0f, w * (1 - s), h * (1 - s)))
                    listOf(main to full, other to Box(w - f.w, h - f.h, f.w, f.h))
                }
            }
        }
        return placed.mapIndexed { i, (src, box) ->
            val inset = p.view == View.PIP && i == 1
            val b = if (p.fill && !inset) box else fit(src, box)
            Tile(src, b.x * squeeze, b.y, b.w * squeeze, b.h)
        }
    }

    /** What a built-in screen shows: null for its own picture, nothing for black. [sources] as in [compute]. */
    fun panel(p: Profile, index: Int, sources: List<Source>, panel: Source = sources[index]): List<Tile>? {
        val own = sources[index]
        val other = sources.getOrNull(1 - index) ?: return null
        val show = when (if (index == 0) p.topPanel else p.bottomPanel) {
            Panel.OWN -> if (own.displayId == panel.displayId) return null else own
            Panel.BLANK -> return emptyList()
            Panel.OTHER -> other
        }
        return fit(show, Box(0f, 0f, panel.width.toFloat(), panel.height.toFloat())).let { listOf(Tile(show, it.x, it.y, it.w, it.h)) }
    }

    private fun fit(s: Source, b: Box): Box {
        val shape = s.width * s.squeeze
        val k = minOf(b.w / shape, b.h / s.height)
        val w = shape * k
        val h = s.height * k
        return Box(b.x + (b.w - w) / 2, b.y + (b.h - h) / 2, w, h)
    }
}
