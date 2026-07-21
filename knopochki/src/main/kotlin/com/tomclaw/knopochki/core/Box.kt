package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Слои друг над другом.
 *
 * Нужен всему, что висит поверх экрана и не участвует в его вёрстке, —
 * диалогам, снэкбарам, плавающей кнопке.
 *
 * По умолчанию ребёнок занимает всю площадь, но может и не занимать:
 * [add] принимает выравнивание по каждой оси отдельно. Двумерного
 * перечисления под это нет намеренно — девять значений вместо двух
 * независимых осей запоминаются хуже и в RTL зеркалятся только по одной.
 *
 * Касание получает верхний слой, который согласится его обработать:
 * так модальный диалог перехватывает ввод, ничего не зная о том, что
 * лежит под ним.
 */
class Box : Node() {

    private class Child(val node: Node, val horizontal: Alignment, val vertical: Alignment)

    private val children = ArrayList<Child>()
    private var touchTarget: Node? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    fun add(
        node: Node,
        horizontal: Alignment = Alignment.STRETCH,
        vertical: Alignment = Alignment.STRETCH,
    ): Box {
        children.add(Child(node, horizontal, vertical))
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        rtl = ui.isRtl
        val width = View.MeasureSpec.getSize(widthSpec)
        val height = View.MeasureSpec.getSize(heightSpec)
        var maxWidth = 0
        var maxHeight = 0
        for (i in children.indices) {
            val child = children[i]
            // Растянутому слою размер задаётся приказом, прочим — потолком:
            // иначе прижатый к углу узел померится во всю площадь и прижимать
            // будет нечего.
            child.node.measure(
                ui,
                spec(child.horizontal, widthSpec, width),
                spec(child.vertical, heightSpec, height),
            )
            maxWidth = maxOf(maxWidth, child.node.measuredWidth)
            maxHeight = maxOf(maxHeight, child.node.measuredHeight)
        }
        // Свой размер — по режиму, а не по одному лишь `getSize`. У
        // неограниченной оси размер приходит нулевым, и слой, отчитавшийся
        // нулём, схлопывает всё, что под ним: прокрутке нечего возить.
        setMeasured(resolve(widthSpec, maxWidth), resolve(heightSpec, maxHeight))
    }

    private fun resolve(spec: Int, content: Int): Int {
        val size = View.MeasureSpec.getSize(spec)
        return when (View.MeasureSpec.getMode(spec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, content)
            else -> content
        }
    }

    private fun spec(align: Alignment, parent: Int, size: Int): Int = when {
        View.MeasureSpec.getMode(parent) == View.MeasureSpec.UNSPECIFIED -> parent
        align == Alignment.STRETCH -> View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        else -> View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.AT_MOST)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        for (child in children) {
            val node = child.node
            val x = l + offset(child.horizontal, node.measuredWidth, r - l, mirror = rtl)
            val y = t + offset(child.vertical, node.measuredHeight, b - t, mirror = false)
            node.layout(x, y, x + node.measuredWidth, y + node.measuredHeight)
        }
    }

    private fun offset(align: Alignment, size: Int, avail: Int, mirror: Boolean): Int {
        // Горизонталь в RTL считается от правого края, вертикаль направления
        // письма не касается.
        val effective = if (mirror) {
            when (align) {
                Alignment.START -> Alignment.END
                Alignment.END -> Alignment.START
                else -> align
            }
        } else {
            align
        }
        return when (effective) {
            Alignment.START, Alignment.STRETCH -> 0
            Alignment.CENTER -> (avail - size) / 2
            Alignment.END -> avail - size
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        // Обход по индексам: итератор списка — объект, а это кадр.
        for (i in children.indices) children[i].node.draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (i in children.indices) action(children[i].node)
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean {
        for (index in children.indices.reversed()) {
            if (children[index].node.wantsDragGesture(x, y)) return true
        }
        return false
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Сверху вниз: верхний слой имеет право забрать жест себе.
                for (index in children.indices.reversed()) {
                    val child = children[index].node
                    if (child.onTouch(event, ui)) {
                        touchTarget = child
                        return true
                    }
                }
                touchTarget = null
                return false
            }
            else -> {
                val target = touchTarget ?: return false
                val handled = target.onTouch(event, ui)
                if (event.actionMasked != MotionEvent.ACTION_MOVE) touchTarget = null
                return handled
            }
        }
    }
}
