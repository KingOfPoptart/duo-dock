package io.github.kingofpoptart.duodock

import android.view.SurfaceControl
import io.github.kingofpoptart.duodock.Hidden.color
import io.github.kingofpoptart.duodock.Hidden.crop
import io.github.kingofpoptart.duodock.Hidden.move
import io.github.kingofpoptart.duodock.Hidden.scale
import io.github.kingofpoptart.duodock.Hidden.stack
import io.github.kingofpoptart.duodock.Hidden.swallowTouches

/**
 * Draws live copies of the built-in screens above everything else on one display.
 * Android passes touches on a copy to the original window. With [below], the copies stay under the gesture
 * detectors, which would otherwise not see touches that start on a copy.
 */
class Compositor(private val below: SurfaceControl? = null) {
    private var layers = emptyList<SurfaceControl>()
    private var shown: Any? = null

    /** No tiles gives a black screen. */
    fun show(out: Screen, tiles: List<Tile>) {
        val want = listOf(out.id, out.layerStack, out.width, out.height, tiles)
        if (want == shown) return
        val made = mutableListOf<SurfaceControl>()
        val t = SurfaceControl.Transaction()
        try {
            val root = Hidden.layer("DuoDock", below, false).also(made::add)
            val black = Hidden.layer("DuoDock background", root, true).also(made::add)
            if (below == null) {
                t.stack(root, out.layerStack)
                t.setLayer(root, Int.MAX_VALUE - 1)
            } else {
                t.setLayer(below, 0)
                t.setLayer(root, -1)
            }
            t.color(black, floatArrayOf(0f, 0f, 0f))
            t.crop(black, out.width, out.height)
            t.setLayer(black, 0)
            if (below != null) t.swallowTouches(black, out.id)
            t.setVisibility(black, true)
            tiles.forEachIndexed { i, tile ->
                val box = Hidden.layer("DuoDock screen ${tile.source.displayId}", root, false).also(made::add)
                val copy = Hidden.mirror(tile.source.displayId).also(made::add)
                t.reparent(copy, box)
                t.setVisibility(copy, true)
                t.move(copy, -tile.source.left.toFloat(), 0f)
                t.crop(box, tile.source.width, tile.source.height)
                t.scale(box, tile.width / tile.source.width, tile.height / tile.source.height)
                t.move(box, tile.x, tile.y)
                t.setLayer(box, i + 1)
                t.setVisibility(box, true)
            }
            t.setVisibility(root, true)
            // Swap old for new in one frame so the monitor does not flicker.
            layers.firstOrNull()?.let { t.reparent(it, null) }
            t.apply()
        } catch (e: Throwable) {
            made.forEach { it.release() }
            throw e
        }
        layers.forEach { it.release() }
        layers = made
        shown = want
    }

    fun clear() {
        if (layers.isNotEmpty()) {
            SurfaceControl.Transaction().reparent(layers.first(), null).apply()
            layers.forEach { it.release() }
        }
        layers = emptyList()
        shown = null
    }
}
