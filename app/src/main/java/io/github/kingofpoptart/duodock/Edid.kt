package io.github.kingofpoptart.duodock

import kotlin.math.abs

/** What a monitor or TV says about itself. */
data class Edid(
    val maker: String,
    val name: String,
    /** Picture size in centimetres, 0 when the monitor does not say. */
    val widthCm: Int,
    val heightCm: Int,
    /** The format the monitor asks for. */
    val preferred: Mode,
    val modes: List<Mode>,
) {
    /** Width / height of the glass. Falls back to the preferred format, since projectors report no size. */
    val aspect: Float
        get() {
            val signal = preferred.width / preferred.height.toFloat()
            if (widthCm <= 0 || heightCm <= 0) return signal
            val size = widthCm / heightCm.toFloat()
            // Sizes are rounded to whole centimetres and some TVs report nonsense.
            return if (abs(size / signal - 1) < 0.08f) signal else size.takeIf { it in 0.3f..4f } ?: signal
        }

    companion object {
        /** CTA-861 video codes that matter for consumer screens. */
        private val VIC = mapOf(
            2 to Mode(720, 480, 59.94f), 3 to Mode(720, 480, 59.94f), 4 to Mode(1280, 720, 60f), 16 to Mode(1920, 1080, 60f),
            17 to Mode(720, 576, 50f), 18 to Mode(720, 576, 50f), 19 to Mode(1280, 720, 50f), 31 to Mode(1920, 1080, 50f),
            32 to Mode(1920, 1080, 24f), 33 to Mode(1920, 1080, 25f), 34 to Mode(1920, 1080, 30f),
            63 to Mode(1920, 1080, 120f), 64 to Mode(1920, 1080, 100f),
            93 to Mode(3840, 2160, 24f), 94 to Mode(3840, 2160, 25f), 95 to Mode(3840, 2160, 30f),
            96 to Mode(3840, 2160, 50f), 97 to Mode(3840, 2160, 60f), 117 to Mode(3840, 2160, 100f), 118 to Mode(3840, 2160, 120f),
        )

        fun parse(b: ByteArray): Edid? {
            fun u(i: Int) = b[i].toInt() and 0xff
            if (b.size < 128 || u(0) != 0 || (1..6).any { u(it) != 0xff } || u(7) != 0) return null
            if ((0..127).sumOf { u(it) } and 0xff != 0) return null

            fun timing(o: Int): Mode? {
                val clock = u(o) or (u(o + 1) shl 8)
                if (clock == 0 || u(o + 17) and 0x80 != 0) return null // not a timing, or interlaced
                val w = u(o + 2) or ((u(o + 4) and 0xf0) shl 4)
                val wb = u(o + 3) or ((u(o + 4) and 0x0f) shl 8)
                val h = u(o + 5) or ((u(o + 7) and 0xf0) shl 4)
                val hb = u(o + 6) or ((u(o + 7) and 0x0f) shl 8)
                if (w == 0 || h == 0) return null
                return Mode(w, h, clock * 10_000f / ((w + wb) * (h + hb)))
            }

            val id = u(8) shl 8 or u(9)
            val maker = listOf(10, 5, 0).map { 'A' + (((id shr it) and 31) - 1) }.joinToString("")
            var name = ""
            val modes = mutableListOf<Mode>()
            for (o in 54..108 step 18) {
                if (u(o) == 0 && u(o + 1) == 0 && u(o + 3) == 0xfc) {
                    name = (o + 5 until o + 18).map { u(it).toChar() }.takeWhile { it != '\n' }.joinToString("").trim()
                }
                timing(o)?.let(modes::add)
            }
            val preferred = modes.firstOrNull()

            for (block in 1..u(126)) {
                val s = block * 128
                if (b.size < s + 128) break
                if (u(s) != 2 || (0..127).sumOf { u(s + it) } and 0xff != 0) continue
                val timings = u(s + 2)
                var i = s + 4
                while (timings >= 4 && i < s + minOf(timings, 127)) {
                    val length = u(i) and 31
                    if (i + length >= s + 127) break
                    if (u(i) shr 5 == 2) for (k in 1..length) {
                        val v = u(i + k)
                        // Codes 1-64 may carry a "native" flag in the top bit.
                        VIC[if (v in 129..192) v and 0x7f else v]?.let(modes::add)
                    }
                    i += length + 1
                }
                if (timings >= 4) for (o in s + timings..s + 109 step 18) timing(o)?.let(modes::add)
            }
            val first = preferred ?: modes.maxByOrNull { it.width.toLong() * it.height } ?: return null
            val unique = modes.fold(emptyList<Mode>()) { all, m -> if (all.any(m::sameAs)) all else all + m }
            return Edid(maker, name, u(21), u(22), first, unique)
        }
    }
}
