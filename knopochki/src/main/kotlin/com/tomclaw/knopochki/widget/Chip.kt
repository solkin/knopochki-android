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
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Семейство чипа M3 и его отступы вокруг подписи.
 *
 * Семейств четыре, и различаются они почти только этими числами — потому
 * они и лежат прямо здесь, а не расползаются условиями по коду. Числа сняты
 * не со спецификации, а со стилей Material Components (`Widget.Material3.Chip.*`)
 * и сверены по снимкам настоящих виджетов: спецификация даёт круглые 16dp с
 * обеих сторон, а библиотека раскладывает их несимметрично и местами уходит
 * в минус.
 *
 * [iconEndPaddingDp] отрицательный не по ошибке: у фильтра и подсказки
 * галочка и ведущая иконка стоят к подписи на 2dp ближе, чем сумма отступов,
 * — так в оригинале. Итоговый зазор считается сложением, поэтому минус
 * здесь честнее подобранной «правильной» константы.
 */
enum class ChipStyle(
    val startPaddingDp: Float,
    val textStartPaddingDp: Float,
    val iconSizeDp: Float,
    val iconEndPaddingDp: Float,
    val textEndPaddingDp: Float,
    val endPaddingDp: Float,
) {

    /** Действие рядом с содержимым: «поделиться», «в избранное». Не отмечается. */
    ASSIST(8f, 8f, 18f, 0f, 8f, 8f),

    /** Отбор в списке. Отмечается, и на месте ведущей иконки встаёт галочка. */
    FILTER(8f, 8f, 18f, -2f, 6f, 10f),

    /**
     * Введённое пользователем: адресат письма, добавленный тег.
     *
     * Отступы по краям вдвое меньше — 4dp: с одной стороны стоит аватар
     * 24dp, с другой крестик, и полные 8dp сделали бы чип рыхлым.
     */
    INPUT(4f, 8f, 24f, 0f, 8f, 4f),

    /** Подсказка ввода. Геометрия фильтра, но галочки не бывает. */
    SUGGESTION(8f, 8f, 18f, -2f, 6f, 10f);

    /** Отмечается ли чип нажатием. У действия и подсказки состояния нет. */
    val isCheckable: Boolean get() = this == FILTER || this == INPUT
}

/**
 * Чип M3 — все четыре семейства.
 *
 * Отличаются они тремя вещами: отступами (см. [ChipStyle]), наличием
 * состояния и составом слотов. Отбор и введённое отмечаются, действие и
 * подсказка — нажимаются. У введённого есть крестик, у остальных нет.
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
 *
 * Порядок параметров подобран так, чтобы `Chip("Тег") { ... }` по-прежнему
 * означало подписку на смену состояния: обработчик остаётся последним.
 */
class Chip(
    label: CharSequence,
    checked: Boolean = false,
    val style: ChipStyle = ChipStyle.FILTER,
    icon: Glyph? = null,
    var onClick: (() -> Unit)? = null,
    var onClose: (() -> Unit)? = null,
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
        closePressed = false
    }

    private val bounds = RectF()
    private val strokeRect = RectF()
    private val checkBox = RectF()
    private val check = Path()

    /** Область крестика — и цель для пальца, и место, где он рисуется. */
    private val closeBounds = RectF()

    private var heightPx = 0f
    private var strokePx = 0f
    private var checkSizePx = 0f
    private var leadingPaddingPx = 0f
    private var trailingPaddingPx = 0f
    private var closeSizePx = 0f
    private var closeSlotPx = 0f

    private var textWidth = 0f
    private var textLeft = 0f
    private var intrinsicWidth = 0f
    private var measuredScale = 0f
    private var pressed = false

    /** Нажат именно крестик: волна и вызов достанутся ему, а не чипу. */
    private var closePressed = false

    /** Контур ведущей иконки, добытый на разметке — в кадре кэшу не место. */
    private var iconPath: Path? = null

    /** Контур крестика — по той же причине. */
    private var closePath: Path? = null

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
     * Ведущая иконка или аватар. У отмечаемого чипа её место занимает
     * галочка, пока он отмечен, — иконка возвращается со снятием отметки.
     */
    var icon: Glyph? = icon
        set(value) {
            if (field === value) return
            field = value
            host?.requestLayout()
            host?.invalidate()
        }

    /**
     * Показывать ли крестик. Только у введённого: у остальных семейств
     * закрывать нечего, а лишний слот съел бы место у подписи.
     */
    var closable: Boolean = style == ChipStyle.INPUT
        set(value) {
            if (field == value) return
            field = value
            host?.requestLayout()
            host?.invalidate()
        }

    /**
     * Смена состояния из любого источника — палец, сервис доступности или
     * присваивание из кода — сообщается через [onCheckedChange]. Обратная
     * запись в это же свойство петли не создаёт: одинаковое значение
     * отсекается сразу.
     *
     * У неотмечаемых семейств состояния нет вовсе, и запись игнорируется:
     * подсказка, притворившаяся отмеченной, — это чип, который выглядит
     * фильтром и ничего не фильтрует.
     */
    var checked: Boolean = checked
        set(value) {
            if (!style.isCheckable || field == value) return
            field = value
            onCheckedChange?.invoke(value)
            // Галочка меняет ширину чипа, поэтому здесь нужна не
            // перерисовка, а полный проход разметки.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /** Что стоит в ведущем слоте: галочка у отмеченного, иначе иконка. */
    private val showsCheck: Boolean get() = checked && style.isCheckable

    private val leadingGlyph: Glyph? get() = if (showsCheck) null else icon

    private val hasLeading: Boolean get() = showsCheck || icon != null

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        heightPx = ui.dp(HEIGHT_DP)
        strokePx = ui.dp(STROKE_DP)
        checkPaint.strokeWidth = ui.dp(CHECK_STROKE_DP)

        // Сверяемся с масштабом текста, а не с плотностью экрана: системная
        // настройка размера шрифта меняет `sp`, не трогая `density`, и по
        // плотности такая правка прошла бы мимо кэша.
        if (measuredScale != ui.textScale) {
            LABEL_STYLE.applyTo(paint, ui)
            textWidth = paint.measureText(label, 0, label.length)
            measuredScale = ui.textScale
            ellipsizedFor = -1f
        }

        // Ведущий слот: галочка ровно 18dp, аватар и иконка — по семейству.
        checkSizePx = ui.dp(if (showsCheck) CHECK_DP else style.iconSizeDp)
        val leading = if (hasLeading) {
            checkSizePx + ui.dp(style.iconEndPaddingDp)
        } else {
            0f
        }
        leadingPaddingPx = ui.dp(style.startPaddingDp + style.textStartPaddingDp) + leading

        // Замыкающий слот: крестик со своими отступами по обе стороны.
        closeSizePx = if (closable) ui.dp(CLOSE_DP) else 0f
        closeSlotPx = if (closable) {
            ui.dp(CLOSE_START_DP) + closeSizePx + ui.dp(CLOSE_END_DP)
        } else {
            0f
        }
        trailingPaddingPx = ui.dp(style.textEndPaddingDp + style.endPaddingDp) + closeSlotPx

        intrinsicWidth = leadingPaddingPx + textWidth + trailingPaddingPx

        val size = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, ceil(intrinsicWidth).toInt())
            else -> ceil(intrinsicWidth).toInt()
        }

        // Многоточие ставится здесь, а не в кадре: TextUtils.ellipsize
        // выделяет строку, а в draw аллокациям не место. Слоты своего места
        // не уступают — они про состояние и про действие, и пропасть им нельзя.
        val available = maxOf(0f, width - leadingPaddingPx - trailingPaddingPx)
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

        iconPath = leadingGlyph?.let { GlyphCache.path(it, checkSizePx) }
        closePath = if (closable) GlyphCache.path(Icons.CLOSE, closeSizePx) else null

        // Ведущий слот стоит со стороны начала вёрстки и отодвигает подпись
        // от края — в RTL это правый край, и подпись уходит от него влево.
        if (rtl) {
            layoutRtl()
            return
        }
        var edge = bounds.left + ui(style.startPaddingDp)
        if (hasLeading) {
            val top = bounds.centerY() - checkSizePx / 2f
            checkBox.set(edge, top, edge + checkSizePx, top + checkSizePx)
            if (showsCheck) buildCheck()
        }
        textLeft = bounds.left + leadingPaddingPx
        if (closable) {
            val right = bounds.right - ui(style.endPaddingDp) - ui(CLOSE_END_DP)
            val top = bounds.centerY() - closeSizePx / 2f
            closeBounds.set(right - closeSizePx, top, right, top + closeSizePx)
        }
    }

    /** Зеркальная раскладка: ведущий слот справа, крестик слева. */
    private fun layoutRtl() {
        val edge = bounds.right - ui(style.startPaddingDp)
        if (hasLeading) {
            val top = bounds.centerY() - checkSizePx / 2f
            checkBox.set(edge - checkSizePx, top, edge, top + checkSizePx)
            if (showsCheck) buildCheck()
        }
        textLeft = bounds.right - leadingPaddingPx - displayWidth
        if (closable) {
            val left = bounds.left + ui(style.endPaddingDp) + ui(CLOSE_END_DP)
            val top = bounds.centerY() - closeSizePx / 2f
            closeBounds.set(left, top, left + closeSizePx, top + closeSizePx)
        }
    }

    /** Плотность нужна и в разметке, а контекст туда не передают. */
    private fun ui(dp: Float): Float = (host?.density ?: 1f) * dp

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.SMALL, bounds.height(), ui.density)
        val content = contentColor(ui)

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

        if (showsCheck) {
            checkPaint.color = content
            canvas.drawPath(check, checkPaint)
        } else {
            iconPath?.let { path ->
                GlyphCache.draw(canvas, path, checkBox.left, checkBox.top, iconColor(ui), ui.paint)
            }
        }

        paint.color = content
        // ascent/descent отдают те же числа, а fontMetrics выделяет объект
        // на каждый кадр — правило то же, что в NavigationBar и Tabs.
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(display, 0, display.length, textLeft, baseline, paint)

        closePath?.let { path ->
            GlyphCache.draw(canvas, path, closeBounds.left, closeBounds.top, content, ui.paint)
        }
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
                // Крестик забирает нажатие себе целиком: он про «убрать этот
                // чип», а чип под ним — про «выбрать». Промахнуться между
                // двумя смыслами на одном касании нельзя.
                closePressed = closable && closeTouchArea(event.x, event.y)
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
                    closePressed = false
                }
                return pressed
            }
            MotionEvent.ACTION_UP -> {
                if (!pressed) return false
                pressed = false
                ripple.release()
                ui.requestFrame()
                if (closePressed) {
                    closePressed = false
                    onClose?.invoke()
                } else if (style.isCheckable) {
                    checked = !checked
                } else {
                    onClick?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                ripple.cancel()
                ui.requestFrame()
                pressed = false
                closePressed = false
                return false
            }
        }
        return false
    }

    /**
     * Зона крестика для пальца — шире нарисованных 18dp.
     *
     * Иконка мелкая, а промах по ней означает не «ничего не произошло», а
     * переключение чипа: соседний смысл лежит вплотную. Поэтому область
     * растягивается на всю высоту чипа и на отступы по бокам от иконки.
     */
    private fun closeTouchArea(x: Float, y: Float): Boolean {
        if (!bounds.contains(x, y)) return false
        val slack = ui(CLOSE_END_DP)
        return x >= closeBounds.left - slack && x <= closeBounds.right + slack
    }

    // ------------------------------------------------------------ доступность

    override val accessibilityLabel: CharSequence get() = label

    /**
     * Отмечаемый чип — это переключатель с подписью, поэтому и класс берётся
     * от флажка: TalkBack сам добавит «отмечено» и предложит переключить.
     * Действие и подсказка — обычные кнопки, и «не отмечено» у них означало
     * бы состояние, которого нет.
     */
    override val accessibilityClassName: String
        get() = if (style.isCheckable) ClassNames.CHECKBOX else ClassNames.BUTTON

    override val isAccessibilityClickable: Boolean get() = true

    override val isAccessibilityCheckable: Boolean get() = style.isCheckable

    override val isAccessibilityChecked: Boolean get() = checked

    /**
     * О крестике сервисам доступности сообщается словами, а не отдельным
     * узлом. Отдельный узел на 18dp — это цель, в которую не попасть жестом
     * исследования; строка же читается сразу после подписи и объясняет, что
     * у чипа есть второе действие.
     */
    override val accessibilityStateDescription: CharSequence?
        get() = if (closable) Strings.current.chipRemovable else null

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        host = ui
        if (style.isCheckable) {
            checked = !checked
        } else {
            onClick?.invoke()
        }
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /**
     * Цвет подписи.
     *
     * У чипа-действия он другой, и это не произвол: действие читается как
     * самостоятельная кнопка рядом с содержимым, поэтому подпись у него в
     * полновесном `onSurface`, а у остальных семейств — приглушённее.
     * Так же разведены и стили Material: `m3_chip_assist_text_color`
     * против общего `m3_chip_text_color`.
     */
    private fun contentColor(ui: UiContext): Int = when {
        checked -> ui[Role.ON_SECONDARY_CONTAINER]
        style == ChipStyle.ASSIST -> ui[Role.ON_SURFACE]
        else -> ui[Role.ON_SURFACE_VARIANT]
    }

    /**
     * Цвет ведущей иконки.
     *
     * У действия она акцентная — единственное цветное пятно на чипе, по
     * которому он и отличается от подсказки, совпадающей с ним по форме.
     * У остальных иконка идёт в цвет подписи.
     */
    private fun iconColor(ui: UiContext): Int = when {
        checked -> ui[Role.ON_SECONDARY_CONTAINER]
        style == ChipStyle.ASSIST -> ui[Role.PRIMARY]
        else -> ui[Role.ON_SURFACE_VARIANT]
    }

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
        const val CHECK_DP = 18f
        const val CHECK_STROKE_DP = 2f
        const val STROKE_DP = 1f

        /** Крестик у введённого чипа: `closeIconSize` и его отступы. */
        const val CLOSE_DP = 18f
        const val CLOSE_START_DP = 0f
        const val CLOSE_END_DP = 4f

        const val CHECK_X1 = 0.22f
        const val CHECK_Y1 = 0.52f
        const val CHECK_X2 = 0.42f
        const val CHECK_Y2 = 0.72f
        const val CHECK_X3 = 0.78f
        const val CHECK_Y3 = 0.32f
    }
}
