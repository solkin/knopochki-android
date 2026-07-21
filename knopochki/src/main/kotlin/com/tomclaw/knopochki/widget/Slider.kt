package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ползунок M3.
 *
 * Положение ручки не хранится: пиксели считаются из значения на каждом
 * кадре. Обратный порядок — хранить пиксели и выводить из них значение —
 * означал бы, что смена диапазона или ширины узла молча меняет само
 * значение, а такую ошибку ловят уже по жалобам.
 *
 * Высота узла (48dp) к дорожке (4dp) отношения не имеет: это область
 * касания. Попасть пальцем в четыре точки высотой невозможно.
 *
 * В RTL дорожка зеркальна: минимум диапазона справа, максимум слева.
 */
class Slider(
    value: Float = 0f,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    var onValueChange: ((Float) -> Unit)? = null,
) : Node() {

    private val bounds = RectF()
    private val track = RectF()

    /**
     * Контекст, замеченный на последнем measure.
     *
     * Сеттер обязан сам попросить перерисовку, но UiContext узлу никто не
     * передаёт, а тащить его аргументом в каждый сеттер — значит отказаться
     * от обычного присваивания. Поэтому запоминаем: measure всегда проходит
     * раньше, чем кто-то успевает что-то поменять.
     */
    private var host: UiContext? = null

    /** Идёт ли касание, и переросло ли оно в перетаскивание. */
    private var touching = false
    private var pressed = false

    private var downX = 0f
    private var touchSlop = 0

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var thumbRadiusPx = 0f
    private var trackHalfPx = 0f
    private var haloRadiusPx = 0f

    /**
     * Подпись для TalkBack. Собственного текста у ползунка нет, а узел без
     * подписи для сервисов доступности не существует вовсе — назвать его
     * обязан хозяин.
     */
    override var accessibilityLabel: CharSequence? = null

    /**
     * Границы, разложенные в примитивы.
     *
     * `ClosedFloatingPointRange` обобщённый, и чтение `start` возвращает
     * боксированный Float — то есть аллокацию на каждое обращение. В draw
     * их несколько на кадр, поэтому границы держим отдельно.
     */
    private var rangeStart = valueRange.start
    private var rangeEnd = valueRange.endInclusive

    var valueRange: ClosedFloatingPointRange<Float> = valueRange
        set(range) {
            if (field == range) return
            field = range
            rangeStart = range.start
            rangeEnd = range.endInclusive
            resnap()
        }

    /**
     * Число промежуточных делений, как в Compose: 0 — непрерывно,
     * 9 — одиннадцать положений вместе с краями.
     */
    var steps: Int = steps.coerceAtLeast(0)
        set(count) {
            val next = count.coerceAtLeast(0)
            if (field == next) return
            field = next
            resnap()
        }

    var value: Float = snap(value)
        set(next) {
            val snapped = snap(next)
            if (field == snapped) return
            field = snapped
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        thumbRadiusPx = ui.dp(THUMB_DIAMETER_DP) / 2f
        trackHalfPx = ui.dp(TRACK_HEIGHT_DP) / 2f
        haloRadiusPx = ui.dp(HALO_DIAMETER_DP) / 2f

        val size = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, ui.dp(INTRINSIC_WIDTH_DP).toInt())
            else -> ui.dp(INTRINSIC_WIDTH_DP).toInt()
        }
        setMeasured(width, ui.dp(HEIGHT_DP).toInt())
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        // Ход ручки укорочен на её радиус с каждой стороны: центр круга,
        // доезжающий до самой кромки, наполовину вылезал бы за узел.
        val span = (bounds.width() - thumbRadiusPx * 2f).coerceAtLeast(0f)
        val trackLeft = bounds.left + thumbRadiusPx
        // Минимум диапазона лежит со стороны начала вёрстки: в RTL ручка
        // отсчитывается от правого края и уезжает влево с ростом значения.
        val thumbX = if (rtl) {
            trackLeft + span * (1f - fraction)
        } else {
            trackLeft + span * fraction
        }
        val centerY = bounds.centerY()
        val corner = Shape.resolve(Shape.FULL, trackHalfPx * 2f, ui.density)

        track.set(trackLeft, centerY - trackHalfPx, trackLeft + span, centerY + trackHalfPx)
        canvas.drawRoundRect(track, corner, corner, ui.fillRole(Role.SURFACE_CONTAINER_HIGHEST))

        // Заполнена часть между минимумом и ручкой — в RTL это правая половина.
        if (rtl) track.left = thumbX else track.right = thumbX
        canvas.drawRoundRect(track, corner, corner, ui.fillRole(Role.PRIMARY))

        val thumbColor = ui[Role.PRIMARY]

        // Цель клавиатурного фокуса — ручка, а не вся полоса касания в 48dp:
        // нимб круглый, едет вместе с ручкой и по размеру совпадает с тем, что
        // показывается при нажатии. Так поступает и сама платформа: у `SeekBar`
        // под фокусом подсвечивается ручка, а не дорожка целиком — прямоугольник
        // во всю ширину сообщал бы, что выбрана полоса, а выбрано положение.
        //
        // Слой лежит под нажатием: сфокусированная ручка под пальцем в M3
        // показывает оба состояния сразу, и нажатие обязано быть верхним.
        if (isFocused) {
            canvas.drawCircle(
                thumbX, centerY, haloRadiusPx,
                ui.fill(ColorMath.withAlpha(thumbColor, StateLayer.FOCUS)),
            )
        }
        if (pressed) {
            canvas.drawCircle(
                thumbX, centerY, haloRadiusPx,
                ui.fill(ColorMath.withAlpha(thumbColor, StateLayer.PRESSED)),
            )
        }
        canvas.drawCircle(thumbX, centerY, thumbRadiusPx, ui.fill(thumbColor))
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
                if (touchSlop == 0) {
                    touchSlop = ViewConfiguration.get(ui.context).scaledTouchSlop
                }
                // Нажатие только запоминаем. Забрать жест сразу — значит
                // отнять у прокрутки всю полосу ползунка в 48dp высотой:
                // палец, пошедший по ней вверх, не листал бы экран. Так же
                // поступает `AbsSeekBar`: внутри прокрутки он на ACTION_DOWN
                // лишь запоминает X и ждёт, поедет ли палец вдоль дорожки.
                touching = true
                downX = event.x
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!touching) return false
                if (!pressed) {
                    // Уже кто-то ведёт жест (прокрутка забрала его раньше по
                    // своей оси) — ползунок молчит и ждёт ACTION_CANCEL.
                    if (ui.gestureOwner != null) return true
                    // Слушаем свою ось: жест наш, если палец пошёл вдоль
                    // дорожки. Ушёл поперёк — прокрутка успеет забрать его
                    // первой и пришлёт нам ACTION_CANCEL.
                    if (abs(event.x - downX) <= touchSlop) return true
                    pressed = true
                    ui.gestureOwner = this
                }
                // Съехавший по вертикали палец жест не отменяет: иначе
                // значение «залипало» бы на середине перетаскивания — ровно
                // там, где рука естественно уходит вниз.
                applyTouch(event.x)
                ui.invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!touching) return false
                // Касание, не доросшее до перетаскивания, — это тап по
                // дорожке, и он переставляет ручку на место касания.
                applyTouch(event.x)
                endTouch(ui)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                // Жест отняли — значение не трогаем.
                if (!touching) return false
                endTouch(ui)
                return true
            }
        }
        return false
    }

    private fun endTouch(ui: UiContext) {
        touching = false
        pressed = false
        if (ui.gestureOwner === this) ui.gestureOwner = null
        ui.invalidate()
    }

    // ------------------------------------------------------------ доступность

    override val accessibilityClassName: String get() = ClassNames.SEEK_BAR

    /**
     * Ползунок не нажимают — его двигают. Пустое «нажатие», которое ничего
     * не меняет, хуже отсутствия действия: TalkBack предложит его вслух.
     */
    override val isAccessibilityClickable: Boolean get() = false

    /** Зато он шагает — и стрелками, и жестами прокрутки в TalkBack. */
    override val isSteppable: Boolean get() = true

    /**
     * Фокус ползунку нужен, хоть он и не нажимается: иначе клавиатурой до
     * него не добраться, и нарисованный нимб фокуса некому зажечь.
     */
    override val isFocusable: Boolean get() = isAccessibilityEnabled

    /**
     * Стрелки влево-вправо двигают значение, как у платформенного `SeekBar`.
     * На краю диапазона возвращаем false — фокус уходит к соседу, иначе он
     * залипал бы на упёршемся ползунке.
     */
    override fun onDirectionalKey(dx: Int, dy: Int, ui: UiContext): Boolean {
        if (dx == 0) return false
        // В RTL дорожка зеркальна, и стрелка вправо должна уменьшать.
        val direction = if (rtl) -dx else dx
        val next = snap(value + stepAmount() * direction)
        if (next == value) return false
        value = next
        onValueChange?.invoke(next)
        return true
    }

    /**
     * Шаг: деление, если они заданы, иначе двадцатая часть диапазона —
     * то же правило, что у `SeekBar.setKeyProgressIncrement` по умолчанию.
     */
    private fun stepAmount(): Float {
        val span = rangeEnd - rangeStart
        if (span <= 0f) return 0f
        return if (steps > 0) span / (steps + 1) else span / DEFAULT_STEPS
    }

    override val accessibilityStateDescription: CharSequence
        get() = Strings.current.sliderValue(spoken(value), spoken(rangeEnd))

    // ------------------------------------------------------------ внутреннее

    /** Доля хода, 0..1. */
    private val fraction: Float
        get() = if (rangeEnd <= rangeStart) {
            0f
        } else {
            ((value - rangeStart) / (rangeEnd - rangeStart)).coerceIn(0f, 1f)
        }

    /** Приводит сырое значение к диапазону и делениям. */
    private fun snap(raw: Float): Float {
        if (rangeEnd <= rangeStart) return rangeStart
        val clamped = raw.coerceIn(rangeStart, rangeEnd)
        if (steps <= 0) return clamped
        val intervals = steps + 1
        val position = (clamped - rangeStart) / (rangeEnd - rangeStart) * intervals
        return rangeStart + position.roundToInt() / intervals.toFloat() * (rangeEnd - rangeStart)
    }

    /** Значение под пальцем — обратное преобразование к [fraction]. */
    private fun valueAt(x: Float): Float {
        val span = bounds.width() - thumbRadiusPx * 2f
        if (span <= 0f) return rangeStart
        val offset = ((x - bounds.left - thumbRadiusPx) / span).coerceIn(0f, 1f)
        // Ход отсчитывается от минимума, а он в RTL стоит у правого края.
        val t = if (rtl) 1f - offset else offset
        return rangeStart + t * (rangeEnd - rangeStart)
    }

    /** Колбэк зовём только отсюда: программная установка значения — не ввод. */
    private fun applyTouch(x: Float) {
        val next = snap(valueAt(x))
        if (next == value) return
        value = next
        onValueChange?.invoke(next)
    }

    private fun resnap() {
        val snapped = snap(value)
        if (snapped != value) value = snapped
        host?.invalidate()
    }

    /**
     * Число для озвучки. Дробную часть показываем, только если она есть:
     * «12 из 100» вместо «12.0 из 100.0» — ноль после запятой TalkBack
     * читает вслух и делает это дважды на каждое движение.
     */
    private fun spoken(v: Float): String {
        val whole = v.roundToInt()
        if (abs(v - whole) < WHOLE_EPSILON) return whole.toString()
        return ((v * 10f).roundToInt() / 10f).toString()
    }

    private companion object {
        /** Двадцатая часть диапазона — как у SeekBar по умолчанию. */
        const val DEFAULT_STEPS = 20f

        const val HEIGHT_DP = 48f
        const val TRACK_HEIGHT_DP = 4f
        const val THUMB_DIAMETER_DP = 20f
        const val HALO_DIAMETER_DP = 40f

        /** Ширины по умолчанию у ползунка нет — это на случай UNSPECIFIED. */
        const val INTRINSIC_WIDTH_DP = 240f

        const val WHOLE_EPSILON = 0.05f
    }
}
