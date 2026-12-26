package io.github.kouzakiumi.dsh_pocket.qr

// A QR symbol fits well below this bound. Avoid guessing which of several
// distinct offers in a photo the user meant to authorize.
internal fun singleQr(values: List<String?>): String? =
    values.mapNotNull { it?.trim()?.takeIf { s -> s.length in 1..8192 } }.distinct().singleOrNull()

/** Bound decoded pixels even for a high-resolution screenshot from a document provider. */
internal fun qrSampleSize(width: Int, height: Int): Int {
    require(width in 1..65536 && height in 1..65536)
    var sample = 1
    while (maxOf(width, height) / sample > 2560 ||
        width.toLong() * height / sample / sample > 4_194_304L
    ) sample *= 2
    return sample
}
