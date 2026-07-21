package com.tomclaw.knopochki.draw

/**
 * Токены формы Material 3 — радиусы скругления в dp.
 *
 * В TCUILite скруглений не было вовсе: рамки собирались из `drawLine`,
 * потому что MIDP не умел ни сглаживания, ни round rect. На Android
 * `drawRoundRect` аппаратный, поэтому весь M3 рисуется практически даром.
 */
object Shape {
    const val NONE = 0f
    const val EXTRA_SMALL = 4f
    const val SMALL = 8f
    const val MEDIUM = 12f
    const val LARGE = 16f
    const val EXTRA_LARGE = 28f

    /** Таблетка: радиус равен половине высоты. */
    const val FULL = -1f

    /** Переводит токен в пиксельный радиус для конкретной высоты. */
    fun resolve(token: Float, heightPx: Float, density: Float): Float =
        if (token < 0f) heightPx / 2f else token * density
}
