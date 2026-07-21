package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Снекбар M3.
 *
 * Узел растянут на всю выданную площадь, но занята из неё только полоса
 * внизу: полная площадь нужна, чтобы полоса стояла у нижней кромки экрана,
 * а не у нижней кромки того, под чем её положили. Всё остальное узел
 * пропускает сквозь себя — снекбар не модальный, и касание мимо полосы
 * обязано дойти до содержимого.
 *
 * Отсчёт до автоскрытия и передача очереди идут по часам кадра. Своего
 * таймера у узла нет, а `Handler` завёл бы в движке второй источник кадров
 * помимо [UiContext.requestFrame] — тот самый, из-за которого потом ловят
 * перерисовки после отсоединения от окна. Плата известна: пока полоса
 * висит, кадры запрашиваются подряд все четыре секунды.
 */
class Snackbar : Node() {

    private val textNode = Text("", TextStyle.BODY_MEDIUM, Role.INVERSE_ON_SURFACE)
    private val actionNode = Action()
    private val bar = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var hasAction = false
    private var grabbed = false

    /**
     * Смахивание вниз.
     *
     * Полосу, которая мешает, руки пробуют убрать пальцем — и она обязана
     * убираться. Механика та же, что у нижнего листа: тянем за полосу,
     * отпускаем, и она либо доезжает вниз, либо возвращается на место.
     */
    private var dragging = false
    private var downY = 0f
    private var dragOffset = 0f
    private var touchSlop = 0
    private var minFlingVelocity = 0
    private var velocity: VelocityTracker? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var marginPx = 0
    private var textPaddingPx = 0
    private var actionPaddingPx = 0
    private var verticalPaddingPx = 0
    private var barHeightPx = 0

    /** Момент показа — от него отсчитывается автоскрытие. */
    private var shownAt = 0L

    /**
     * Отложенное сообщение — то, что выедет, когда текущая полоса уйдёт.
     *
     * Признак заведён отдельно, а не выражен через `null` в тексте: пустая
     * подпись — сообщение как сообщение, и отличать по ней очередь нельзя.
     */
    private var hasPending = false
    private var pendingText = ""
    private var pendingAction: String? = null
    private var pendingOnAction: (() -> Unit)? = null

    /** Момент начала перелёта и доля, с которой он стартовал. */
    private var animStart = 0L
    private var animFrom = 0f

    private var visible = false
        set(value) {
            if (field == value) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // Отсчёт ведём от того, что сейчас на экране: полоса, снятая на
            // середине выезда, обязана уйти вниз оттуда, где её застали.
            animFrom = progressAt(now)
            animStart = now
            field = value
            // Видимость меняет занимаемую высоту с нуля на всю выданную и
            // обратно, поэтому одной перерисовкой не обойтись.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Показать сообщение.
     *
     * Текст под собой полоса не подменяет. Пока она на экране, новое
     * сообщение встаёт в очередь, а сама полоса уходит вниз — и только
     * освободив место, выезжает следующая. Так же поступает платформенный
     * `Snackbar`: подмена на месте читается как сбой, потому что прочитанное
     * сообщение молча превращается в другое, и момента смены не видно.
     * Повторный вызов с тем же текстом — не исключение: полоса обязана
     * показать, что сообщение новое.
     *
     * В очереди держится ровно одно сообщение: пока текущая полоса уходит,
     * новый вызов вытесняет отложенный. Копить их у одного якоря незачем —
     * к своей очереди они устареют, а платформа поступает так же.
     */
    fun show(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
        if (isOnScreen) {
            pendingText = text
            pendingAction = action
            pendingOnAction = onAction
            hasPending = true
            // Уходящую полосу второй раз не трогаем: сеттер отсечёт
            // одинаковое значение, и уход доиграет с той же точки отсчёта.
            dismiss()
            host?.invalidate()
            return
        }
        display(text, action, onAction, AnimationUtils.currentAnimationTimeMillis())
    }

    fun dismiss() {
        visible = false
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val width = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        if (!isOnScreen) {
            setMeasured(width, 0)
            return
        }

        rtl = ui.isRtl
        if (touchSlop == 0) {
            val configuration = ViewConfiguration.get(ui.context)
            touchSlop = configuration.scaledTouchSlop
            minFlingVelocity = configuration.scaledMinimumFlingVelocity
        }
        marginPx = ui.dp(MARGIN_DP).toInt()
        textPaddingPx = ui.dp(TEXT_PADDING_DP).toInt()
        actionPaddingPx = ui.dp(ACTION_PADDING_DP).toInt()
        verticalPaddingPx = ui.dp(VERTICAL_PADDING_DP).toInt()
        // Сообщение прижато к началу полосы, и в RTL это правый край:
        // перенесённая вторая строка обязана идти оттуда же.
        textNode.align = if (rtl) TextAlign.END else TextAlign.START

        val barWidth = maxOf(0, width - marginPx * 2)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        var textSpace = barWidth - textPaddingPx * 2
        if (hasAction) {
            actionNode.measure(
                ui,
                View.MeasureSpec.makeMeasureSpec(barWidth, View.MeasureSpec.AT_MOST),
                free,
            )
            textSpace = barWidth - textPaddingPx - actionPaddingPx - actionNode.measuredWidth
        }
        textNode.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(maxOf(0, textSpace), View.MeasureSpec.AT_MOST),
            free,
        )

        // 48dp — минимум, а не размер: длинное сообщение переносится на вторую
        // строку, и полоса растёт под него.
        barHeightPx = maxOf(
            ui.dp(MIN_HEIGHT_DP).toInt(),
            textNode.measuredHeight + verticalPaddingPx * 2,
        )
        setMeasured(width, maxOf(0, View.MeasureSpec.getSize(heightSpec)))
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        if (!isOnScreen) return

        val bottom = b - marginPx
        bar.set(
            (l + marginPx).toFloat(),
            (bottom - barHeightPx).toFloat(),
            (r - marginPx).toFloat(),
            bottom.toFloat(),
        )

        val centerY = bottom - barHeightPx / 2
        // Сообщение идёт со стороны начала полосы, кнопка — с конца:
        // в RTL они меняются местами вместе со своими отступами.
        if (hasAction) {
            val top = centerY - actionNode.measuredHeight / 2
            val actionLeft = if (rtl) {
                l + marginPx + actionPaddingPx
            } else {
                r - marginPx - actionPaddingPx - actionNode.measuredWidth
            }
            actionNode.layout(
                actionLeft, top,
                actionLeft + actionNode.measuredWidth, top + actionNode.measuredHeight,
            )
        }
        val textLeft = if (rtl) {
            r - marginPx - textPaddingPx - textNode.measuredWidth
        } else {
            l + marginPx + textPaddingPx
        }
        val textTop = centerY - textNode.measuredHeight / 2
        textNode.layout(
            textLeft, textTop,
            textLeft + textNode.measuredWidth,
            textTop + textNode.measuredHeight,
        )
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (!visible && progress <= 0f) {
            // Место освободилось — выпускаем отложенное сообщение. Очередь
            // двигают часы кадра: своего таймера у узла нет по той же
            // причине, по какой нет и у автоскрытия.
            if (hasPending) {
                release(now)
                // Этим же кадром её не нарисовать: подпись сменилась, а
                // мерена ещё прошлая. До перемера полоса всё равно стоит под
                // нижней кромкой — показывать нечего.
                return
            }
            // Полоса ушла, но разметка всё ещё держит под узел всю площадь —
            // узнать о нуле она может только следующим проходом.
            if (measuredHeight > 0) ui.requestLayout()
            return
        }
        // Пока полосу тянут, отсчёт стоит: полоса, растаявшая посреди
        // смахивания, читается как сорвавшийся жест, а не как истёкшее время.
        // Держать его на одном лишь касании нельзя: не доехавший до узла
        // ACTION_UP оставил бы полосу висеть навсегда, а так её в худшем
        // случае уберут те же четыре секунды.
        if (dragging) shownAt = now
        if (now - animStart < currentDuration && !dragging) {
            ui.requestFrame()
        } else if (visible) {
            if (now - shownAt >= TIMEOUT_MS) dismiss() else ui.requestFrame()
        }

        // Полоса выезжает из-под нижней кромки целиком, вместе с отступом:
        // иначе на середине движения из-за края торчит её уголок.
        val save = canvas.save()
        canvas.translate(0f, (1f - progress) * (bar.height() + marginPx))

        val corner = Shape.resolve(Shape.EXTRA_SMALL, bar.height(), ui.density)
        Elevation.draw(
            canvas = canvas,
            bounds = bar,
            cornerPx = corner,
            level = Elevation.LEVEL_3,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(bar, corner, corner, ui.fillRole(Role.INVERSE_SURFACE))

        textNode.draw(canvas, ui)
        if (hasAction) actionNode.draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!isOnScreen) return false
        // Пока полоса летит, ловить по ней нечего: нарисована она со сдвигом,
        // а разметка стоит на месте, и попадания разъехались бы с картинкой.
        if (!isSettled) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bar.contains(event.x, event.y)) return false
                grabbed = true
                dragging = false
                downY = event.y
                dragOffset = 0f
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                // Палец на полосе отодвигает автоскрытие: полоса, исчезнувшая
                // из-под пальца, забирает нажатие с собой.
                shownAt = AnimationUtils.currentAnimationTimeMillis()
                if (hasAction) actionNode.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!grabbed) return false
                velocity?.addMovement(event)
                if (!dragging && event.y - downY > touchSlop) {
                    dragging = true
                    // Жест оказался смахиванием — снимаем нажатие с кнопки.
                    if (hasAction) cancelAction(event, ui)
                }
                if (dragging) {
                    dragOffset = (event.y - downY).coerceAtLeast(0f)
                    ui.invalidate()
                } else if (hasAction) {
                    actionNode.onTouch(event, ui)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!grabbed) return false
                grabbed = false
                if (dragging) {
                    val tracker = velocity
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val flungDown = (tracker?.yVelocity ?: 0f) > minFlingVelocity
                    val span = bar.height() + marginPx
                    val pastHalf = span > 0f && dragOffset > span / 2f
                    val now = AnimationUtils.currentAnimationTimeMillis()
                    // Отсчёт продолжается с той доли, где полосу отпустили.
                    animFrom = progressAt(now)
                    animStart = now
                    dragging = false
                    dragOffset = 0f
                    if (flungDown || pastHalf) {
                        visible = false
                    } else {
                        // Вернулась на место — отсчёт автоскрытия заново.
                        shownAt = now
                    }
                    ui.invalidate()
                } else if (hasAction) {
                    actionNode.onTouch(event, ui)
                }
                velocity?.recycle()
                velocity = null
                return true
            }
        }
        return false
    }

    /**
     * В обход отдаётся только кнопка: сообщение снекбар озвучивает сам, а
     * отдельным узлом оно читалось бы дважды.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        if (isOnScreen && hasAction) action(actionNode)
    }

    // ------------------------------------------------------------ доступность

    /** Ушедшая полоса для сервисов доступности не существует. */
    override val accessibilityLabel: CharSequence?
        get() = if (isOnScreen) textNode.text else null

    // ------------------------------------------------------------ внутреннее

    private fun cancelAction(event: MotionEvent, ui: UiContext) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        actionNode.onTouch(cancel, ui)
        cancel.recycle()
    }

    override fun onDetached() {
        // Свайп закрытия мог оборваться без ACTION_UP/CANCEL.
        velocity?.recycle()
        velocity = null
        super.onDetached()
    }

    /** Выпустить отложенное сообщение: место под нижней кромкой свободно. */
    private fun release(now: Long) {
        hasPending = false
        // Значения уходят параметрами, а не читаются из полей внутри: обработчик
        // кнопки переживёт полосу, и подчистить поля после надо без оглядки.
        display(pendingText, pendingAction, pendingOnAction, now)
        pendingText = ""
        pendingAction = null
        pendingOnAction = null
    }

    private fun display(
        text: String,
        action: String?,
        onAction: (() -> Unit)?,
        now: Long,
    ) {
        textNode.text = text
        hasAction = action != null
        actionNode.label = action.orEmpty()
        // Действие снимает полосу само: снекбар, оставшийся висеть после
        // нажатия, читается как непринятое нажатие.
        actionNode.onClick = {
            dismiss()
            onAction?.invoke()
        }
        shownAt = now
        visible = true
    }

    /** Полоса занимает место, пока видна или пока не доиграла уход. */
    private val isOnScreen: Boolean
        get() = visible || progressAt(AnimationUtils.currentAnimationTimeMillis()) > 0f

    /**
     * Уход заметно короче выезда: 150 мс против 250.
     *
     * Смена одного сообщения на другое складывается из ухода и выезда, и
     * на равных длительностях пауза между ними тянется заметно дольше, чем
     * в оригинале. Уходящее сообщение уже прочитано — задерживать на нём
     * нечего, а появление нового наоборот стоит показать.
     */
    private val currentDuration: Long
        get() = if (visible) ENTER_MS else EXIT_MS

    /** Полоса стоит на месте: не летит и не собирается уходить. */
    private val isSettled: Boolean
        get() = visible &&
            AnimationUtils.currentAnimationTimeMillis() - animStart >= currentDuration

    /** Доля выезда: 0 — полоса под кромкой, 1 — стоит на месте. */
    private fun progressAt(now: Long): Float {
        if (dragging) {
            val span = bar.height() + marginPx
            if (span > 0f) return (1f - dragOffset / span).coerceIn(0f, 1f)
        }
        val target = if (visible) 1f else 0f
        if (animStart == 0L) return target
        val fraction = ((now - animStart).toFloat() / currentDuration).coerceIn(0f, 1f)
        // Появление тормозит у края, уход разгоняется вниз — так M3 разводит
        // вход и выход, и полоса не выпадает рывком.
        val curve = if (visible) Motion.emphasizedDecelerate else Motion.emphasizedAccelerate
        return animFrom + (target - animFrom) * curve.getInterpolation(fraction)
    }

    /**
     * Кнопка действия.
     *
     * Готовый [Button] не подошёл: цвет содержимого он выбирает по стилю,
     * а полоса стоит на инвертированной поверхности, и текст на ней —
     * `inversePrimary`. Отдельным узлом кнопка сделана ради доступности:
     * сервисам положено видеть самостоятельный нажимаемый элемент, а не
     * хвост подписи снекбара.
     */
    private class Action : Node() {

        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val ripple = Ripple()

        /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
        override fun onRecycled() {
            super.onRecycled()
            ripple.reset()
            pressed = false
        }

        private val bounds = RectF()

        private var intrinsicWidth = 0f
        /** Ключ кэша — размер шрифта в пикселях: см. пояснение в Button. */
        private var measuredTextSize = 0f
        private var pressed = false

        var onClick: (() -> Unit)? = null

        var label: String = ""
            set(value) {
                if (field == value) return
                field = value
                measuredTextSize = 0f
            }

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            val textSize = ui.sp(TextStyle.LABEL_LARGE.sizeSp)
            if (measuredTextSize != textSize) {
                paint.textSize = textSize
                paint.typeface = ui.medium
                intrinsicWidth = paint.measureText(label) + ui.dp(PADDING_DP) * 2f
                measuredTextSize = textSize
            }
            val size = View.MeasureSpec.getSize(widthSpec)
            val width = when (View.MeasureSpec.getMode(widthSpec)) {
                View.MeasureSpec.EXACTLY -> size
                View.MeasureSpec.AT_MOST -> minOf(size, ceil(intrinsicWidth).toInt())
                else -> ceil(intrinsicWidth).toInt()
            }
            setMeasured(width, ui.dp(HEIGHT_DP).toInt())
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        }

        override fun draw(canvas: Canvas, ui: UiContext) {
            val content = ui[Role.INVERSE_PRIMARY]
            val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)
            if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
                ui.requestFrame()
            }
            paint.color = content
            // ascent/descent отдают те же числа, а fontMetrics выделяет объект
            // на каждый кадр — правило то же, что в NavigationBar и Tabs.
            val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(label, bounds.centerX(), baseline, paint)
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!bounds.contains(event.x, event.y)) return false
                    ripple.press(event.x, event.y, bounds)
                    pressed = true
                    ui.requestFrame()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pressed && !bounds.contains(event.x, event.y)) {
                        ripple.cancel()
                        ui.requestFrame()
                        pressed = false
                    }
                    return pressed
                }
                MotionEvent.ACTION_UP -> {
                    if (!pressed) return false
                    pressed = false
                    ripple.release()
                    ui.requestFrame()
                    onClick?.invoke()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    ripple.cancel()
                    ui.requestFrame()
                    pressed = false
                    return false
                }
            }
            return false
        }

        override val accessibilityLabel: CharSequence get() = label

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        override fun performAccessibilityClick(ui: UiContext): Boolean {
            val action = onClick ?: return false
            action()
            return true
        }

        private companion object {
            const val HEIGHT_DP = 36f
            const val PADDING_DP = 12f
        }
    }

    private companion object {
        const val MARGIN_DP = 16f
        const val MIN_HEIGHT_DP = 48f
        const val TEXT_PADDING_DP = 16f

        /** У кнопки есть свой внутренний отступ, поэтому от края хватает 8dp. */
        const val ACTION_PADDING_DP = 8f
        const val VERTICAL_PADDING_DP = 12f

        const val TIMEOUT_MS = 4000L
        val ENTER_MS = Motion.DURATION_MEDIUM_1
        val EXIT_MS = Motion.DURATION_SHORT_3
    }
}
