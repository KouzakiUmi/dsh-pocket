package io.github.kouzakiumi.dsh_pocket.launch

internal object LaunchClips {
    /** The poster's long side at most: a phone screen's. */
    private const val POSTER_SIDE = 1440

    /** The frame as shown: a quarter turn swaps the stored width and height. */
    fun shown(width: Int, height: Int, rotation: Int): Pair<Int, Int> =
        if (rotation(rotation) == 90 || rotation(rotation) == 270) height to width else width to height

    /** Normalized clockwise video rotation in quarter turns (0, 90, 180, 270). */
    fun rotation(degrees: Int): Int = when (((degrees % 360) + 360) % 360) {
        90 -> 90
        180 -> 180
        270 -> 270
        else -> 0
    }

    fun posterSize(width: Int, height: Int): Pair<Int, Int> {
        val long = maxOf(width, height)
        if (long <= POSTER_SIDE) return width to height
        val scale = POSTER_SIDE.toDouble() / long
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }
}
