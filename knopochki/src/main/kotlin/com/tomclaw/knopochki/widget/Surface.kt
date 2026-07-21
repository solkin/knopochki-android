package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role

/**
 * Поверхность-контейнер (карточка).
 *
 * Высота выражается ролью контейнера — `surfaceContainer*`. Именно так
 * работает актуальный M3: тональные ступени уже разложены по ролям, и
 * подмешивать тинт вручную не нужно.
 *
 * Настоящая тень включается отдельно ([elevationLevel]) и нужна лишь
 * тому, что физически висит над содержимым: диалогам, меню, FAB.
 */
class Surface(
    val content: Node,
    private val containerRole: Int = Role.SURFACE_CONTAINER_LOW,
    private val cornerToken: Float = Shape.MEDIUM,
    private val paddingDp: Float = 16f,
    private val elevationLevel: Int = Elevation.LEVEL_0,
) : Node() {

    private val bounds = RectF()
    private var paddingPx = 0

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        paddingPx = ui.dp(paddingDp).toInt()
        val size = View.MeasureSpec.getSize(widthSpec)
        val mode = View.MeasureSpec.getMode(widthSpec)
        val inner = maxOf(0, size - paddingPx * 2)

        // Режим спецификации переносится ребёнку, а не подменяется на
        // EXACTLY. У неограниченной ширины размер приходит нулевым, и
        // приказ «ровно ноль» заставляет текст переноситься по букве:
        // поверхность в горизонтальном ряду вытягивалась в столбик.
        val childWidthSpec = when (mode) {
            View.MeasureSpec.EXACTLY -> View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY)
            View.MeasureSpec.AT_MOST -> View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.AT_MOST)
            else -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        val childHeightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        content.measure(ui, childWidthSpec, childHeightSpec)

        val width = when (mode) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, content.measuredWidth + paddingPx * 2)
            else -> content.measuredWidth + paddingPx * 2
        }
        setMeasured(width, content.measuredHeight + paddingPx * 2)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        content.layout(l + paddingPx, t + paddingPx, r - paddingPx, b - paddingPx)
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(cornerToken, bounds.height(), ui.density)
        Elevation.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = corner,
            level = elevationLevel,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(containerRole))
        content.draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) = action(content)

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        content.wantsDragGesture(x, y)

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean =
        content.onTouch(event, ui)
}
