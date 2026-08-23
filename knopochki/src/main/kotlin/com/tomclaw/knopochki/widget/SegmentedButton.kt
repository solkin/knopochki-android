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
import kotlin.math.roundToInt

/**
 * Сегментированная кнопка M3: два-пять взаимоисключающих вариантов в ряд.
 *
 * Отдельного виджета у Material Components нет — там это группа
 * переключения из outlined-кнопок, — но компонент в спецификации свой, со
 * своими правилами, и собирать его каждый раз из кнопок означало бы
 * повторять эти правила в каждом приложении.
 *
 * **Почему это не вкладки.** [Tabs] переключают содержимое экрана и живут
 * под шапкой; сегменты выбирают значение и стоят внутри содержимого — как
 * переключатель единиц или диапазона дат. Отсюда и разный вид: у вкладок
 * подчёркивание, у сегментов замкнутая обводка.
 *
 * **Общая обводка, а не рамка у каждого.** Соседние сегменты делят
 * вертикальную черту: рисовать каждому свою значило бы двойную линию на
 * стыке — вдвое толще остальных и заметно темнее. Скруглены только крайние
 * углы всей группы, внутренние стыки прямые.
 *
 * Ширина делится поровну между сегментами и раздаётся целыми пикселями:
 * дробная доля накапливалась бы к правому краю, и последний стык уезжал бы
 * на пиксель от остальных.
 *
 * Галочка у выбранного сегмента — не украшение, а требование
 * спецификации: выбор обязан читаться не только цветом. По той же причине
 * она есть и у [Chip]. Отключается через [showsCheck] — например когда
 * сегменты узкие и подпись важнее.
 */
class SegmentedButton(
    /**
     * Можно ли выбрать несколько сегментов сразу.
     *
     * Одиночный выбор — про значение («день / неделя / месяц»),
     * множественный — про набор признаков. Смешивать их в одном ряду
     * нельзя: пользователь читает форму, а не документацию.
     */
    private val multiSelect: Boolean = false,
    var onSelectionChange: ((Int, Boolean) -> Unit)? = null,
) : Node() {

    private class Segment(val label: CharSequence) {
        var checked = false
        val ripple = Ripple()

        /**
         * Досталось ли галочке место на этом замере.
         *
         * Не то же самое, что [checked]: отмеченный сегмент может оказаться
         * слишком узким, и тогда галочку приходится снять — см. [measure].
         */
        var showsCheckNow = false

        /** Подпись, уже подрезанная под сегмент, и её ширина. */
        var display: CharSequence = label
        var displayWidth = 0f
        var textLeft = 0f

        /** Границы сегмента: и цель для пальца, и область волны. */
        val bounds = RectF()
        var pressed = false
    }

    private val segments = ArrayList<Segment>()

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

    private val bounds = RectF()
    private val strokeRect = RectF()
    private val checkBox = RectF()
    private val check = Path()

    /** Контур заливки выбранного сегмента: у крайних скруглены внешние углы. */
    private val fillPath = Path()
    private val fillRadii = FloatArray(8)

    private var heightPx = 0f
    private var strokePx = 0f
    private var checkSizePx = 0f
    private var checkGapPx = 0f
    private var paddingPx = 0f
    private var segmentWidthPx = 0f
    private var measuredScale = 0f

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var touchTarget: Segment? = null

    /**
     * Показывать ли галочку у выбранного сегмента. По спецификации — да:
     * выбор должен читаться и без разбора цвета.
     */
    var showsCheck: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            // Галочка отодвигает подпись, поэтому нужен перемер, а не кадр.
            host?.requestLayout()
            host?.invalidate()
        }

    /** Добавляет сегмент. Порядок задаётся вызовами и потом не меняется. */
    fun segment(label: CharSequence, checked: Boolean = false): SegmentedButton {
        val segment = Segment(label)
        segments.add(segment)
        if (checked) setChecked(segments.size - 1, true)
        measuredScale = 0f
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    /** Индексы выбранных сегментов — в порядке добавления. */
    val checkedIndices: List<Int>
        get() = segments.indices.filter { segments[it].checked }

    /**
     * Индекс единственного выбранного или -1.
     *
     * Для множественного выбора смысла не имеет и отдаёт первый выбранный:
     * спрашивать «какой один» у набора неправильно, и вернуть здесь что-то
     * осмысленное невозможно.
     */
    var checkedIndex: Int
        get() = segments.indexOfFirst { it.checked }
        set(value) {
            setChecked(value, true)
        }

    fun isChecked(index: Int): Boolean = segments.getOrNull(index)?.checked ?: false

    /**
     * Ставит или снимает отметку.
     *
     * При одиночном выборе отметка с прежнего снимается молча: колбэк
     * сообщает о том, что выбрал пользователь, а не о каждом следствии.
     * Снять единственную отметку в одиночном режиме нельзя — ряд без
     * выбора не значит ничего.
     */
    fun setChecked(index: Int, checked: Boolean) {
        val segment = segments.getOrNull(index) ?: return
        if (!multiSelect && !checked) return
        if (segment.checked == checked) return

        if (!multiSelect) {
            for (other in segments) other.checked = false
        }
        segment.checked = checked
        onSelectionChange?.invoke(index, checked)
        // Галочка меняет место подписи — нужен полный проход разметки.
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

        if (measuredScale != ui.textScale) {
            LABEL_STYLE.applyTo(paint, ui)
            measuredScale = ui.textScale
        }

        // Ряд занимает всю выданную ширину: сегменты делят экран между
        // собой, а не жмутся по содержимому. Узкий ряд из двух вариантов
        // читался бы как пара кнопок, а не как переключатель.
        val width = View.MeasureSpec.getSize(widthSpec)
        segmentWidthPx = if (segments.isEmpty()) 0f else width.toFloat() / segments.size

        val room = maxOf(0f, segmentWidthPx - paddingPx * 2f)
        val checkSlot = checkSizePx + checkGapPx
        for (segment in segments) {
            // Галочке место уступает подпись — но только пока подпись
            // помещается целиком. На пяти сегментах в ширину экрана галочка
            // съедает 26dp из шестидесяти, и «Mon» вырождается в пустое
            // многоточие: остаётся значок, по которому не прочесть, что
            // именно выбрано. Значок дублирует цвет, подпись — нет, поэтому
            // при нехватке места снимается он.
            val full = paint.measureText(segment.label, 0, segment.label.length)
            segment.showsCheckNow =
                segment.checked && showsCheck && full + checkSlot <= room
            val leading = if (segment.showsCheckNow) checkSlot else 0f
            val available = maxOf(0f, room - leading)
            segment.display =
                TextUtils.ellipsize(segment.label, paint, available, TextUtils.TruncateAt.END)
            segment.displayWidth = paint.measureText(segment.display, 0, segment.display.length)
        }

        setMeasured(width, heightPx.roundToInt())
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        val y = t + (height - heightPx) / 2f
        bounds.set(l.toFloat(), y, r.toFloat(), y + heightPx)

        for (index in segments.indices) {
            // Порядок сегментов логический, а не экранный: в RTL первый
            // встаёт у правого края, и зеркалит его ряд.
            val slot = if (rtl) segments.size - 1 - index else index
            // Границы считаются целыми пикселями от левого края, а не
            // прибавлением ширины: дробная доля иначе копилась бы, и
            // последний стык уехал бы от остальных.
            val left = bounds.left + (slot * segmentWidthPx).roundToInt()
            val right = bounds.left + ((slot + 1) * segmentWidthPx).roundToInt()
            val segment = segments[index]
            segment.bounds.set(left, bounds.top, right, bounds.bottom)

            val leading = if (segment.showsCheckNow) checkSizePx + checkGapPx else 0f
            // Содержимое сегмента центрируется целиком — вместе с галочкой.
            val content = leading + segment.displayWidth
            val start = segment.bounds.centerX() - content / 2f
            segment.textLeft = start + leading
        }
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        if (segments.isEmpty()) return
        val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)

        for (index in segments.indices) {
            drawSegment(canvas, ui, index, corner)
        }

        // Обводка поверх заливок — одним контуром на весь ряд, поджатым на
        // половину толщины: обводка идёт по осевой линии, и без поджатия
        // внешний край уехал бы за границы узла.
        strokeRect.set(bounds)
        strokeRect.inset(strokePx / 2f, strokePx / 2f)
        val strokeCorner = Shape.resolve(Shape.FULL, strokeRect.height(), ui.density)
        canvas.drawRoundRect(
            strokeRect, strokeCorner, strokeCorner,
            ui.stroke(ui[Role.OUTLINE], strokePx),
        )

        // Разделители — по стыкам, тем же цветом и той же толщиной, что
        // обводка. Рисуются после неё: на скруглённых концах линия должна
        // упираться в обводку, а не проходить под ней.
        val stroke = ui.stroke(ui[Role.OUTLINE], strokePx)
        for (index in 1 until segments.size) {
            val x = segments[if (rtl) segments.size - index else index].bounds.let {
                if (rtl) it.right else it.left
            }
            canvas.drawLine(x, bounds.top, x, bounds.bottom, stroke)
        }
    }

    private fun drawSegment(canvas: Canvas, ui: UiContext, index: Int, corner: Float) {
        val segment = segments[index]
        val content = if (segment.checked) {
            ui[Role.ON_SECONDARY_CONTAINER]
        } else {
            ui[Role.ON_SURFACE]
        }

        if (segment.checked) {
            canvas.drawPath(
                buildSegmentPath(segment, index, corner),
                ui.fillRole(Role.SECONDARY_CONTAINER),
            )
        }

        // Клавиатурный фокус — подложка по форме сегмента, под волной:
        // нажатый и одновременно сфокусированный сегмент показывает оба
        // слоя, и нажатие обязано читаться поверх.
        if (isFocused && segment.checked) {
            StateLayer.draw(
                canvas, segment.bounds, 0f, content, StateLayer.FOCUS, ui.paint,
            )
        }
        if (segment.ripple.draw(canvas, segment.bounds, 0f, content, ui.paint)) {
            ui.requestFrame()
        }

        val baseline = segment.bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        if (segment.showsCheckNow) {
            val top = segment.bounds.centerY() - checkSizePx / 2f
            checkBox.set(
                segment.textLeft - checkGapPx - checkSizePx, top,
                segment.textLeft - checkGapPx, top + checkSizePx,
            )
            buildCheck()
            checkPaint.color = content
            canvas.drawPath(check, checkPaint)
        }

        paint.color = content
        canvas.drawText(
            segment.display, 0, segment.display.length,
            segment.textLeft, baseline, paint,
        )
    }

    /**
     * Контур заливки одного сегмента.
     *
     * Скругление достаётся только внешним углам ряда: у первого — левым, у
     * последнего — правым, у середины его нет вовсе. Заливка со скруглением
     * по всем углам оставила бы белые серпы на стыках.
     */
    private fun buildSegmentPath(segment: Segment, index: Int, corner: Float): Path {
        val first = if (rtl) index == segments.size - 1 else index == 0
        val last = if (rtl) index == 0 else index == segments.size - 1
        val left = if (first) corner else 0f
        val right = if (last) corner else 0f
        fillRadii[0] = left
        fillRadii[1] = left
        fillRadii[2] = right
        fillRadii[3] = right
        fillRadii[4] = right
        fillRadii[5] = right
        fillRadii[6] = left
        fillRadii[7] = left
        fillPath.reset()
        fillPath.addRoundRect(segment.bounds, fillRadii, Path.Direction.CW)
        return fillPath
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val target = segments.firstOrNull { it.bounds.contains(event.x, event.y) }
                    ?: return false
                touchTarget = target
                target.ripple.press(event.x, event.y, target.bounds)
                target.pressed = true
                ui.requestFrame()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val target = touchTarget ?: return false
                if (target.pressed && !target.bounds.contains(event.x, event.y)) {
                    target.ripple.cancel()
                    target.pressed = false
                    ui.requestFrame()
                }
                return target.pressed
            }
            MotionEvent.ACTION_UP -> {
                val target = touchTarget ?: return false
                touchTarget = null
                if (!target.pressed) return false
                target.pressed = false
                target.ripple.release()
                ui.requestFrame()
                val index = segments.indexOf(target)
                setChecked(index, if (multiSelect) !target.checked else true)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                touchTarget?.let {
                    it.ripple.cancel()
                    it.pressed = false
                }
                touchTarget = null
                ui.requestFrame()
                return false
            }
        }
        return false
    }

    override fun onRecycled() {
        super.onRecycled()
        for (segment in segments) {
            segment.ripple.reset()
            segment.pressed = false
        }
        touchTarget = null
    }

    // ------------------------------------------------------------ доступность

    /**
     * Ряд озвучивается одним узлом, а не сегментом на каждый вариант.
     *
     * Пять безымянных кнопок подряд TalkBack прочитает как пять кнопок и
     * ни словом не свяжет их между собой — а весь смысл сегментов в том,
     * что это один выбор из нескольких. Поэтому подпись собирается целиком:
     * что выбрано и из чего.
     */
    override val accessibilityLabel: CharSequence
        get() = segments.joinToString(", ") { it.label }

    override val accessibilityClassName: String get() = ClassNames.BUTTON

    override val isAccessibilityClickable: Boolean get() = true

    override val accessibilityStateDescription: CharSequence?
        get() = segments.filter { it.checked }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(", ") { it.label }

    /**
     * Шаг вперёд и назад — стрелками с клавиатуры и жестами прокрутки в
     * TalkBack. Ряд не отдаёт фокус соседям по горизонтали: стрелки внутри
     * него двигают выбор, как у платформенного `RadioGroup`.
     */
    override val isSteppable: Boolean get() = !multiSelect

    override fun onDirectionalKey(dx: Int, dy: Int, ui: UiContext): Boolean {
        if (multiSelect || dx == 0 || segments.isEmpty()) return false
        host = ui
        val step = if (rtl) -dx else dx
        val current = checkedIndex.takeIf { it >= 0 } ?: 0
        val next = (current + step).coerceIn(0, segments.size - 1)
        if (next == current) return false
        setChecked(next, true)
        return true
    }

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        if (segments.isEmpty()) return false
        host = ui
        // Без указания места нажатия единственное осмысленное действие —
        // перейти к следующему варианту по кругу.
        val next = (checkedIndex + 1) % segments.size
        setChecked(next, true)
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

        /**
         * 40dp — та же высота, что у [Button]: сегменты собраны из
         * outlined-кнопок и в оригинале, и разойтись с ней им нельзя.
         */
        const val HEIGHT_DP = 40f
        const val PADDING_DP = 12f
        const val STROKE_DP = 1f
        const val CHECK_DP = 18f
        const val CHECK_GAP_DP = 8f
        const val CHECK_STROKE_DP = 2f

        const val CHECK_X1 = 0.22f
        const val CHECK_Y1 = 0.52f
        const val CHECK_X2 = 0.42f
        const val CHECK_Y2 = 0.72f
        const val CHECK_X3 = 0.78f
        const val CHECK_Y3 = 0.32f
    }
}
