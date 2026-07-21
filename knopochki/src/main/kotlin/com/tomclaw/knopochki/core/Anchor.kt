package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Прижимает ребёнка к краю выданной площади.
 *
 * Нужен всему плавающему: кнопка действия обязана висеть в углу поверх
 * содержимого, не участвуя в его вёрстке и не уезжая вместе с прокруткой.
 *
 * Отступы системных панелей учитываются по умолчанию — при edge-to-edge
 * кнопка иначе оказалась бы под навигационной полосой.
 *
 * Стороны задаются общим [Alignment], а не собственными числами: свои
 * константы у якоря были опасны тем, что `TOP` и `START` оба равнялись
 * нулю — перепутанная ось компилировалась и молча значила не то.
 */
class Anchor(
    private val child: Node,
    private val gravityX: Alignment = Alignment.END,
    private val gravityY: Alignment = Alignment.END,
    private val marginDp: Float = 16f,
    /**
     * Вертикальный отступ задаётся отдельно: приподнять кнопку над своей
     * же нижней панелью нужно, а отодвинуть её при этом от правого края —
     * нет. Один отступ на обе оси уводил кнопку вбок вместе с подъёмом.
     */
    private val marginVerticalDp: Float = marginDp,
    private val avoidInsets: Boolean = true,
) : Node() {

    private var marginPx = 0
    private var marginVerticalPx = 0

    /** Контекст нужен в layout ради вставок, а туда его не передают. */
    private var host: UiContext? = null

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        marginPx = ui.dp(marginDp).toInt()
        marginVerticalPx = ui.dp(marginVerticalDp).toInt()
        val width = View.MeasureSpec.getSize(widthSpec)
        val height = View.MeasureSpec.getSize(heightSpec)
        child.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, width - marginPx * 2),
                View.MeasureSpec.AT_MOST,
            ),
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, height - marginVerticalPx * 2),
                View.MeasureSpec.AT_MOST,
            ),
        )
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        val ui = host ?: return
        val insetL = if (avoidInsets) ui.insetLeft else 0
        val insetT = if (avoidInsets) ui.insetTop else 0
        val insetR = if (avoidInsets) ui.insetRight else 0
        val insetB = if (avoidInsets) ui.insetBottom else 0

        val left = l + marginPx + insetL
        val right = r - marginPx - insetR
        val top = t + marginVerticalPx + insetT
        val bottom = b - marginVerticalPx - insetB

        // START/END — логические стороны: в RTL они меняются местами.
        val startSide =
            if (ui.isRtl) gravityX == Alignment.END else gravityX == Alignment.START
        val x = when {
            gravityX == Alignment.CENTER -> (left + right - child.measuredWidth) / 2
            startSide -> left
            else -> right - child.measuredWidth
        }
        // По вертикали START — верх, END — низ; направление письма её не
        // касается, поэтому зеркалить здесь нечего.
        val y = when (gravityY) {
            Alignment.START -> top
            Alignment.CENTER -> (top + bottom - child.measuredHeight) / 2
            else -> bottom - child.measuredHeight
        }
        child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
    }

    override fun draw(canvas: Canvas, ui: UiContext) = child.draw(canvas, ui)

    override fun forEachChild(action: (Node) -> Unit) = action(child)

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        child.contains(x, y) && child.wantsDragGesture(x, y)

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        // Мимо ребёнка — не наше событие: под нами лежит экран, и он
        // должен получить касание как обычно.
        if (!child.contains(event.x, event.y) &&
            event.actionMasked == MotionEvent.ACTION_DOWN
        ) {
            return false
        }
        return child.onTouch(event, ui)
    }

}
