package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Ряд с переносом: не поместившееся уходит на следующую строку.
 *
 * То, для чего в Android заводят `FlexboxLayout`, а в Compose есть
 * `FlowRow`. В [Row] дети упираются в край и обрезаются, здесь — переходят
 * ниже. Нужно везде, где число элементов заранее неизвестно, а помещаться
 * они обязаны: набор фильтров-чипов, теги, список выбранных адресатов.
 *
 * От [LazyRow] отличается тем, что показывает всё сразу и по вертикали
 * растёт. Ряд чипов, который должен ездить вбок одной строкой, — это
 * [LazyRow]; набор чипов, который должен быть виден целиком, — это здесь.
 *
 * Виртуализации нет намеренно: она требует единого направления обхода, а
 * перенос делает положение элемента зависимым от всех предыдущих. Для
 * десятков элементов это неважно, а тысячи тегов на экран не кладут.
 */
class FlowRow(
    private val spacingDp: Float = 0f,
    private val lineSpacingDp: Float = 0f,
    private val align: Alignment = Alignment.START,
) : Node() {

    private val children = ArrayList<Node>()

    /** Номер строки, на которой стоит ребёнок, и её высота — с последнего измерения. */
    private val lineOf = ArrayList<Int>()
    private val lineHeights = ArrayList<Int>()

    private var touchTarget: Node? = null

    private var spacingPx = 0
    private var lineSpacingPx = 0
    private var rtl = false

    fun add(node: Node): FlowRow {
        children.add(node)
        return this
    }

    fun clear() {
        children.clear()
        touchTarget = null
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        rtl = ui.isRtl
        spacingPx = ui.dp(spacingDp).toInt()
        lineSpacingPx = ui.dp(lineSpacingDp).toInt()

        val limit = View.MeasureSpec.getSize(widthSpec)
        val bounded = View.MeasureSpec.getMode(widthSpec) != View.MeasureSpec.UNSPECIFIED
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val childSpec = if (bounded) {
            View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST)
        } else {
            free
        }

        lineOf.clear()
        lineHeights.clear()

        var line = 0
        var lineWidth = 0
        var lineHeight = 0
        var widest = 0

        for (child in children) {
            child.measure(ui, childSpec, free)
            val width = child.measuredWidth
            val gap = if (lineWidth == 0) 0 else spacingPx
            // Перенос только если на строке уже кто-то есть: одинокий
            // широкий узел переносить некуда, он и так на своей строке.
            if (bounded && lineWidth > 0 && lineWidth + gap + width > limit) {
                lineHeights.add(lineHeight)
                widest = maxOf(widest, lineWidth)
                line++
                lineWidth = 0
                lineHeight = 0
            }
            lineOf.add(line)
            lineWidth += (if (lineWidth == 0) 0 else spacingPx) + width
            lineHeight = maxOf(lineHeight, child.measuredHeight)
        }
        if (children.isNotEmpty()) {
            lineHeights.add(lineHeight)
            widest = maxOf(widest, lineWidth)
        }

        val height = lineHeights.sum() + lineSpacingPx * maxOf(0, lineHeights.size - 1)
        // Под AT_MOST потолок — это не размер: отчитаться им значит съесть
        // всю ширину у соседей по ряду и лишить себя же выравнивания внутри
        // колонки, потому что выравнивать станет нечего.
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> limit
            View.MeasureSpec.AT_MOST -> minOf(limit, widest)
            else -> widest
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        if (children.isEmpty()) return

        // Ширина каждой строки нужна заранее: без неё не выровнять её саму.
        val lineWidths = IntArray(lineHeights.size)
        for ((index, child) in children.withIndex()) {
            val line = lineOf[index]
            val gap = if (lineWidths[line] == 0) 0 else spacingPx
            lineWidths[line] += gap + child.measuredWidth
        }

        val lineTops = IntArray(lineHeights.size)
        var y = t
        for (line in lineHeights.indices) {
            lineTops[line] = y
            y += lineHeights[line] + lineSpacingPx
        }

        val placed = IntArray(lineHeights.size)
        for ((index, child) in children.withIndex()) {
            val line = lineOf[index]
            val avail = r - l
            val start = offset(lineWidths[line], avail)
            val gap = if (placed[line] == 0) 0 else spacingPx
            val pos = placed[line] + gap
            // Строки внутри себя идут логическим порядком, а в RTL ещё и
            // отсчитываются от правого края — как в обычном ряду.
            val x = if (rtl) r - start - pos - child.measuredWidth else l + start + pos
            // Внутри строки узлы стоят по её верхнему краю: строки в наборе
            // чипов бывают разной высоты, и общий низ читался бы как сбой.
            val top = lineTops[line]
            child.layout(x, top, x + child.measuredWidth, top + child.measuredHeight)
            placed[line] = pos + child.measuredWidth
        }
    }

    private fun offset(lineWidth: Int, avail: Int): Int = when (align) {
        Alignment.START, Alignment.STRETCH -> 0
        Alignment.CENTER -> (avail - lineWidth) / 2
        Alignment.END -> avail - lineWidth
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        // Обход по индексам: итератор списка — объект, а это кадр.
        for (i in children.indices) children[i].draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (i in children.indices) action(children[i])
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        childAtPoint(x, y)?.wantsDragGesture(x, y) ?: false

    private fun childAtPoint(x: Float, y: Float): Node? {
        for (i in children.indices.reversed()) {
            if (children[i].contains(x, y)) return children[i]
        }
        return null
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = childAtPoint(event.x, event.y)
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
}
