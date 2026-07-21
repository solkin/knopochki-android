package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Отодвигает содержимое от системных панелей.
 *
 * При edge-to-edge фон рисуется под панелями, а содержимое — нет, и
 * решение это поэлементное: шапка забирает верхнюю вставку себе, список
 * — только нижнюю, чтобы последняя строка не пряталась за навигацией.
 */
class Insets(
    private val child: Node,
    private val applyTop: Boolean = false,
    private val applyBottom: Boolean = true,
    private val applySides: Boolean = true,
) : Node() {

    private var padLeft = 0
    private var padTop = 0
    private var padRight = 0
    private var padBottom = 0

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        padLeft = if (applySides) ui.insetLeft else 0
        padRight = if (applySides) ui.insetRight else 0
        padTop = if (applyTop) ui.insetTop else 0
        padBottom = if (applyBottom) ui.insetBottom else 0

        val width = View.MeasureSpec.getSize(widthSpec)
        val height = View.MeasureSpec.getSize(heightSpec)
        child.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, width - padLeft - padRight),
                View.MeasureSpec.getMode(widthSpec),
            ),
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, height - padTop - padBottom),
                View.MeasureSpec.getMode(heightSpec),
            ),
        )
        // По ширине заполняем заданное окно, но под UNSPECIFIED/AT_MOST
        // отдаём фактическую ширину ребёнка с полями, а не сырой размер спеки.
        val measuredWidth = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> width
            else -> child.measuredWidth + padLeft + padRight
        }
        setMeasured(measuredWidth, child.measuredHeight + padTop + padBottom)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        child.layout(l + padLeft, t + padTop, r - padRight, b - padBottom)
    }

    override fun draw(canvas: Canvas, ui: UiContext) = child.draw(canvas, ui)

    override fun forEachChild(action: (Node) -> Unit) = action(child)

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        child.wantsDragGesture(x, y)

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean =
        child.onTouch(event, ui)
}
