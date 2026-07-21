package com.tomclaw.knopochki.draw

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.tomclaw.knopochki.theme.ColorMath

/**
 * Уровни высоты Material 3.
 *
 * Тень собирается из двух слоёв: узкой контрастной «ключевой» (свет
 * сверху) и широкой мягкой «окружающей». Одним слоем это не подделать —
 * получается либо грязное пятно, либо тонкая полоска у самой кромки.
 *
 * **Про плотность.** Числа подобраны не по веб-спецификации Material, а
 * по тому, что реально рисует платформа: обычная `View` с `elevation`
 * замерена на том же силуэте и фоне, наши значения подогнаны под неё.
 * Веб-альфы (0.30 ключевая, 0.15 окружающая) на Android дают тень
 * вчетверо плотнее системной — рядом с настоящими элементами такое
 * читается как чужое.
 *
 * Заодно альфа растёт вместе с высотой. Раньше она была постоянной, и
 * уровень выдавала только ширина пятна: тени 1dp и 6dp отличались
 * размытием, но не насыщенностью, чего в жизни не бывает.
 */
object Elevation {

    const val LEVEL_0 = 0
    const val LEVEL_1 = 1
    const val LEVEL_2 = 2
    const val LEVEL_3 = 3
    const val LEVEL_4 = 4
    const val LEVEL_5 = 5

    /** По уровню: сдвиг, размытие, раздутие — в dp. */
    private val KEY = arrayOf(
        floatArrayOf(0f, 0f, 0f),
        floatArrayOf(1f, 1.5f, 0f),
        floatArrayOf(1f, 3f, 0f),
        floatArrayOf(2f, 5f, 0f),
        floatArrayOf(3f, 7f, 0f),
        floatArrayOf(4f, 9f, 0f),
    )

    private val AMBIENT = arrayOf(
        floatArrayOf(0f, 0f, 0f),
        floatArrayOf(1f, 2f, 0f),
        floatArrayOf(2f, 5f, 0f),
        floatArrayOf(4f, 9f, 1f),
        floatArrayOf(6f, 12f, 1f),
        floatArrayOf(8f, 16f, 2f),
    )

    /**
     * Прозрачность слоёв по уровню. Совокупная плотность в точке, где оба
     * слоя накрывают друг друга, равна `1 − (1−ключевая)(1−окружающая)` и
     * повторяет замер платформы: ~0.09 на уровне 1 и ~0.16 на уровне 3.
     */
    private val KEY_ALPHA = floatArrayOf(0f, 0.068f, 0.117f, 0.135f, 0.147f, 0.160f)
    private val AMBIENT_ALPHA = floatArrayOf(0f, 0.034f, 0.058f, 0.068f, 0.074f, 0.080f)

    /** Тень для скруглённого прямоугольника. [shadowColor] — роль `shadow` схемы. */
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        cornerPx: Float,
        level: Int,
        shadowColor: Int,
        density: Float,
        paint: Paint,
    ) {
        val index = level.coerceIn(0, KEY.size - 1)
        if (index == 0) return

        val ambient = AMBIENT[index]
        ShadowCache.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = cornerPx,
            blurPx = ambient[1] * density,
            spreadPx = ambient[2] * density,
            offsetY = ambient[0] * density,
            shadowColor = ColorMath.withAlpha(shadowColor, AMBIENT_ALPHA[index]),
            paint = paint,
        )

        val key = KEY[index]
        ShadowCache.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = cornerPx,
            blurPx = key[1] * density,
            spreadPx = key[2] * density,
            offsetY = key[0] * density,
            shadowColor = ColorMath.withAlpha(shadowColor, KEY_ALPHA[index]),
            paint = paint,
        )
    }
}
