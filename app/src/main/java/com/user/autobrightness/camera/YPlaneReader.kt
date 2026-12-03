package com.user.autobrightness.camera

import android.media.Image

object YPlaneReader {

    /** Медиана яркости (0..1) по центральной части кадра YUV_420_888. */
    fun medianY(image: Image, roiFraction: Float = 0.5f, step: Int = 4, percentile: Float = 0.5f): Float {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height

        val cx = width / 2
        val cy = height / 2
        val rw = (width * roiFraction / 2).toInt().coerceAtLeast(1)
        val rh = (height * roiFraction / 2).toInt().coerceAtLeast(1)
        val x0 = (cx - rw).coerceAtLeast(0)
        val x1 = (cx + rw).coerceAtMost(width)
        val y0 = (cy - rh).coerceAtLeast(0)
        val y1 = (cy + rh).coerceAtMost(height)

        val samples = ArrayList<Int>(Math.max(1, ((x1 - x0) / step) * ((y1 - y0) / step)))
        for (y in y0 until y1 step step) {
            for (x in x0 until x1 step step) {
                val idx = y * rowStride + x * pixelStride
                if (idx in 0 until buffer.limit()) {
                    samples.add(buffer.get(idx).toInt() and 0xFF)
                }
            }
        }
        if (samples.isEmpty()) return 0f
        samples.sort()
        val idx = ((samples.size - 1) * percentile.coerceIn(0f, 1f)).toInt()
        return samples[idx] / 255f
    }
}
