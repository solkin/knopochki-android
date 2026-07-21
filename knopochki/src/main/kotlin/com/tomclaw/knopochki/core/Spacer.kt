package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.View

/**
 * Пустое место заданного размера.
 *
 * Нужен там, где промежуток не одинаков по всему ряду и `spacingDp`
 * контейнера не подходит: один зазор шире прочих, между двумя группами
 * кнопок разрыв, под последним пунктом отбивка.
 *
 * Размер один на обе оси, потому что осмысленной всегда оказывается ровно
 * одна: в колонке это высота, в ряду — ширина, а поперёк контейнер и так
 * задаёт размер сам. Второе число было бы всегда лишним.
 *
 * Без размера, но с весом, разводит соседей по краям: `add(Spacer(),
 * weight = 1f)` между двумя узлами прижмёт их к противоположным концам.
 */
class Spacer(private val sizeDp: Float = 0f) : Node() {

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        val size = ui.dp(sizeDp).toInt()
        setMeasured(resolve(widthSpec, size), resolve(heightSpec, size))
    }

    /** Рисовать нечего — в этом весь смысл узла. */
    override fun draw(canvas: Canvas, ui: UiContext) = Unit

    private fun resolve(spec: Int, wanted: Int): Int {
        val size = View.MeasureSpec.getSize(spec)
        return when (View.MeasureSpec.getMode(spec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, wanted)
            else -> wanted
        }
    }
}
