package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.StateLayer

/**
 * Общая механика однострочного ряда «иконка + подпись» с волной нажатия.
 *
 * Ровно то, что дословно совпадало у пункта меню ([Menu]) и пункта
 * навигационной панели ([NavigationDrawer]): настройка кисти, однострочная
 * подрезка с кэшем, контур иконки, волна и конечный автомат нажатия.
 * Расходятся эти двое в другом — меню меряется по содержимому и красит иконку
 * с подписью разными ролями, панель тянется во всю ширину и прячет выбранный
 * пункт в закрашенную пилюлю, — и всё различное остаётся у них.
 *
 * Поэтому здесь помощник по композиции, а не общий предок: пункту панели
 * своя база уже нужна (`NavigationDrawer.Entry` роднит его с заголовком
 * раздела), а второго родителя у класса не бывает. Владелец держит ряд полем,
 * задаёт геометрию сам и сам решает, где что нарисовать.
 *
 * Форму волны и фокуса — угол скругления — тоже задаёт владелец: у меню
 * пункты идут вплотную и волна прямоугольна, у панели это пилюля в половину
 * высоты. Общего значения тут нет, и подставлять его за владельца нельзя.
 */
internal class IconLabelRow {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val metrics = Paint.FontMetrics()
    private val ripple = Ripple()

    private var pressed = false
    private var iconPath: Path? = null

    /** Ключ кэша кисти — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var textScale = 0f

    /** Подпись, уже подрезанная под доступную ширину. */
    private var display: CharSequence = ""
    private var ellipsizedFor = -1f

    /**
     * Настроить кисть под стиль. Зовётся на каждом измерении, но метрики
     * перекладывает только при смене масштаба текста — иначе это лишняя
     * работа на горячем пути.
     */
    fun configure(ui: UiContext, style: TextStyle) {
        if (textScale == ui.textScale) return
        paint.textSize = ui.sp(style.sizeSp)
        paint.typeface = if (style.isMedium) ui.medium else ui.regular
        paint.getFontMetrics(metrics)
        textScale = ui.textScale
        ellipsizedFor = -1f
    }

    /** Направление письма: подпись выравнивается кистью, без пересчёта ширины. */
    fun align(rtl: Boolean) {
        paint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
    }

    /** Ширина строки целиком — нужна меню, чтобы померить себя по содержимому. */
    fun measureText(text: CharSequence): Float = paint.measureText(text, 0, text.length)

    /**
     * Подрезать подпись под [available]. Многоточие ставится здесь, а не в
     * кадре: [TextUtils.ellipsize] выделяет строку, а в draw аллокациям не
     * место. Повторный вызов с той же шириной — бесплатный.
     */
    fun ellipsize(text: CharSequence, available: Float) {
        if (ellipsizedFor == available) return
        display = TextUtils.ellipsize(text, paint, available, TextUtils.TruncateAt.END)
        ellipsizedFor = available
    }

    /** Добыть контур иконки под размер. null — иконки нет или размер нулевой. */
    fun setIcon(icon: Glyph?, sizePx: Float) {
        iconPath = if (icon != null && sizePx > 0f) GlyphCache.path(icon, sizePx) else null
    }

    /** Базовая линия однострочной подписи по центру [centerY]. */
    fun baseline(centerY: Float): Float = centerY - (metrics.ascent + metrics.descent) / 2f

    // ------------------------------------------------------------- отрисовка

    /** Плёнка клавиатурного фокуса — под волной и той же формой. */
    fun drawFocus(canvas: Canvas, bounds: RectF, corner: Float, color: Int, ui: UiContext) {
        StateLayer.draw(canvas, bounds, corner, color, StateLayer.FOCUS, ui.paint)
    }

    /** Волна нажатия. Возвращает true, пока ей нужен следующий кадр. */
    fun drawRipple(
        canvas: Canvas,
        bounds: RectF,
        corner: Float,
        color: Int,
        ui: UiContext,
    ): Boolean = ripple.draw(canvas, bounds, corner, color, ui.paint)

    /** Иконка левым верхним углом в ([left], [top]). Нет иконки — ничего. */
    fun drawIcon(canvas: Canvas, left: Float, top: Float, color: Int, ui: UiContext) {
        val ready = iconPath ?: return
        GlyphCache.draw(canvas, ready, left, top, color, ui.paint)
    }

    /** Подпись базовой линией в ([x], [baseline]). Выравнивание задано [align]. */
    fun drawText(canvas: Canvas, x: Float, baseline: Float, color: Int) {
        paint.color = color
        canvas.drawText(display, 0, display.length, x, baseline, paint)
    }

    // -------------------------------------------------------------- нажатие

    /**
     * Конечный автомат нажатия: волна на DOWN, отмена при уходе пальца за
     * пределы [bounds], срабатывание [activate] на UP. Один в один
     * платформенное поведение кнопки. Возвращает, обработано ли событие.
     */
    fun onTouch(
        event: MotionEvent,
        bounds: RectF,
        ui: UiContext,
        activate: () -> Unit,
    ): Boolean {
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
                activate()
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

    /** Строка ушла в пул — волна и нажатие принадлежали прежнему индексу. */
    fun reset() {
        ripple.reset()
        pressed = false
    }
}
