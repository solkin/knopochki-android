package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/**
 * Прокрутка одного ребёнка.
 *
 * Вся физика — в [ScrollEngine], общем со списком: трение, бросок,
 * свечение у края и распознавание жеста написаны один раз. Здесь остаётся
 * только то, чем прокрутка отличается от списка, — она возит одного
 * ребёнка целиком, а не окно виртуализации.
 *
 * Отсюда и граница применимости: ребёнок меряется целиком и целиком же
 * живёт в дереве. Для тысячи строк это тысяча узлов — там нужен
 * [LazyColumn], который держит только видимые.
 *
 * Прокрутка сдвигает укладку ребёнка, а не только холст: иначе попадания
 * пальцем и виртуальное дерево доступности разъехались бы с картинкой.
 */
class Scroll(
    private val child: Node,
    private val orientation: Orientation = Orientation.VERTICAL,
) : Node(), ScrollContent, NestedScrollHost {

    private val engine = ScrollEngine(orientation)

    /** Контекст с последнего measure — нужен полю-отрисовщику ниже. */
    private var host: UiContext? = null

    private val horizontal: Boolean get() = orientation == Orientation.HORIZONTAL

    /** Родитель, забирающий часть прокрутки себе, — например шапка. */
    override var nested: NestedScroll?
        get() = engine.nested
        set(value) {
            engine.nested = value
        }

    override val nestedScrollVertical: Boolean get() = !horizontal

    /** Текущее смещение — по нему шапка решает, подкрашиваться ли. */
    var onScroll: ((Int) -> Unit)? = null

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        engine.attach(ui)
        engine.rtl = ui.isRtl
        val mainSpec = if (horizontal) widthSpec else heightSpec
        val crossSpec = if (horizontal) heightSpec else widthSpec
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        // Вдоль оси ребёнок меряется свободно — его размер и есть содержимое.
        // Поперёк получает размер приказом, но только когда он задан: у
        // неограниченной оси размер приходит нулевым, и приказ «ровно ноль»
        // схлопнул бы содержимое.
        val crossChildSpec = when (View.MeasureSpec.getMode(crossSpec)) {
            View.MeasureSpec.UNSPECIFIED -> free
            else -> View.MeasureSpec.makeMeasureSpec(
                View.MeasureSpec.getSize(crossSpec),
                View.MeasureSpec.EXACTLY,
            )
        }
        if (horizontal) {
            child.measure(ui, free, crossChildSpec)
            engine.content = child.measuredWidth
        } else {
            child.measure(ui, crossChildSpec, free)
            engine.content = child.measuredHeight
        }

        // Своё окно — по режиму. Прокрутка внутри неограниченной оси
        // прокруткой быть перестаёт: возить нечего, окно равно содержимому.
        val main = when (View.MeasureSpec.getMode(mainSpec)) {
            View.MeasureSpec.EXACTLY -> View.MeasureSpec.getSize(mainSpec)
            View.MeasureSpec.AT_MOST ->
                minOf(View.MeasureSpec.getSize(mainSpec), engine.content)

            else -> engine.content
        }
        val cross = when (View.MeasureSpec.getMode(crossSpec)) {
            View.MeasureSpec.UNSPECIFIED ->
                if (horizontal) child.measuredHeight else child.measuredWidth

            else -> View.MeasureSpec.getSize(crossSpec)
        }
        engine.viewport = main
        engine.crossExtent = cross
        if (horizontal) setMeasured(main, cross) else setMeasured(cross, main)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        engine.crossOrigin = (if (horizontal) top else left).toFloat()
        engine.setEdgeSize(width, height)
        engine.clampOffset()
        layoutChild()
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        engine.advanceFling(ui, this)
        engine.drawContent(canvas, ui, left, top, right, bottom, drawChild)
    }

    /**
     * Отрисовка ребёнка, вынесенная в поле: лямбдой на месте она захватывала
     * бы `ui` каждый кадр — аллокация на горячем пути. Контекст берёт из
     * [host]. Симметрично тому, как окно рисует [LazyList].
     */
    private val drawChild: (Canvas) -> Unit = { target ->
        host?.let { child.draw(target, it) }
    }

    override fun forEachChild(action: (Node) -> Unit) = action(child)

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean =
        engine.onTouch(event, ui, this)

    override fun onDetached() {
        engine.release()
        super.onDetached()
    }

    // ------------------------------------------------- содержимое для движка

    /** Ребёнок один и всегда тот же — искать под пальцем нечего. */
    override fun contentAt(x: Float, y: Float): Node = child

    override fun onScrolled() = layoutChild()

    // ------------------------------------------------------------ внутреннее

    private fun layoutChild() {
        val offset = engine.offset
        when {
            !horizontal -> child.layout(left, top - offset, right, top - offset + engine.content)
            // В RTL содержимое начинается у правого края и уезжает вправо.
            engine.rtl -> child.layout(right - engine.content + offset, top, right + offset, bottom)
            else -> child.layout(left - offset, top, left - offset + engine.content, bottom)
        }
        onScroll?.invoke(offset)
    }
}
