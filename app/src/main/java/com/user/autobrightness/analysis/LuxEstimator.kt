package com.user.autobrightness.analysis

import kotlin.math.abs

class LuxEstimator(var alpha: Float = 0.15f, var hysteresisPct: Float = 3f) {
    private var smoothed: Float? = null
    private var lastEmitted: Float? = null

    fun feed(rawLux: Float): Float? {
        val prev = smoothed
        val next = if (prev == null) rawLux else alpha * rawLux + (1 - alpha) * prev
        smoothed = next

        val last = lastEmitted
        if (last == null || abs(next - last) >= hysteresisPct / 100f) {
            lastEmitted = next
            return next
        }
        return null
    }
}
