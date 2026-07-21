package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Ленивая сетка: [spanCount] ячеек в строке.
 *
 * Собрана поверх [LazyList], а не рядом с ним. Строкой для списка становится
 * целая линия сетки, и всё, что список уже умеет — окно, пул, кэш размеров,
 * оценка полного размера, физика, — достаётся сетке даром. Своего кода
 * здесь ровно на то, чем линия отличается от строки: несколько ячеек в ряд
 * равной ширины.
 *
 * Пул работает на линиях, поэтому ячейки внутри линии переиспользуются
 * вместе с ней. Отсюда ограничение: **тип ячейки один на всю сетку**.
 * [ListAdapter.rowType] не спрашивается — линия из разнотипных ячеек
 * ломает пул, а сетки почти всегда однородны. Нужна разнотипность —
 * это [LazyColumn] со строками-контейнерами.
 *
 * Хвостовая линия неполная: лишние ячейки не рисуются и не отдаются
 * сервисам доступности, но место занимают — иначе последний ряд разъехался
 * бы по колонкам не так, как все прочие.
 */
fun LazyGrid(
    adapter: ListAdapter,
    spanCount: Int,
    spacingDp: Float = 0f,
    lineSpacingDp: Float = 0f,
): LazyList = LazyList(
    adapter = GridAdapter(adapter, maxOf(1, spanCount), spacingDp),
    orientation = Orientation.VERTICAL,
    spacingDp = lineSpacingDp,
)

/** Превращает поячеечный адаптер в полинейный, понятный [LazyList]. */
private class GridAdapter(
    private val source: ListAdapter,
    private val spanCount: Int,
    private val spacingDp: Float,
) : ListAdapter {

    override val count: Int
        get() = (source.count + spanCount - 1) / spanCount

    override fun createRow(type: Int): Node =
        GridLine(spanCount, spacingDp) { source.createRow(0) }

    override fun bindRow(row: Node, index: Int) {
        val line = row as GridLine
        val first = index * spanCount
        line.visible = minOf(spanCount, source.count - first)
        for (cell in 0 until line.visible) {
            source.bindRow(line.cellAt(cell), first + cell)
        }
    }
}

/**
 * Линия сетки: ячейки равной ширины в ряд.
 *
 * Отдельный узел, а не [Row] с весами, из-за хвоста. Неполная линия должна
 * оставить пустые места пустыми, а ряд нарисовал бы в них то, что ячейка
 * показывала в прошлой жизни: узлы-то переиспользуются вместе с линией.
 */
private class GridLine(
    private val spanCount: Int,
    private val spacingDp: Float,
    create: () -> Node,
) : Node() {

    private val cells = List(spanCount) { create() }

    /** Сколько ячеек слева заняты данными; остальные — пустое место. */
    var visible = spanCount

    private var touchTarget: Node? = null
    private var spacingPx = 0
    private var rtl = false

    fun cellAt(index: Int): Node = cells[index]

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        rtl = ui.isRtl
        spacingPx = ui.dp(spacingDp).toInt()
        val width = View.MeasureSpec.getSize(widthSpec)
        val gaps = spacingPx * (spanCount - 1)
        val cellWidth = maxOf(0, (width - gaps) / spanCount)
        val cellSpec = View.MeasureSpec.makeMeasureSpec(cellWidth, View.MeasureSpec.EXACTLY)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        var height = 0
        for (index in 0 until visible) {
            cells[index].measure(ui, cellSpec, free)
            height = maxOf(height, cells[index].measuredHeight)
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        val gaps = spacingPx * (spanCount - 1)
        val cellWidth = maxOf(0, (r - l - gaps) / spanCount)
        for (index in 0 until visible) {
            val offset = index * (cellWidth + spacingPx)
            // Колонки идут логическим порядком: в RTL первая справа.
            val x = if (rtl) r - offset - cellWidth else l + offset
            cells[index].layout(x, t, x + cellWidth, t + cells[index].measuredHeight)
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        for (index in 0 until visible) cells[index].draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (index in 0 until visible) action(cells[index])
    }

    /** Гасим все ячейки, включая пустые: пустой она станет только сейчас. */
    override fun onRecycled() {
        isFocused = false
        for (i in cells.indices) cells[i].onRecycled()
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        cellAtPoint(x, y)?.wantsDragGesture(x, y) ?: false

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = cellAtPoint(event.x, event.y)
                return touchTarget?.onTouch(event, ui) ?: false
            }

            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                val target = touchTarget ?: return false
                val handled = target.onTouch(event, ui)
                if (event.actionMasked != MotionEvent.ACTION_MOVE) touchTarget = null
                return handled
            }
        }
        return false
    }

    private fun cellAtPoint(x: Float, y: Float): Node? {
        for (index in 0 until visible) {
            if (cells[index].contains(x, y)) return cells[index]
        }
        return null
    }
}
