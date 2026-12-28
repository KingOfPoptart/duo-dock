package io.github.kingofpoptart.duodock

import kotlin.math.abs

/** Compares what the monitor asks for with what it is being sent. */
object AutoFix {
    data class Result(val problems: List<String>, val profile: Profile)

    /** True when the signal has the monitor's full height but only half of its width. */
    fun isHalfWidth(mode: Mode?, edid: Edid?) =
        mode != null && edid != null && mode.width * 2 == edid.preferred.width && mode.height == edid.preferred.height

    /** The shape to correct for, or 0 when the monitor shows the signal without stretching it. */
    fun aspect(p: Profile, mode: Mode?, edid: Edid?): Float = when {
        p.panelAspect > 0f -> p.panelAspect
        p.panelAspect < 0f -> 0f
        isHalfWidth(mode, edid) -> edid!!.aspect
        else -> 0f
    }

    /** The lock that cancels the turn the firmware adds for signals that are taller than wide. */
    fun upright(installOrientation: Int) = (4 - installOrientation) % 4

    /** The Duo can only drive 4K while its bottom screen is off. */
    fun needsBottomOff(m: Mode?) = m != null && m.width >= 3840

    /** 4K formats are not listed while the bottom screen is on, so they come from the monitor's own list. */
    fun hidden(s: Screen, edid: Edid?) = edid?.modes.orEmpty().filter { needsBottomOff(it) && s.modes.none(it::sameAs) }

    fun run(s: Screen, edid: Edid?, p: Profile, bad: List<Mode>): Result {
        val problems = mutableListOf<String>()
        val portraitPanel = edid != null && edid.aspect < 1f
        if (s.rotation != upright(s.installOrientation) && !portraitPanel) problems += "The picture was turned sideways."
        val now = s.mode
        val half = isHalfWidth(now, edid)
        val best = best(s, edid, bad)
        val wrongShape = now != null && edid != null && !half && !sameShape(now, edid.preferred)
        val slow = now != null && best != null && now.hz < 49 && best.hz > 49
        val lowRes = now != null && best != null && !needsBottomOff(best) && area(now) < area(best)
        if (half) problems += "The monitor was getting half of its width, so the picture was stretched."
        if (wrongShape) problems += "The resolution didn't match the monitor's shape."
        if (slow) problems += "The picture was limited to ${Math.round(now!!.hz)} frames per second."
        if (lowRes && !half && !wrongShape) problems += "The monitor can show a higher resolution."

        val rejected = now != null && bad.any(now::sameAs)
        return Result(
            problems,
            p.copy(
                rotation = if (portraitPanel) p.rotation else -1,
                mode = if (half || wrongShape || slow || lowRes || rejected) best ?: p.mode else p.mode,
                panelAspect = 0f,
                fill = false,
            ),
        )
    }

    private fun area(m: Mode) = m.width.toLong() * m.height
    private fun sameShape(a: Mode, b: Mode) = abs(a.width * b.height / (a.height * b.width).toFloat() - 1) < 0.03f

    /** The sharpest smooth format that fits the monitor, keeps the bottom screen on and has not failed before. */
    fun best(s: Screen, edid: Edid?, bad: List<Mode>): Mode? {
        val want = edid?.preferred
        return (s.modes + hidden(s, edid)).filter { m -> bad.none(m::sameAs) && !isHalfWidth(m, edid) }.minWithOrNull(
            compareBy<Mode> { want != null && !sameShape(it, want) }
                .thenBy { want != null && it.width > want.width }
                .thenBy { needsBottomOff(it) }
                .thenBy { it.hz < 49 }
                // Fast modes the monitor did not ask for are the likeliest to give a black screen.
                .thenBy { it.hz > maxOf(60f, want?.hz ?: 0f) + 1 }
                .thenByDescending(::area)
                .thenBy { abs(it.hz - 60f) }
        )
    }
}
