package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Радиокнопка M3: кольцо 20dp с точкой внутри и подпись со стороны, обратной
 * началу вёрстки (в RTL кольцо справа, подпись слева).
 *
 * Взаимное исключение живёт не здесь, а в [RadioGroup]: узел, знающий про
 * соседей, пришлось бы связывать вручную каждый раз, а группа собирается один
 * раз при постройке дерева и дальше сама следит, чтобы отмеченная была одна.
 *
 * Выбор анимирован: точка вырастает из нуля, кольцо перекрашивается, а у
 * прежней кнопки точка в это же время схлопывается — группа снимает с неё
 * отметку тем же сеттером. Кадры ведутся вручную от
 * [AnimationUtils.currentAnimationTimeMillis], как в [Switch]:
 * `ValueAnimator` завёл бы второй источник кадров помимо [UiContext.requestFrame].
 */
class Radio(
    label: CharSequence,
    private val group: RadioGroup? = null,
    checked: Boolean = false,
    enabled: Boolean = true,
    var onCheckedChange: ((Boolean) -> Unit)? = null,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val ripple = Ripple()

    /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
    override fun onRecycled() {
        super.onRecycled()
        ripple.reset()
        pressed = false
        // Переключение тоже доигрывает: узел уже про другие данные, и
        // галочка проявлялась бы на строке, где её никто не ставил.
        animStart = 0L
    }


    private val stateBounds = RectF()

    private var layout: StaticLayout? = null
    private var builtWidth = -1
    /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var builtTextScale = 0f
    private var builtRtl = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var ringRadiusPx = 0f
    private var dotRadiusPx = 0f
    private var strokePx = 0f
    private var stateRadiusPx = 0f
    private var labelLeftPx = 0

    private var centerX = 0f
    private var centerY = 0f
    private var textLeft = 0f
    private var textTop = 0f

    private var pressed = false

    /** Момент начала перелёта и доля, с которой он стартовал. */
    private var animStart = 0L
    private var animFrom = 0f

    /**
     * Контекст с последнего измерения. Выбор меняют и без касания — из кода
     * приложения или через [RadioGroup], — а перерисовку и оповещение сервисов
     * доступности запросить всё равно надо; больше контекст взять неоткуда.
     */
    private var host: UiContext? = null

    /**
     * Смена состояния из любого источника — палец, сервис доступности, группа
     * или присваивание из кода — сообщается через [onCheckedChange]. Обратная
     * запись в это же свойство петли не создаёт: одинаковое значение отсекается
     * сразу.
     */
    var checked: Boolean = checked
        set(value) {
            if (field == value) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // Стартуем от фактического размера точки: снятая на середине
            // роста, она обязана схлопываться оттуда, где её застали.
            animFrom = progressAt(now)
            animStart = now
            field = value
            if (value) group?.notifyChecked(this)
            onCheckedChange?.invoke(value)
            host?.let {
                it.invalidate()
                it.notifyStateChanged(this)
            }
        }

    var enabled: Boolean = enabled
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                ripple.cancel()
                host?.requestFrame()
                pressed = false
            }
            host?.let {
                it.invalidate()
                it.notifyStateChanged(this)
            }
        }

    var label: CharSequence = label
        set(value) {
            if (field == value) return
            field = value
            layout = null
            host?.requestLayout()
        }

    init {
        // После инициализации свойств: группе нужно прочитать [checked].
        group?.register(this)
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        strokePx = ui.dp(STROKE_DP)
        // Кольцо задано внешним диаметром, а обводка ложится по осевой линии.
        ringRadiusPx = (ui.dp(CIRCLE_DP) - strokePx) / 2f
        dotRadiusPx = ui.dp(DOT_DP) / 2f
        stateRadiusPx = ui.dp(STATE_LAYER_RADIUS_DP)
        // Место под индикатор задаёт не кольцо, а круг состояния вокруг него:
        // иначе подпись налезала бы на него при нажатии.
        labelLeftPx = ceil(stateRadiusPx * 2f + ui.dp(GAP_DP)).toInt()

        configurePaint(ui)
        val desired = labelLeftPx + ceil(Layout.getDesiredWidth(label, paint)).toInt()
        val widthSize = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> widthSize
            View.MeasureSpec.AT_MOST -> minOf(widthSize, desired)
            else -> desired
        }
        ensureLayout(ui, maxOf(0, width - labelLeftPx))

        // Подпись в несколько строк перерастает область касания — тогда высоту
        // задаёт она, а не минимум в 48dp.
        val content = ceil(
            maxOf(
                ui.dp(MIN_HEIGHT_DP),
                (layout?.height ?: 0) + ui.dp(VERTICAL_PADDING_DP) * 2f,
            )
        ).toInt()
        val heightSize = maxOf(0, View.MeasureSpec.getSize(heightSpec))
        val height = when (View.MeasureSpec.getMode(heightSpec)) {
            View.MeasureSpec.EXACTLY -> heightSize
            View.MeasureSpec.AT_MOST -> minOf(heightSize, content)
            else -> content
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        // Кольцо стоит со стороны начала вёрстки, подпись занимает остаток:
        // в RTL это правый край и остаток слева от него.
        centerX = if (rtl) r - stateRadiusPx else l + stateRadiusPx
        centerY = (t + b) / 2f
        stateBounds.set(
            centerX - stateRadiusPx,
            centerY - stateRadiusPx,
            centerX + stateRadiusPx,
            centerY + stateRadiusPx,
        )
        textLeft = if (rtl) l.toFloat() else (l + labelLeftPx).toFloat()
        textTop = centerY - (layout?.height ?: 0) / 2f
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (now - animStart < Motion.DURATION_SHORT_4) ui.requestFrame()

        // Слой состояния лежит под кольцом: он обводит его нимбом, а не
        // замутняет саму кнопку. Цвет переливается вместе с выбором:
        // мгновенная смена под пальцем видна и выдаёт подделку.
        val stateColor = ColorMath.lerp(ui[Role.ON_SURFACE], ui[Role.PRIMARY], progress)

        // Цель клавиатурного фокуса — кольцо, а не строка целиком: подложка
        // круглая и накрывает только индикатор, подпись остаётся нетронутой.
        // Так поступает и сама платформа: у `RadioButton` под фокусом круглый
        // нимб вокруг кольца, тогда как у `Button` подложка идёт по всему
        // контейнеру. Растянуть плёнку на подпись значило бы обещать, что
        // нажимается строка, — а нажимается кнопка.
        //
        // Круг тот же, что и у волны, и лежит под ней: одновременно нажатая и
        // сфокусированная кнопка в M3 показывает оба слоя, нажатие — верхний.
        if (isFocused) {
            StateLayer.draw(
                canvas, stateBounds, stateRadiusPx,
                stateColor, StateLayer.FOCUS, ui.paint,
            )
        }

        if (ripple.draw(canvas, stateBounds, stateRadiusPx, stateColor, ui.paint)) {
            ui.requestFrame()
        }

        val color = tint(ColorMath.lerp(ui[Role.ON_SURFACE_VARIANT], ui[Role.PRIMARY], progress))
        canvas.drawCircle(centerX, centerY, ringRadiusPx, ui.stroke(color, strokePx))
        // Точка вырастает из нуля и схлопывается обратно: в M3 выбор именно
        // раскрывается внутри кольца, а не возникает в нём готовым.
        if (progress > 0f) {
            canvas.drawCircle(centerX, centerY, dotRadiusPx * progress, ui.fill(color))
        }

        val text = layout ?: return
        paint.color = tint(ui[Role.ON_SURFACE])
        val save = canvas.save()
        canvas.translate(textLeft, textTop)
        text.draw(canvas)
        canvas.restoreToCount(save)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!enabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!contains(event.x, event.y)) return false
                // Волна привязана к кольцу, а не к точке касания: нажать могли
                // по подписи, далеко за пределами круга состояния.
                ripple.press(stateBounds.centerX(), stateBounds.centerY(), stateBounds)
                pressed = true
                ui.requestFrame()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressed && !contains(event.x, event.y)) {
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
                select()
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

    override val accessibilityLabel: CharSequence? get() = label

    override val accessibilityClassName: String get() = ClassNames.RADIO

    override val isAccessibilityClickable: Boolean get() = true

    override val isAccessibilityCheckable: Boolean get() = true

    override val isAccessibilityChecked: Boolean get() = checked

    override val isAccessibilityEnabled: Boolean get() = enabled

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        if (!enabled) return false
        host = ui
        select()
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /**
     * Нажатие только выбирает. Снять отметку повторным нажатием нельзя: иначе
     * группа осталась бы вовсе без выбора, а это не то состояние, ради которого
     * берут радиокнопки.
     */
    private fun select() {
        checked = true
    }

    /** Доля выбора на момент [now]: 0 — кольцо пусто, 1 — точка во весь рост. */
    private fun progressAt(now: Long): Float {
        val target = if (checked) 1f else 0f
        val fraction = ((now - animStart) / Motion.DURATION_SHORT_4.toFloat()).coerceIn(0f, 1f)
        // standard, а не emphasized: выразительную кривую M3 отводит крупным
        // переходам, а смена выбора — мелкая служебная. На двух сотнях
        // миллисекунд emphasized успевает отыграть почти весь ход за первую
        // треть времени, и роста точки попросту не видно.
        return animFrom + (target - animFrom) * Motion.standard.getInterpolation(fraction)
    }

    /** Выключенный компонент M3 — та же палитра, но в 38% непрозрачности. */
    private fun tint(color: Int): Int =
        if (enabled) color else ColorMath.withAlpha(color, DISABLED_ALPHA)

    private fun configurePaint(ui: UiContext) {
        paint.textSize = ui.sp(LABEL_STYLE.sizeSp)
        paint.typeface = if (LABEL_STYLE.isMedium) ui.medium else ui.regular
    }

    private fun ensureLayout(ui: UiContext, width: Int) {
        if (layout != null && builtWidth == width && builtTextScale == ui.textScale &&
            builtRtl == rtl
        ) {
            return
        }
        configurePaint(ui)
        val extra = (ui.sp(LABEL_STYLE.lineHeightSp) - paint.fontSpacing).coerceAtLeast(0f)
        layout = StaticLayout.Builder
            .obtain(label, 0, label.length, paint, width)
            // Направление абзаца берём от вёрстки, а не от самого текста.
            // Подпись занимает весь остаток ширины и обязана прижиматься к
            // кольцу; при выводе по содержимому латиница в RTL повисла бы у
            // противоположного края, оторвавшись от кнопки.
            .setTextDirection(
                if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR
            )
            .setLineSpacing(extra, 1f)
            .setIncludePad(false)
            .build()
        builtWidth = width
        builtTextScale = ui.textScale
        builtRtl = rtl
    }

    private companion object {
        val LABEL_STYLE = TextStyle.BODY_LARGE

        const val CIRCLE_DP = 20f
        const val DOT_DP = 10f
        const val STROKE_DP = 2f
        const val STATE_LAYER_RADIUS_DP = 20f
        const val GAP_DP = 16f
        const val MIN_HEIGHT_DP = 48f
        const val VERTICAL_PADDING_DP = 8f
        const val DISABLED_ALPHA = 0.38f
    }
}

/**
 * Группа радиокнопок: следит, чтобы отмеченной была ровно одна.
 *
 * Кнопки записываются в группу сами, из конструктора, — связывать их вручную
 * после постройки дерева пришлось бы в каждом экране, и ровно там это забывают.
 */
class RadioGroup {

    private val nodes = ArrayList<Radio>()

    /** Слушать группу целиком удобнее, чем подписываться на каждую кнопку. */
    var onSelectedChange: ((Radio) -> Unit)? = null

    val selected: Radio? get() = nodes.firstOrNull { it.checked }

    fun clear() {
        nodes.clear()
    }

    internal fun register(node: Radio) {
        if (nodes.any { it === node }) return
        nodes.add(node)
        // Две отмеченные кнопки в одной группе — состояние, которого не бывает.
        // Если такое собрали в конструкторах, побеждает добавленная последней.
        if (node.checked) unselectOthers(node)
    }

    internal fun notifyChecked(node: Radio) {
        unselectOthers(node)
        onSelectedChange?.invoke(node)
    }

    /**
     * Обход по индексу, а не итератором: снятие отметки дёргает чужие
     * обработчики, а те вправе дособрать интерфейс и тронуть список.
     */
    private fun unselectOthers(node: Radio) {
        var i = 0
        while (i < nodes.size) {
            val other = nodes[i]
            if (other !== node) other.checked = false
            i++
        }
    }
}
