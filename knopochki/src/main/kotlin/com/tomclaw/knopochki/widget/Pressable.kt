package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role

/**
 * Кликабельный контейнер — общая основа отклика на касание.
 *
 * До него press, ripple, слой фокуса и озвучка «кнопкой» переписывались в
 * каждом нажимаемом виджете ([Button], [ListItem], [Chip]) слово в слово.
 * Здесь это один раз: оборачиваешь любой узел — и он нажимается по правилам
 * Material 3. Аналог `Modifier.clickable`/`Surface(onClick=…)` из Compose и
 * кликабельного `MaterialCardView` из View-мира.
 *
 * Порядок слоёв повторяет платформу: тень, заливка контейнера, плёнка
 * состояния и **ripple рисуются под содержимым**, а не поверх — иначе волна
 * легла бы на текст, чего в системе не бывает. Отклик обрезается формой
 * контейнера ([cornerToken]).
 *
 * Клавиатура и доступность достаются даром: активацию Enter/Space/центром
 * D-pad подводит [com.tomclaw.knopochki.core.FocusManager] через
 * [performAccessibilityClick], а фокус рисуется тем же слоем, что и нажатие.
 *
 * Без обработчика (или при `enabled = false`) узел прозрачен: касание и
 * обход доступности уходят внутрь, к содержимому, будто обёртки нет.
 *
 * Что намеренно не здесь: подсветка под наведение мышью (событий hover в
 * узлы движок не подаёт — это касание-first), долгое нажатие и расширение
 * зоны касания до 48dp. Их место — в отдельных шагах, а не в фундаменте.
 */
class Pressable(
    val content: Node,
    private val containerRole: Int? = null,
    private val stateColorRole: Int = Role.ON_SURFACE,
    private val cornerToken: Float = Shape.NONE,
    private val paddingDp: Float = 0f,
    private val elevationLevel: Int = Elevation.LEVEL_0,
    private val label: CharSequence? = null,
    enabled: Boolean = true,
    var onClick: (() -> Unit)? = null,
) : Node() {

    private val ripple = Ripple()
    private val bounds = RectF()
    private var paddingPx = 0
    private var pressed = false

    /** Контекст с последнего measure — реактивным сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /**
     * Активна ли кнопка. Меняется и на лету: выключение под нажатием гасит
     * волну и перерисовывает контейнер, а службам доступности сообщается, что
     * узел больше не нажимается. Размер от этого не зависит — перемер не нужен.
     */
    var enabled: Boolean = enabled
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                ripple.reset()
                pressed = false
            }
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /** Структурно кнопка: есть что нажать, пусть и выключено. */
    private val hasClick: Boolean get() = onClick != null

    /** Отвечает ли на касание прямо сейчас. */
    private val clickable: Boolean get() = hasClick && enabled

    /** Узел уходит в пул: волна и нажатие принадлежали прежним данным. */
    override fun onRecycled() {
        super.onRecycled()
        ripple.reset()
        pressed = false
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        paddingPx = ui.dp(paddingDp).toInt()
        val size = View.MeasureSpec.getSize(widthSpec)
        val mode = View.MeasureSpec.getMode(widthSpec)
        val inner = maxOf(0, size - paddingPx * 2)

        // Режим переносится ребёнку, а не подменяется на EXACTLY: у
        // неограниченной ширины размер приходит нулевым, и приказ «ровно
        // ноль» заставил бы текст переноситься по букве. Ровно как в [Surface].
        val childWidthSpec = when (mode) {
            View.MeasureSpec.EXACTLY ->
                View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY)

            View.MeasureSpec.AT_MOST ->
                View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.AT_MOST)

            else -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        // Высоту разбираем так же, как ширину: заданную (EXACTLY) заполняем,
        // иначе обнимаем содержимое. Без этого Pressable нельзя было вписать в
        // слот фиксированной высоты.
        val heightSize = View.MeasureSpec.getSize(heightSpec)
        val heightMode = View.MeasureSpec.getMode(heightSpec)
        val innerHeight = maxOf(0, heightSize - paddingPx * 2)
        val childHeightSpec = if (heightMode == View.MeasureSpec.EXACTLY) {
            View.MeasureSpec.makeMeasureSpec(innerHeight, View.MeasureSpec.EXACTLY)
        } else {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        content.measure(ui, childWidthSpec, childHeightSpec)

        val width = when (mode) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, content.measuredWidth + paddingPx * 2)
            else -> content.measuredWidth + paddingPx * 2
        }
        val height = when (heightMode) {
            View.MeasureSpec.EXACTLY -> heightSize
            View.MeasureSpec.AT_MOST -> minOf(heightSize, content.measuredHeight + paddingPx * 2)
            else -> content.measuredHeight + paddingPx * 2
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        content.layout(l + paddingPx, t + paddingPx, r - paddingPx, b - paddingPx)
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(cornerToken, bounds.height(), ui.density)

        if (elevationLevel != Elevation.LEVEL_0) {
            Elevation.draw(
                canvas = canvas,
                bounds = bounds,
                cornerPx = corner,
                level = elevationLevel,
                shadowColor = ui[Role.SHADOW],
                density = ui.density,
                paint = ui.paint,
            )
        }

        containerRole?.let { role ->
            canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(role))
        }

        // Слои отклика — под содержимым. Фокус ложится под волну: нажатая и
        // сфокусированная разом кнопка в M3 показывает оба слоя, и верхним
        // обязано быть нажатие, иначе палец теряется под ровной плёнкой.
        if (clickable) {
            val stateColor = ui[stateColorRole]
            if (isFocused) {
                StateLayer.draw(canvas, bounds, corner, stateColor, StateLayer.FOCUS, ui.paint)
            }
            if (ripple.draw(canvas, bounds, corner, stateColor, ui.paint)) {
                ui.requestFrame()
            }
        }

        content.draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        // Кнопка — хоть выключенная — озвучивает себя одной строкой:
        // вложенные тексты отдельными пунктами лишь повторили бы подпись, а
        // выключенная кнопка обязана остаться кнопкой, а не рассыпаться в
        // текст. Декоративная обёртка (без обработчика) — наоборот, весь
        // обход отдаёт содержимому.
        if (!hasClick) action(content)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        // Без обработчика обёртки будто нет — жест уходит внутрь. Выключенная
        // кнопка жест съедает молча: ни волны, ни провала к содержимому.
        if (!hasClick) return content.onTouch(event, ui)
        if (!enabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
                ripple.press(event.x, event.y, bounds)
                pressed = true
                ui.requestFrame()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                // Палец ушёл за край — нажатие снимаем, но волна доигрывает
                // уходом, как на платформе, а не срезается.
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

    override fun wantsDragGesture(x: Float, y: Float): Boolean =
        if (hasClick) false else content.wantsDragGesture(x, y)

    // ------------------------------------------------------------ доступность

    override val accessibilityLabel: CharSequence?
        get() = if (hasClick) label ?: firstLabel(content) else null

    override val accessibilityClassName: String
        get() = if (hasClick) ClassNames.BUTTON else ClassNames.VIEW

    override val isAccessibilityClickable: Boolean get() = clickable

    override val isAccessibilityEnabled: Boolean get() = enabled

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        val action = onClick ?: return false
        if (!enabled) return false
        action()
        ui.invalidate()
        ui.notifyStateChanged(this)
        return true
    }

    /** Первая подпись в глубине содержимого — разумный label по умолчанию. */
    private fun firstLabel(node: Node): CharSequence? {
        node.accessibilityLabel?.let { return it }
        var result: CharSequence? = null
        node.forEachChild { child -> if (result == null) result = firstLabel(child) }
        return result
    }
}
