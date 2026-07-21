package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Выравнивание ребёнка поперёк оси ряда или колонки.
 *
 * Не то же самое, что [com.tomclaw.knopochki.widget.TextAlign]: тот раскладывает
 * строки внутри абзаца, этот — узлы внутри контейнера. Значения совпадают,
 * смысл разный, и общий тип связал бы вёрстку с типографикой. Compose
 * разводит их так же — `Alignment` против `TextAlign`.
 */
enum class Alignment { START, CENTER, END, STRETCH }

/**
 * Укладка вдоль оси — общее тело [Column] и [Row].
 *
 * Колонка и ряд отличаются ровно осью: там, где одна считает высоту, другой
 * считает ширину. Раньше это были два самостоятельных класса, и всё, что
 * появлялось в одном, приходилось повторять в другом — потому весов и
 * выравнивания не было ни в одном. Здесь ось спрятана в горстку помощников
 * ([mainOf], [crossOf], [mainSpec]), а сам алгоритм про неё не знает.
 *
 * Дети меряются в два прохода. Сначала невесомые — им отдаётся то, что они
 * просят, но не больше остатка. Потом остаток делится между весомыми
 * пропорционально весам. Порядок именно такой: пока не измерены первые,
 * неизвестно, что делить.
 *
 * **Вес требует ограниченной главной оси.** Внутри [Scroll] высота приходит
 * как UNSPECIFIED — делить нечего, и вес там вырождается: такой ребёнок
 * меряется по содержимому, как если бы веса у него не было. Иначе колонка
 * в прокрутке схлопнулась бы в ноль.
 */
abstract class Linear(
    private val orientation: Orientation,
    private val spacingDp: Float,
    private val paddingDp: Float,
) : Node() {

    private class Child(var node: Node, val weight: Float, val align: Alignment)

    private val children = ArrayList<Child>()

    /** Узел, захвативший текущий жест. */
    private var touchTarget: Node? = null

    private var paddingPx = 0
    private var spacingPx = 0

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private val vertical: Boolean get() = orientation == Orientation.VERTICAL

    /**
     * Дети по номеру.
     *
     * Нужны адаптеру: [ListAdapter.createRow] собирает составную строку, а
     * [ListAdapter.bindRow] получает её же обратно и должен добраться до
     * частей. Искать их обходом дерева на каждой привязке — то самое, из-за
     * чего в Android и завели `ViewHolder`.
     */
    val childCount: Int get() = children.size

    fun childAt(index: Int): Node = children[index].node

    protected fun addChild(node: Node, weight: Float, align: Alignment) {
        children.add(Child(node, maxOf(0f, weight), align))
    }

    /**
     * Подменить весомого ребёнка, не трогая остальных.
     *
     * Нужно для переключения разделов: содержимое раздела занимает остаток
     * места, и подменять его надо целиком, оставив шапку и панель на местах.
     */
    protected fun replaceWeighted(node: Node, align: Alignment) {
        val slot = children.firstOrNull { it.weight > 0f }
        if (slot == null) {
            addChild(node, 1f, align)
        } else {
            slot.node = node
        }
        touchTarget = null
    }

    protected fun clearChildren() {
        children.clear()
        touchTarget = null
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        paddingPx = ui.dp(paddingDp).toInt()
        spacingPx = ui.dp(spacingDp).toInt()
        rtl = ui.isRtl

        val mainSpec = if (vertical) heightSpec else widthSpec
        val crossSpec = if (vertical) widthSpec else heightSpec
        val mainMode = View.MeasureSpec.getMode(mainSpec)
        val crossMode = View.MeasureSpec.getMode(crossSpec)
        val crossLimit = View.MeasureSpec.getSize(crossSpec)
        val crossAvail = maxOf(0, crossLimit - paddingPx * 2)

        val gaps = spacingPx * maxOf(0, children.size - 1)
        val mainLimit = View.MeasureSpec.getSize(mainSpec)
        val mainAvail = maxOf(0, mainLimit - paddingPx * 2 - gaps)

        var totalWeight = 0f
        for (child in children) totalWeight += child.weight
        val sharing = totalWeight > 0f && mainMode != View.MeasureSpec.UNSPECIFIED

        var usedMain = 0
        var maxCross = 0

        // Первый проход: невесомые. Каждому остаётся всё меньше — длинный
        // ряд обязан упереться в свой край, а не выехать за него.
        for (child in children) {
            if (sharing && child.weight > 0f) continue
            val rest = if (mainMode == View.MeasureSpec.UNSPECIFIED) {
                UNBOUNDED
            } else {
                maxOf(0, mainAvail - usedMain)
            }
            measureChild(ui, child, mainSpec(rest, atMost = true), crossMode, crossAvail)
            usedMain += mainOf(child.node)
            maxCross = maxOf(maxCross, crossOf(child.node))
        }

        // Второй проход: делим остаток. Последнему весомому достаётся не
        // его доля, а весь неразобранный хвост: доли округляются вниз, и
        // без этого в конце остаётся полоска в пару пикселей.
        if (sharing) {
            var free = maxOf(0, mainAvail - usedMain)
            var weightLeft = totalWeight
            for (child in children) {
                if (child.weight <= 0f) continue
                val share = if (child.weight >= weightLeft) {
                    free
                } else {
                    (free * (child.weight / weightLeft)).toInt()
                }
                measureChild(ui, child, mainSpec(share, atMost = false), crossMode, crossAvail)
                weightLeft -= child.weight
                free -= share
                usedMain += share
                maxCross = maxOf(maxCross, crossOf(child.node))
            }
        }

        val main = when {
            mainMode == View.MeasureSpec.EXACTLY -> mainLimit
            sharing -> mainLimit
            mainMode == View.MeasureSpec.AT_MOST ->
                minOf(mainLimit, usedMain + paddingPx * 2 + gaps)

            else -> usedMain + paddingPx * 2 + gaps
        }
        val cross = when {
            crossMode == View.MeasureSpec.EXACTLY -> crossLimit
            crossMode == View.MeasureSpec.AT_MOST ->
                minOf(crossLimit, maxCross + paddingPx * 2)

            else -> maxCross + paddingPx * 2
        }
        // Поперечный размер стал известен только сейчас — растянутых детей,
        // меренных потолком, доводим до него.
        if (crossMode != View.MeasureSpec.EXACTLY) {
            val settled = maxOf(0, cross - paddingPx * 2)
            for (child in children) {
                if (child.align != Alignment.STRETCH) continue
                if (crossOf(child.node) == settled) continue
                measureChild(
                    ui,
                    child,
                    mainSpec(mainOf(child.node), atMost = false),
                    View.MeasureSpec.EXACTLY,
                    settled,
                )
            }
        }
        if (vertical) setMeasured(cross, main) else setMeasured(main, cross)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        val crossFrom = (if (vertical) l else t) + paddingPx
        val crossTo = (if (vertical) r else b) - paddingPx
        val crossAvail = maxOf(0, crossTo - crossFrom)

        // Ряд в RTL идёт от правого края: порядок детей логический, а не
        // экранный, и зеркалить его должен контейнер. Колонку зеркалить
        // нечего — сверху вниз одинаково в обе стороны.
        val mirror = !vertical && rtl
        var pos = if (mirror) r - paddingPx else (if (vertical) t else l) + paddingPx

        for ((index, child) in children.withIndex()) {
            if (index > 0) pos += if (mirror) -spacingPx else spacingPx
            val mainSize = mainOf(child.node)
            val crossSize = crossOf(child.node)
            val crossPos = crossFrom + crossOffset(child.align, crossSize, crossAvail)
            val mainStart = if (mirror) pos - mainSize else pos
            if (vertical) {
                child.node.layout(crossPos, mainStart, crossPos + crossSize, mainStart + mainSize)
            } else {
                child.node.layout(mainStart, crossPos, mainStart + mainSize, crossPos + crossSize)
            }
            pos += if (mirror) -mainSize else mainSize
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        // Обход по индексам: итератор списка — объект, а это кадр.
        for (i in children.indices) children[i].node.draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        // По индексам: обход зовётся и из onRecycled, то есть на каждую
        // уехавшую в пул строку при прокрутке.
        for (i in children.indices) action(children[i].node)
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        childAtPoint(x, y)?.wantsDragGesture(x, y) ?: false

    /** Верхний ребёнок под точкой. По индексам: путь жеста прокрутки. */
    private fun childAtPoint(x: Float, y: Float): Node? {
        for (i in children.indices.reversed()) {
            val node = children[i].node
            if (node.contains(x, y)) return node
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

    // ------------------------------------------------------------ внутреннее

    private fun measureChild(
        ui: UiContext,
        child: Child,
        mainSpec: Int,
        crossMode: Int,
        crossAvail: Int,
    ) {
        val crossSpec = when {
            crossMode == View.MeasureSpec.UNSPECIFIED ->
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            // Растянутый ребёнок получает поперечный размер приказом, а не
            // предложением: иначе он померится по содержимому и растяжения
            // не выйдет.
            // Растянуть можно только по заданному размеру. Под AT_MOST
            // поперечная ось ещё не решена — это потолок, а не размер, и
            // приказ по нему прибил бы контейнер к потолку навсегда: ряд с
            // такой колонкой внутри съедал бы всю ширину, ничего не оставляя
            // соседям. Растягиваем вторым проходом, когда размер известен.
            child.align == Alignment.STRETCH && crossMode == View.MeasureSpec.EXACTLY ->
                View.MeasureSpec.makeMeasureSpec(crossAvail, View.MeasureSpec.EXACTLY)

            else -> View.MeasureSpec.makeMeasureSpec(crossAvail, View.MeasureSpec.AT_MOST)
        }
        if (vertical) {
            child.node.measure(ui, crossSpec, mainSpec)
        } else {
            child.node.measure(ui, mainSpec, crossSpec)
        }
    }

    private fun mainSpec(size: Int, atMost: Boolean): Int = when {
        size == UNBOUNDED -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        atMost -> View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.AT_MOST)
        else -> View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    }

    private fun mainOf(node: Node): Int =
        if (vertical) node.measuredHeight else node.measuredWidth

    private fun crossOf(node: Node): Int =
        if (vertical) node.measuredWidth else node.measuredHeight

    private fun crossOffset(align: Alignment, size: Int, avail: Int): Int {
        // Поперечная ось колонки — горизонталь, и начало у неё в RTL справа.
        // У ряда поперечная ось вертикальная, её направление письма не
        // касается.
        val effective = if (vertical && rtl) {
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

    private companion object {
        /** Признак «ось не ограничена» для [mainSpec]. */
        const val UNBOUNDED = -1
    }
}
