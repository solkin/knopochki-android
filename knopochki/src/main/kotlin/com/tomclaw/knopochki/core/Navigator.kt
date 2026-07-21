package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role

/**
 * Стек экранов с переходом и возвратом по свайпу от левого края.
 *
 * Прямая наследница `s_prevWindow`/`s_nextWindow` из TCUILite: там окна
 * были связаны в двусвязный список и листались пальцем — в 2012 году,
 * задолго до того, как это стало нормой. Отличий два. Во-первых, стек
 * настоящий: экран не обязан знать соседей. Во-вторых, анимацией
 * занимается кадровый тик, а не отдельный `Thread`, который в оригинале
 * крутил `autoSlide()` со `sleep(10)` и дёргал `repaint()` из чужого потока.
 *
 * Уходящий экран отстаёт на [PARALLAX] от приходящего и притеняется —
 * так глаз читает, какой из них лежит глубже.
 */
class Navigator(root: Node) : Node() {

    private val screens = ArrayList<Node>()

    private var mode = NONE
    private var progress = 0f

    private var animating = false
    private var animStart = 0L
    private var animFrom = 0f
    private var animTo = 0f
    private var animDuration = TRANSITION_MS

    private var edgeCandidate = false
    private var dragging = false
    private var dragStartX = 0f
    private var touchSlop = 0
    private var edgeZonePx = 0
    private var minFlingVelocity = 0
    private var velocity: VelocityTracker? = null

    private var host: UiContext? = null

    /** Зовётся после того, как стек фактически изменился. */
    var onStackChanged: (() -> Unit)? = null

    init {
        screens.add(root)
    }

    val depth: Int get() = screens.size

    val canPop: Boolean get() = screens.size > 1

    val current: Node get() = screens[screens.size - 1]

    fun push(screen: Node, animated: Boolean = true) {
        // Незавершённый переход доигрываем сразу: иначе новый PUSH затрёт
        // режим летящего POP, его удаление экрана в advance() не случится —
        // снятый экран так и остался бы в стеке.
        settlePending()
        screens.add(screen)
        host?.requestLayout()
        if (animated && width > 0) {
            mode = PUSH
            startAnimation(from = 0f, to = 1f)
        } else {
            mode = NONE
            progress = 0f
            onStackChanged?.invoke()
        }
        host?.invalidate()
    }

    /** @return false, если снимать нечего — сигнал отдать «назад» системе. */
    fun pop(animated: Boolean = true): Boolean {
        // Летящий переход доигрываем и снимаем уже с согласованного стека,
        // а не отдаём «назад» системе посреди анимации.
        settlePending()
        if (!canPop) return false
        if (animated && width > 0) {
            mode = POP
            startAnimation(from = 0f, to = 1f)
        } else {
            screens.removeAt(screens.size - 1)
            mode = NONE
            progress = 0f
            host?.requestLayout()
            onStackChanged?.invoke()
        }
        host?.invalidate()
        return true
    }

    private fun startAnimation(from: Float, to: Float) {
        progress = from
        animFrom = from
        animTo = to
        animStart = AnimationUtils.currentAnimationTimeMillis()
        // Доводка после свайпа короче полноценного перехода.
        animDuration = if (dragging) Motion.DURATION_SHORT_4 else TRANSITION_MS
        animating = true
        dragging = false
    }

    /**
     * Мгновенно доводит незавершённый переход до конца, без анимации: POP
     * снимает верхний экран, PUSH оставляет уже добавленный. Нужно, когда
     * поверх летящего перехода приходит новый push/pop — стек обязан остаться
     * согласованным.
     */
    private fun settlePending() {
        if (!animating) return
        animating = false
        if (mode == POP) screens.removeAt(screens.size - 1)
        mode = NONE
        progress = 0f
    }

    // ------------------------------------------------------ measure / layout

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        if (edgeZonePx == 0) {
            val configuration = ViewConfiguration.get(ui.context)
            touchSlop = configuration.scaledTouchSlop
            minFlingVelocity = configuration.scaledMinimumFlingVelocity
            edgeZonePx = ui.dp(EDGE_ZONE_DP).toInt()
        }
        // Видимыми могут быть только два верхних экрана, но стек мелкий,
        // а измерение виртуализованного списка стоит копейки.
        for (screen in screens) {
            screen.measure(ui, widthSpec, heightSpec)
        }
        setMeasured(
            View.MeasureSpec.getSize(widthSpec),
            View.MeasureSpec.getSize(heightSpec),
        )
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        for (screen in screens) {
            screen.layout(l, t, r, b)
        }
    }

    // ------------------------------------------------------------------ кадр

    override fun draw(canvas: Canvas, ui: UiContext) {
        advance(ui)

        if (mode == NONE || screens.size < 2) {
            current.draw(canvas, ui)
            return
        }

        val below = screens[screens.size - 2]
        val front = screens[screens.size - 1]
        val span = width.toFloat()
        // Во время перетаскивания кривая не нужна: картинка обязана
        // идти ровно за пальцем.
        val eased = if (dragging) progress else Motion.emphasized.getInterpolation(progress)

        val belowShift: Float
        val frontShift: Float
        val depthAmount: Float
        if (mode == PUSH) {
            belowShift = -span * PARALLAX * eased
            frontShift = span * (1f - eased)
            depthAmount = eased
        } else {
            belowShift = -span * PARALLAX * (1f - eased)
            frontShift = span * eased
            depthAmount = 1f - eased
        }

        var save = canvas.save()
        canvas.translate(belowShift, 0f)
        below.draw(canvas, ui)
        canvas.restoreToCount(save)

        if (depthAmount > 0f) {
            canvas.drawRect(
                left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(),
                ui.fill(ColorMath.withAlpha(ui[Role.SCRIM], SCRIM_ALPHA * depthAmount)),
            )
        }

        save = canvas.save()
        canvas.translate(frontShift, 0f)
        // Экран непрозрачен только по факту того, что нарисовал: фон под
        // ним закрашивает хост, один раз на весь холст. Во время перехода
        // этого мало — верхний экран едет поверх нижнего, и всё, что он
        // не закрасил сам, показывает чужое содержимое насквозь.
        canvas.drawRect(
            left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(),
            ui.fillRole(Role.BACKGROUND),
        )
        front.draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    private fun advance(ui: UiContext) {
        if (!animating) return
        val elapsed = AnimationUtils.currentAnimationTimeMillis() - animStart
        val fraction = (elapsed.toFloat() / animDuration).coerceIn(0f, 1f)
        progress = animFrom + (animTo - animFrom) * fraction
        if (fraction < 1f) {
            ui.requestFrame()
            return
        }
        animating = false
        progress = animTo
        if (mode == POP && progress >= 1f) {
            screens.removeAt(screens.size - 1)
        }
        mode = NONE
        progress = 0f
        ui.requestLayout()
        onStackChanged?.invoke()
    }

    // ----------------------------------------------------------------- ввод

    override fun forEachChild(action: (Node) -> Unit) {
        // Для доступности виден только верхний экран: то, что под ним,
        // читать нельзя, иначе TalkBack пойдёт по скрытому содержимому.
        action(current)
    }

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        (canPop && x - left <= edgeZonePx) || current.wantsDragGesture(x, y)

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        // Пока идёт переход, ввод глотается: попадания всё равно
        // не совпадают с тем, что нарисовано.
        if (animating) return true

        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edgeCandidate = canPop && (event.x - left) <= edgeZonePx
                dragStartX = event.x
                dragging = false
                // Нажатие отдаём экрану в любом случае: если жест окажется
                // не свайпом, кнопка под пальцем должна была подсветиться.
                current.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (edgeCandidate && !dragging && event.x - dragStartX > touchSlop) {
                    dragging = true
                    mode = POP
                    cancelScreenTouch(event, ui)
                }
                if (dragging) {
                    progress = ((event.x - dragStartX) / width.toFloat()).coerceIn(0f, 1f)
                    ui.invalidate()
                    return true
                }
                return current.onTouch(event, ui)
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    tracker.computeCurrentVelocity(1000)
                    val flung = tracker.xVelocity > minFlingVelocity
                    val target = if (flung || progress > 0.5f) 1f else 0f
                    startAnimation(from = progress, to = target)
                    releaseTracker()
                    ui.invalidate()
                    return true
                }
                releaseTracker()
                return current.onTouch(event, ui)
            }

            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    startAnimation(from = progress, to = 0f)
                } else {
                    current.onTouch(event, ui)
                }
                releaseTracker()
                return true
            }
        }
        return false
    }

    private fun cancelScreenTouch(event: MotionEvent, ui: UiContext) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        current.onTouch(cancel, ui)
        cancel.recycle()
    }

    private fun releaseTracker() {
        velocity?.recycle()
        velocity = null
    }

    override fun onDetached() {
        // Свайп возврата мог оборваться без ACTION_UP/CANCEL.
        releaseTracker()
        super.onDetached()
    }

    private companion object {
        const val NONE = 0
        const val PUSH = 1
        const val POP = 2

        /**
         * Длительность перехода. Полсекунды, взятые изначально, ощущаются
         * вязкими: у платформы смена экрана укладывается примерно в треть
         * секунды, и дольше этого переход начинает мешать, а не объяснять.
         */
        const val TRANSITION_MS = Motion.DURATION_MEDIUM_2

        /** Насколько уходящий экран отстаёт от приходящего. */
        const val PARALLAX = 0.25f
        const val SCRIM_ALPHA = 0.25f
        const val EDGE_ZONE_DP = 24f
    }
}
