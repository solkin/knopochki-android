package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Чип M3 — assist в покое, filter при выборе.
 *
 * Выбранный чип меняет ширину: со стороны начала вёрстки появляется галочка
 * и раздвигает подпись. Это не оплошность, а поведение спецификации — по
 * нему выбор читается боковым зрением, без разбора цвета, что важно и при
 * дальтонизме, и на выцветшем экране. Ценой идёт полный проход разметки на
 * каждое переключение, но чипов на экране единицы.
 *
 * Подпись рисуется в одну строку: 32dp высоты второй строке взяться неоткуда,
 * а тянуть сюда [android.text.StaticLayout] ради заведомо однострочного
 * текста — лишний объект на каждый чип.
 *
 * Подпись, которой не хватило ширины, подрезается многоточием внутри формы.
 * Так делает и платформа: у штатного `TextView` с `maxWidth` коробка держит
 * текст, а не наоборот. Вылезшая за обводку подпись выглядит не тесным
 * чипом, а сломанной вёрсткой — тем более что рядом с чипом почти всегда
 * стоит соседний, и текст полез бы прямо на него.
 */
class Chip(
    label: CharSequence,
    checked: Boolean = false,
    var onCheckedChange: ((Boolean) -> Unit)? = null,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Своя кисть для галочки: скруглённые концы нужны только ей, а общую
     * кисть из [UiContext] сбрасывают все подряд.
     */
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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
    private val checkBox = RectF()
    private val check = Path()

    private var heightPx = 0f
    private var strokePx = 0f
    private var checkSizePx = 0f
    private var checkGapPx = 0f
    private var paddingPx = 0f
    private var leadingPaddingPx = 0f

    private var textWidth = 0f
    private var textLeft = 0f
    private var intrinsicWidth = 0f
    private var measuredScale = 0f
    private var pressed = false

    /** Подпись, уже подрезанная под коробку, и её ширина. */
    private var display: CharSequence = label
    private var displayWidth = 0f

    /** Ширина, под которую считалась подрезка. Ключ кэша, а не размер. */
    private var ellipsizedFor = -1f

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    var label: CharSequence = label
        set(value) {
            if (field == value) return
            field = value
            measuredScale = 0f
            ellipsizedFor = -1f
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Смена состояния из любого источника — палец, сервис доступности или
     * присваивание из кода — сообщается через [onCheckedChange]. Обратная
     * запись в это же свойство петли не создаёт: одинаковое значение
     * отсекается сразу.
     */
    var checked: Boolean = checked
        set(value) {
            if (field == value) return
            field = value
            onCheckedChange?.invoke(value)
            // Галочка меняет ширину чипа, поэтому здесь нужна не
            // перерисовка, а полный проход разметки.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        heightPx = ui.dp(HEIGHT_DP)
        strokePx = ui.dp(STROKE_DP)
        checkSizePx = ui.dp(CHECK_DP)
        checkGapPx = ui.dp(CHECK_GAP_DP)
        paddingPx = ui.dp(PADDING_DP)
        checkPaint.strokeWidth = ui.dp(CHECK_STROKE_DP)

        // Сверяемся с масштабом текста, а не с плотностью экрана: системная
        // настройка размера шрифта меняет `sp`, не трогая `density`, и по
        // плотности такая правка прошла бы мимо кэша.
        if (measuredScale != ui.textScale) {
            paint.textSize = ui.sp(LABEL_STYLE.sizeSp)
            paint.typeface = if (LABEL_STYLE.isMedium) ui.medium else ui.regular
            textWidth = paint.measureText(label, 0, label.length)
            measuredScale = ui.textScale
            ellipsizedFor = -1f
        }

        // Со стороны галочки отступ вдвое меньше: сама галочка уже отодвигает
        // подпись от края, и полные 16dp сделали бы чип рыхлым с этого края.
        leadingPaddingPx = if (checked) ui.dp(LEADING_PADDING_DP) else paddingPx
        val leading = if (checked) checkSizePx + checkGapPx else 0f
        intrinsicWidth = leadingPaddingPx + leading + textWidth + paddingPx

        val size = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, ceil(intrinsicWidth).toInt())
            else -> ceil(intrinsicWidth).toInt()
        }

        // Многоточие ставится здесь, а не в кадре: TextUtils.ellipsize
        // выделяет строку, а в draw аллокациям не место. Галочка своё место
        // не уступает — она про состояние, и пропасть ей нельзя.
        val available = maxOf(0f, width - leadingPaddingPx - leading - paddingPx)
        if (ellipsizedFor != available) {
            display = TextUtils.ellipsize(label, paint, available, TextUtils.TruncateAt.END)
            displayWidth = paint.measureText(display, 0, display.length)
            ellipsizedFor = available
        }

        setMeasured(width, ceil(heightPx).toInt())
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        // Ширину и место чипу задаёт контейнер: чип занимает всё, что выдали.
        val y = t + (height - heightPx) / 2f
        bounds.set(l.toFloat(), y, r.toFloat(), y + heightPx)

        // Галочка стоит со стороны начала вёрстки и отодвигает подпись от
        // края — в RTL это правый край, и подпись уходит от него влево.
        if (rtl) {
            var edge = bounds.right - leadingPaddingPx
            if (checked) {
                val top = bounds.centerY() - checkSizePx / 2f
                checkBox.set(edge - checkSizePx, top, edge, top + checkSizePx)
                buildCheck()
                edge -= checkSizePx + checkGapPx
            }
            textLeft = edge - displayWidth
            return
        }
        textLeft = bounds.left + leadingPaddingPx
        if (checked) {
            val top = bounds.centerY() - checkSizePx / 2f
            checkBox.set(textLeft, top, textLeft + checkSizePx, top + checkSizePx)
            buildCheck()
            textLeft += checkSizePx + checkGapPx
        }
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.SMALL, bounds.height(), ui.density)
        val content = if (checked) ui[Role.ON_SECONDARY_CONTAINER] else ui[Role.ON_SURFACE_VARIANT]

        if (checked) {
            // Выбранный чип заливается и обводку теряет: контур поверх
            // заливки в M3 означает совсем другое состояние — ошибку.
            canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.SECONDARY_CONTAINER))
        } else {
            // Обводка идёт по осевой линии, поэтому внешний край остаётся на
            // месте только после поджатия на половину толщины.
            strokeRect.set(bounds)
            strokeRect.inset(strokePx / 2f, strokePx / 2f)
            val strokeCorner = (corner - strokePx / 2f).coerceAtLeast(0f)
            canvas.drawRoundRect(
                strokeRect, strokeCorner, strokeCorner,
                ui.stroke(ui[Role.OUTLINE], strokePx),
            )
        }

        // Клавиатурный фокус — подложка по всей форме чипа, поверх заливки или
        // внутри обводки, но под волной: нажатый и одновременно сфокусированный
        // чип в M3 показывает оба слоя, и нажатие должно оставаться сверху.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, content, StateLayer.FOCUS, ui.paint)
        }

        if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
            ui.requestFrame()
        }

        if (checked) {
            checkPaint.color = content
            canvas.drawPath(check, checkPaint)
        }

        paint.color = content
        // ascent/descent отдают те же числа, а fontMetrics выделяет объект
        // на каждый кадр — правило то же, что в NavigationBar и Tabs.
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(display, 0, display.length, textLeft, baseline, paint)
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
                checked = !checked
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

    // ------------------------------------------------------------ доступность

    override val accessibilityLabel: CharSequence get() = label

    /**
     * Чип — это переключатель с подписью, поэтому и класс берётся от флажка:
     * TalkBack сам добавит «отмечено» и предложит переключить.
     */
    override val accessibilityClassName: String get() = ClassNames.CHECKBOX

    override val isAccessibilityClickable: Boolean get() = true

    override val isAccessibilityCheckable: Boolean get() = true

    override val isAccessibilityChecked: Boolean get() = checked

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        host = ui
        checked = !checked
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /** Галочка задана долями стороны квадрата — так она не зависит от плотности. */
    private fun buildCheck() {
        val size = checkBox.width()
        check.reset()
        check.moveTo(checkBox.left + size * CHECK_X1, checkBox.top + size * CHECK_Y1)
        check.lineTo(checkBox.left + size * CHECK_X2, checkBox.top + size * CHECK_Y2)
        check.lineTo(checkBox.left + size * CHECK_X3, checkBox.top + size * CHECK_Y3)
    }

    private companion object {
        val LABEL_STYLE = TextStyle.LABEL_LARGE

        const val HEIGHT_DP = 32f
        const val PADDING_DP = 16f
        const val LEADING_PADDING_DP = 8f
        const val CHECK_DP = 18f
        const val CHECK_GAP_DP = 8f
        const val CHECK_STROKE_DP = 2f
        const val STROKE_DP = 1f

        const val CHECK_X1 = 0.22f
        const val CHECK_Y1 = 0.52f
        const val CHECK_X2 = 0.42f
        const val CHECK_Y2 = 0.72f
        const val CHECK_X3 = 0.78f
        const val CHECK_Y3 = 0.32f
    }
}
