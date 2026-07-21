package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/** Варианты кнопки Material 3. */
enum class ButtonStyle { FILLED, TONAL, ELEVATED, OUTLINED, TEXT }

/**
 * Кнопка M3.
 *
 * Наглядно показывает, во что превратилась отрисовка: там, где TCUILite
 * рисовал четырёхстоповый градиент, пять линий рамки и тень текста,
 * здесь — round rect, слой состояния и ripple.
 */
class Button(
    text: String,
    var style: ButtonStyle = ButtonStyle.FILLED,
    enabled: Boolean = true,
    var onClick: (() -> Unit)? = null,
) : Node() {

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
    private val strokeRect = RectF()

    private var intrinsicWidth = 0f
    /**
     * Ключ кэша ширины — итоговый размер шрифта в пикселях, а не плотность.
     * Системная настройка размера текста меняет sp, не трогая density, и
     * кэш по плотности такую правку пропускает: подпись остаётся мерена
     * по-старому и вылезает из кнопки.
     */
    private var measuredTextSize = 0f
    private var pressed = false

    /** Контекст с последнего measure — реактивным сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    var text: String = text
        set(value) {
            if (field == value) return
            field = value
            measuredTextSize = 0f
            // Ширина зависит от подписи — новой длине нужен перемер, а не только кадр.
            host?.requestLayout()
            host?.invalidate()
        }

    /**
     * Активна ли кнопка. Меняется и на лету: выключение гасит тень, волну и
     * фокус и перекрашивает контейнер, а службам доступности сообщается, что
     * узел больше не нажимается. Размер от enabled не зависит — перемер не нужен.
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

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val textSize = ui.sp(TextStyle.LABEL_LARGE.sizeSp)
        if (measuredTextSize != textSize) {
            paint.textSize = textSize
            paint.typeface = ui.medium
            val padding = ui.dp(if (style == ButtonStyle.TEXT) PADDING_TEXT_DP else PADDING_DP)
            intrinsicWidth = paint.measureText(text) + padding * 2f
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
        // Кнопка занимает всё, что ей выдали. Куда её прижать и жать ли до
        // подписи — решает контейнер своим выравниванием: он один видит
        // соседей. Раньше кнопка выравнивала себя внутри собственных
        // границ, то есть делала ту же работу второй раз и по своим
        // правилам.
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)
        val content = contentColor(ui)

        // Выключенная приподнятая кнопка ложится плашмя: M3 гасит и тень.
        if (style == ButtonStyle.ELEVATED && enabled) {
            Elevation.draw(
                canvas = canvas,
                bounds = bounds,
                cornerPx = corner,
                level = Elevation.LEVEL_1,
                shadowColor = ui[Role.SHADOW],
                density = ui.density,
                paint = ui.paint,
            )
        }

        containerColor(ui)?.let { container ->
            canvas.drawRoundRect(bounds, corner, corner, ui.fill(container))
        }

        if (style == ButtonStyle.OUTLINED) {
            val stroke = ui.dp(STROKE_DP)
            strokeRect.set(bounds)
            strokeRect.inset(stroke / 2f, stroke / 2f)
            val strokeCorner = Shape.resolve(Shape.FULL, strokeRect.height(), ui.density)
            canvas.drawRoundRect(
                strokeRect, strokeCorner, strokeCorner,
                ui.stroke(outlineColor(ui), stroke),
            )
        }

        // Выключенная кнопка не отзывается: ни фокуса, ни волны.
        if (enabled) {
            // Клавиатурный фокус — подложка по всей таблетке, той же формы, что
            // и волна. Ложится под волну: нажатая и одновременно сфокусированная
            // кнопка в M3 показывает оба слоя сразу, и верхним обязано быть
            // нажатие — иначе отклик на палец теряется под ровной плёнкой фокуса.
            if (isFocused) {
                StateLayer.draw(canvas, bounds, corner, content, StateLayer.FOCUS, ui.paint)
            }
            if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
                ui.requestFrame()
            }
        }

        paint.color = content
        // ascent/descent отдают те же числа, а fontMetrics выделяет объект
        // на каждый кадр — правило то же, что в NavigationBar и Tabs.
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(text, bounds.centerX(), baseline, paint)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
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

    // ---------------------------------------------------------- доступность

    override val accessibilityLabel: CharSequence get() = text

    override val accessibilityClassName: String get() = ClassNames.BUTTON

    override val isAccessibilityClickable: Boolean get() = enabled

    override val isAccessibilityEnabled: Boolean get() = enabled

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        if (!enabled) return false
        val action = onClick ?: return false
        action()
        return true
    }

    /**
     * Выключенный компонент M3 не красится в серый, а гасится альфой поверх
     * той же роли — остаётся выключенным в любом скине. Так же поступает и
     * [IconButton], и платформенный `MaterialButton`.
     */
    private fun containerColor(ui: UiContext): Int? = when {
        !enabled -> when (style) {
            ButtonStyle.FILLED, ButtonStyle.TONAL, ButtonStyle.ELEVATED ->
                ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_CONTAINER_ALPHA)

            ButtonStyle.OUTLINED, ButtonStyle.TEXT -> null
        }

        else -> when (style) {
            ButtonStyle.FILLED -> ui[Role.PRIMARY]
            ButtonStyle.TONAL -> ui[Role.SECONDARY_CONTAINER]
            // M3 задаёт контейнер приподнятой кнопки именно ролью, а не
            // подмешиванием тинта: иначе она сливается с поверхностью под собой.
            ButtonStyle.ELEVATED -> ui[Role.SURFACE_CONTAINER_LOW]
            ButtonStyle.OUTLINED, ButtonStyle.TEXT -> null
        }
    }

    private fun contentColor(ui: UiContext): Int = when {
        !enabled -> ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_ALPHA)
        else -> when (style) {
            ButtonStyle.FILLED -> ui[Role.ON_PRIMARY]
            ButtonStyle.TONAL -> ui[Role.ON_SECONDARY_CONTAINER]
            ButtonStyle.ELEVATED, ButtonStyle.OUTLINED, ButtonStyle.TEXT -> ui[Role.PRIMARY]
        }
    }

    private fun outlineColor(ui: UiContext): Int =
        if (enabled) {
            ui[Role.OUTLINE]
        } else {
            ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_CONTAINER_ALPHA)
        }

    private companion object {
        const val HEIGHT_DP = 40f
        const val PADDING_DP = 24f
        const val PADDING_TEXT_DP = 12f
        const val STROKE_DP = 1f

        const val DISABLED_ALPHA = 0.38f
        const val DISABLED_CONTAINER_ALPHA = 0.12f
    }
}
