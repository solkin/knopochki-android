package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Role

/**
 * Разделитель M3.
 *
 * Толщина задана в dp, а не в одном физическом пикселе: волосяная линия
 * на 3x-экране почти не видна, и список рассыпается на глаз.
 *
 * [insetStartDp] нужен спискам: линия начинается там же, где текст, и
 * читается как граница между строками, а не как черта поперёк экрана.
 *
 * Для сервисов доступности узел намеренно невидим — [accessibilityLabel]
 * остаётся null. Озвучивать здесь нечего, а лишний элемент в дереве
 * удлиняет обход и ничего не добавляет.
 */
class Divider(
    private val insetStartDp: Float = 0f,
) : Node() {

    private val line = RectF()
    private var insetPx = 0f

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        insetPx = ui.dp(insetStartDp)
        val size = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            // Своей ширины у линии нет: сколько предложили, столько и займёт.
            View.MeasureSpec.EXACTLY, View.MeasureSpec.AT_MOST -> size
            else -> 0
        }
        // Округление вниз на плотности ниже единицы съело бы линию целиком.
        setMeasured(width, maxOf(1, ui.dp(THICKNESS_DP).toInt()))
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        line.set(
            (l + insetPx).coerceAtMost(r.toFloat()),
            t.toFloat(),
            r.toFloat(),
            b.toFloat(),
        )
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        canvas.drawRect(line, ui.fillRole(Role.OUTLINE_VARIANT))
    }

    private companion object {
        const val THICKNESS_DP = 1f
    }
}
