package com.user.autobrightness.mapping

/**
 * Линейное отображение яркости кадра в яркость подсветки.
 * darkAt  — при какой яркости кадра подсветка становится минимальной
 * brightAt — при какой яркости кадра подсветка становится максимальной
 */
class BrightnessMapper(
    var min: Int = 5,
    var max: Int = 100,
    var darkAt: Float = 0.08f,
    var brightAt: Float = 0.45f
) {
    fun map(lux: Float): Int {
        val span = (brightAt - darkAt).coerceAtLeast(0.01f)
        val t = ((lux - darkAt) / span).coerceIn(0f, 1f)
        val level = min + (t * (max - min)).toInt()
        return level.coerceIn(min, max)
    }
}
