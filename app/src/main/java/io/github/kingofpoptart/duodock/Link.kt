package io.github.kingofpoptart.duodock

/** What the display driver really sends over the cable, which is not always what Android reports. */
data class Link(val resolution: String, val lanes: Int, val laneKbit: Long, val clockKhz: Long, val bpp: Int) {
    /**
     * True when the picture is too big for the cable as it is. The driver then compresses it with hardware that the Duo's
     * top screen needs as well, and one of the two stays dark.
     */
    val compressed get() = clockKhz * bpp > lanes * laneKbit

    companion object {
        /** Reads the driver's dp_debug file. */
        fun parse(s: String): Link? {
            fun v(k: String) = Regex("(?m)^\\s*$k=(\\S+)").find(s)?.groupValues?.get(1)
            fun n(k: String) = v(k)?.takeWhile(Char::isDigit)?.toLongOrNull()
            // link_rate is in units of 10 kbit/s, and 8 of 10 transferred bits are picture.
            return Link(v("resolution") ?: return null, n("num_lanes")?.toInt() ?: return null, (n("link_rate") ?: return null) * 8,
                n("pclock") ?: return null, n("bpp")?.toInt() ?: return null)
        }
    }
}
