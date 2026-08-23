package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.NestedScroll
import com.tomclaw.knopochki.core.NestedScrollHost
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.theme.Role

/**
 * «Потянуть, чтобы обновить» поверх прокручиваемого содержимого.
 *
 * Своих касаний узел не разбирает: содержимое уже возит жест через
 * [com.tomclaw.knopochki.core.ScrollEngine], и всё, что нужно, приходит
 * готовым — остаток, который лента не смогла использовать, дотянув до
 * начала ([NestedScroll]). Поэтому обёртка работает и со [Scroll], и с
 * [com.tomclaw.knopochki.core.LazyList], и с любым будущим скроллером,
 * ничего о них не зная.
 *
 * Содержимое при этом остаётся на месте — едет только индикатор, как и
 * задумано в M3: уезжающая вниз лента на длинном жесте выглядит так,
 * будто экран оторвался от шапки.
 *
 * Обновление не заканчивается само: жест только сообщает о начале через
 * [onRefresh], а снимает индикатор владелец, выставив [refreshing] в false,
 * когда данные действительно приехали.
 */
class PullRefresh(
    private val content: Node,
    var onRefresh: (() -> Unit)? = null,
) : Node(), NestedScroll {

    /** Дуга индикатора: та же, что у кругового [Progress], со всей его анимацией. */
    private val indicator = Progress(ProgressStyle.CIRCULAR)

    private val container = RectF()

    private var host: UiContext? = null

    /** Скроллер содержимого, к которому мы подключены. */
    private var scroller: NestedScrollHost? = null

    /**
     * Тот, кто занимал место [NestedScroll] до нас, — обычно сворачивающаяся
     * шапка. Мы не вытесняем его, а пропускаем через себя: сперва он, потом
     * жест дотягивается до нас.
     */
    private var delegate: NestedScroll? = null

    /** Насколько индикатор выехал из-под верхней кромки, в пикселях. */
    private var pullPx = 0f

    private var containerPx = 0f
    private var arcPx = 0f
    private var thresholdPx = 0f
    private var restingPx = 0f
    private var maxPullPx = 0f

    private var animFrom = 0f
    private var animTo = 0f
    private var animStart = 0L
    private var animating = false

    /**
     * Идёт ли обновление. Ставится жестом и снимается владельцем; в обе
     * стороны индикатор доезжает сам.
     */
    var refreshing: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            indicator.indeterminate = value
            animateTo(if (value) restingPx else 0f)
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        attach()
        containerPx = ui.dp(CONTAINER_DP)
        arcPx = ui.dp(ARC_DP)
        thresholdPx = ui.dp(THRESHOLD_DP)
        restingPx = ui.dp(RESTING_DP)
        maxPullPx = ui.dp(MAX_PULL_DP)
        content.measure(ui, widthSpec, heightSpec)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        indicator.measure(ui, free, free)
        setMeasured(content.measuredWidth, content.measuredHeight)
    }

    /**
     * Подключаемся на измерении, а не в конструкторе: шапку скроллеру
     * назначают уже после сборки дерева, и в конструкторе мы бы её либо
     * не увидели, либо она бы нас перетёрла.
     */
    private fun attach() {
        if (scroller != null) return
        val found = findScroller(content) as? NestedScrollHost ?: return
        scroller = found
        delegate = found.nested.takeIf { it !== this }
        found.nested = this
    }

    /** Первый вертикальный скроллер в содержимом — обходом вширь. */
    private fun findScroller(root: Node): Node? {
        val queue = ArrayDeque<Node>()
        queue.addLast(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node is NestedScrollHost && node.nestedScrollVertical) return node
            node.forEachChild { queue.addLast(it) }
        }
        return null
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        content.layout(l, t, r, b)
        // Место покоя — целиком над верхней кромкой: на экран индикатор
        // выводит только сдвиг в [draw].
        val centerX = (l + r) / 2f
        val top = t - containerPx
        container.set(
            centerX - containerPx / 2f,
            top,
            centerX + containerPx / 2f,
            top + containerPx,
        )
        val inset = (containerPx - arcPx) / 2f
        indicator.layout(
            (container.left + inset).toInt(),
            (container.top + inset).toInt(),
            (container.right - inset).toInt(),
            (container.bottom - inset).toInt(),
        )
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        content.draw(canvas, ui)

        val offset = currentPull(ui)
        if (offset <= HIDDEN_EPSILON) return

        // Пока тянут — дуга показывает, сколько осталось до срабатывания;
        // дальше её ведёт собственная анимация Progress.
        if (!refreshing) {
            indicator.progress = (offset / thresholdPx).coerceIn(0f, 1f)
        }

        val save = canvas.save()
        canvas.translate(0f, offset)
        val corner = containerPx / 2f
        Elevation.draw(
            canvas, container, corner, Elevation.LEVEL_3,
            ui[Role.SHADOW], ui.density, ui.paint,
        )
        canvas.drawCircle(
            container.centerX(), container.centerY(), corner,
            ui.fillRole(Role.SURFACE_CONTAINER_HIGH),
        )
        indicator.draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    /** Текущий сдвиг с учётом доводки; на ходу просит следующий кадр. */
    private fun currentPull(ui: UiContext): Float {
        if (!animating) return pullPx
        val elapsed = AnimationUtils.currentAnimationTimeMillis() - animStart
        val fraction = (elapsed.toFloat() / SETTLE_MS).coerceIn(0f, 1f)
        val eased = Motion.standardDecelerate.getInterpolation(fraction)
        pullPx = animFrom + (animTo - animFrom) * eased
        if (fraction >= 1f) {
            pullPx = animTo
            animating = false
        } else {
            ui.requestFrame()
        }
        return pullPx
    }

    private fun animateTo(target: Float) {
        if (pullPx == target) {
            animating = false
            return
        }
        animFrom = pullPx
        animTo = target
        animStart = AnimationUtils.currentAnimationTimeMillis()
        animating = true
        host?.invalidate()
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean = content.onTouch(event, ui)

    override fun forEachChild(action: (Node) -> Unit) {
        action(content)
        action(indicator)
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean = content.wantsDragGesture(x, y)

    override fun onDetached() {
        content.onDetached()
        super.onDetached()
    }

    // --------------------------------------------------- вложенная прокрутка

    override fun onNestedPreScroll(delta: Int): Int {
        // Жест вверх сперва убирает выехавший индикатор — но только пока
        // обновления нет: во время него лента прокручивается как обычно,
        // а индикатор остаётся на месте.
        if (!refreshing && delta > 0 && pullPx > 0f) {
            val available = pullPx / TENSION
            val taken = minOf(delta.toFloat(), available)
            pullPx = (pullPx - taken * TENSION).coerceAtLeast(0f)
            animating = false
            host?.invalidate()
            return taken.toInt()
        }
        return delegate?.onNestedPreScroll(delta) ?: 0
    }

    override fun onNestedPostScroll(delta: Int): Int {
        // Сначала своё берёт шапка: пока ей есть куда разворачиваться,
        // тянуть за обновлением рано.
        val byDelegate = delegate?.onNestedPostScroll(delta) ?: 0
        val rest = delta - byDelegate
        // Тянет только жест вниз у самого начала ленты.
        if (rest >= 0 || refreshing || onRefresh == null) return byDelegate
        animating = false
        pullPx = (pullPx + -rest * TENSION).coerceAtMost(maxPullPx)
        host?.invalidate()
        // Забираем остаток целиком: свечение края и вытянутый индикатор
        // на одном жесте — два ответа на одно действие.
        return delta
    }

    override fun onNestedScrollReleased() {
        when {
            refreshing -> animateTo(restingPx)
            pullPx >= thresholdPx -> {
                refreshing = true
                onRefresh?.invoke()
            }
            pullPx > 0f -> animateTo(0f)
        }
    }

    private companion object {
        /** Контейнер индикатора M3. */
        const val CONTAINER_DP = 40f

        /** Дуга внутри контейнера. */
        const val ARC_DP = 24f

        /** Сколько надо вытянуть, чтобы обновление сработало. */
        const val THRESHOLD_DP = 72f

        /** Где индикатор стоит, пока идёт обновление. */
        const val RESTING_DP = 56f

        /** Дальше не тянется: жест должен упираться, а не разъезжаться. */
        const val MAX_PULL_DP = 120f

        /**
         * Доля пути пальца, которая достаётся индикатору. Полное следование
         * ощущается «пустым» — сопротивление и подсказывает, что тянут
         * не содержимое.
         */
        const val TENSION = 0.5f

        const val SETTLE_MS = Motion.DURATION_MEDIUM_2

        /** Ниже этого сдвига рисовать нечего. */
        const val HIDDEN_EPSILON = 0.5f
    }
}
