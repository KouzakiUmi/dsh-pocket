package io.github.kouzakiumi.dsh_pocket.media

import android.graphics.Matrix
import android.media.ExifInterface

/** BitmapFactory leaves EXIF orientation to the caller. Rotate first, then mirror horizontally. */
data class ExifTransform(val degrees: Int, val mirror: Boolean) {
    val swapsAxes: Boolean get() = degrees == 90 || degrees == 270

    fun applyTo(matrix: Matrix): Matrix = matrix.apply {
        if (degrees != 0) postRotate(degrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }

    companion object {
        fun from(orientation: Int): ExifTransform = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> ExifTransform(90, false)
            ExifInterface.ORIENTATION_ROTATE_180 -> ExifTransform(180, false)
            ExifInterface.ORIENTATION_ROTATE_270 -> ExifTransform(270, false)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifTransform(0, true)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifTransform(180, true)
            ExifInterface.ORIENTATION_TRANSPOSE -> ExifTransform(90, true)
            ExifInterface.ORIENTATION_TRANSVERSE -> ExifTransform(270, true)
            else -> ExifTransform(0, false)
        }
    }
}
