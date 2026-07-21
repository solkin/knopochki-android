package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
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
 * Флажок M3: коробка 18dp и подпись со стороны, обратной началу вёрстки
 * (в RTL коробка справа, подпись слева).
 *
 * Видимая коробка заметно меньше того, во что можно попасть пальцем, поэтому
 * область касания — весь узел целиком, а слой состояния — круг радиусом 20dp
 * вокруг коробки. Без этого запаса флажок промахивается через раз, и это первое,
 * что выдаёт самодельный интерфейс.
 *
 * Галочка — [Path] из двух отрезков, собранный на фазе разметки: пересобирать
 * его на каждом кадре незачем, геометрия меняется только вместе с размещением.
 *
 * Переключение анимировано: коробка наливается цветом, а галочка не возникает
 * целиком, а прорисовывается от начала ломаной к концу — снятие идёт тем же
 * ходом назад. Кадры ведутся вручную от [AnimationUtils.currentAnimationTimeMillis],
 * как в [Switch]: `ValueAnimator` завёл бы второй источник кадров помимо
 * [UiContext.requestFrame].
 */
class Checkbox(
    label: CharSequence,
    checked: Boolean = false,
    enabled: Boolean = true,
    var onCheckedChange: ((Boolean) -> Unit)? = null,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Своя кисть для галочки: скруглённые концы нужны только ей, а общая кисть
     * из [UiContext] сбрасывается всеми подряд.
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
        // Переключение тоже доигрывает: узел уже про другие данные, и
        // галочка проявлялась бы на строке, где её никто не ставил.
        animStart = 0L
    }


    private val box = RectF()
    private val boxStroke = RectF()
    private val boxFill = RectF()
    private val stateBounds = RectF()
    private val check = Path()

    /**
     * Отрисованная на текущем кадре часть галочки и мерка по полной ломаной.
     *
     * Оба — поля, а не местные переменные: в draw() объектов не заводят, а
     * [PathMeasure] к тому же разбирает путь в момент установки, и заводить
     * её покадрово значило бы считать длину заново шестьдесят раз в секунду.
     */
    private val checkSegment = Path()
    private val checkMeasure = PathMeasure()
    private var checkLength = 0f

    private var layout: StaticLayout? = null
    private var builtWidth = -1
    /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var builtTextScale = 0f
    private var builtRtl = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var boxSizePx = 0f
    private var strokePx = 0f
    private var cornerPx = 0f
    private var stateRadiusPx = 0f
    private var labelLeftPx = 0

    private var textLeft = 0f
    private var textTop = 0f

    private var pressed = false

    /** Момент начала перелёта и доля, с которой он стартовал. */
    private var animStart = 0L
    private var animFrom = 0f

    /**
     * Контекст с последнего измерения. Состояние флажка меняют и без касания —
     * из кода приложения, — а перерисовку и оповещение сервисов доступности
     * запросить всё равно надо; больше контекст взять неоткуда.
     */
    private var host: UiContext? = null

    /**
     * Смена состояния из любого источника — палец, сервис доступности или
     * присваивание из кода — сообщается через [onCheckedChange]. Обратная
     * запись в это же свойство петли не создаёт: одинаковое значение
     * отсекается сразу.
     */
    var checked: Boolean = checked
        set(value) {
            if (field == value) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // Стартуем от того, что нарисовано: иначе быстрое двойное нажатие
            // стирает галочку и принимается рисовать её с начала.
            animFrom = progressAt(now)
            animStart = now
            field = value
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

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        boxSizePx = ui.dp(BOX_DP)
        strokePx = ui.dp(STROKE_DP)
        cornerPx = ui.dp(CORNER_DP)
        stateRadiusPx = ui.dp(STATE_LAYER_RADIUS_DP)
        checkPaint.strokeWidth = strokePx
        // Место под индикатор задаёт не коробка, а круг состояния вокруг неё:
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
        // Коробка стоит со стороны начала вёрстки, подпись занимает остаток:
        // в RTL это правый край и остаток слева от него.
        val centerX = if (rtl) r - stateRadiusPx else l + stateRadiusPx
        val centerY = (t + b) / 2f
        val half = boxSizePx / 2f
        box.set(centerX - half, centerY - half, centerX + half, centerY + half)
        stateBounds.set(
            centerX - stateRadiusPx,
            centerY - stateRadiusPx,
            centerX + stateRadiusPx,
            centerY + stateRadiusPx,
        )
        buildCheck()
        textLeft = if (rtl) l.toFloat() else (l + labelLeftPx).toFloat()
        textTop = centerY - (layout?.height ?: 0) / 2f
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (now - animStart < Motion.DURATION_SHORT_4) ui.requestFrame()

        // Слой состояния лежит под коробкой: он обводит её нимбом, а не
        // замутняет заливку. Цвет переливается вместе с отметкой: мгновенная
        // смена под пальцем видна и выдаёт подделку.
        val stateColor = ColorMath.lerp(ui[Role.ON_SURFACE], ui[Role.PRIMARY], progress)

        // Цель клавиатурного фокуса — коробка, а не строка целиком: подложка
        // круглая и накрывает только индикатор, подпись остаётся нетронутой.
        // Так поступает и сама платформа: у `CheckBox` под фокусом круглый
        // нимб вокруг коробки, тогда как у `Button` подложка идёт по всему
        // контейнеру. Растянуть плёнку на подпись значило бы обещать, что
        // нажимается строка, — а нажимается флажок.
        //
        // Круг тот же, что и у волны, и лежит под ней: одновременно нажатый и
        // сфокусированный флажок в M3 показывает оба слоя, нажатие — верхний.
        if (isFocused) {
            StateLayer.draw(
                canvas, stateBounds, stateRadiusPx,
                stateColor, StateLayer.FOCUS, ui.paint,
            )
        }

        if (ripple.draw(canvas, stateBounds, stateRadiusPx, stateColor, ui.paint)) {
            ui.requestFrame()
        }

        // Обводка и заливка нигде не перекрываются, и это не про экономию
        // вызовов. Подложить заливку под обводку можно только пока обе
        // непрозрачны: у выключенного флажка они гасятся до 38% каждая, и
        // по краю коробки складываются в 1 - (1 - 0.38)^2 = 62% — вторую,
        // вдвое более плотную рамку вокруг залитой коробки. Замер штатного
        // `CheckBox` показывает ровно обратное: у выключенного отмеченного
        // коробка залита одним ровным цветом от края до края, никакой
        // обводки поверх заливки нет.
        //
        // Поэтому пока цвета расходятся — заливка поджимается внутрь
        // обводки, как в M3; когда отметка доведена до конца и обводка уже
        // сравнялась цветом с заливкой, остаётся один сплошной прямоугольник.
        if (progress >= 1f) {
            canvas.drawRoundRect(box, cornerPx, cornerPx, ui.fill(tint(ui[Role.PRIMARY])))
        } else {
            if (progress > 0f) {
                boxFill.set(box)
                boxFill.inset(strokePx, strokePx)
                val fillCorner = (cornerPx - strokePx).coerceAtLeast(0f)
                canvas.drawRoundRect(
                    boxFill, fillCorner, fillCorner,
                    ui.fill(tint(ui[Role.PRIMARY], progress)),
                )
            }
            // Обводка рисуется по осевой линии, поэтому внешний край коробки
            // остаётся на своих 18dp только после поджатия на половину толщины.
            boxStroke.set(box)
            boxStroke.inset(strokePx / 2f, strokePx / 2f)
            val strokeCorner = (cornerPx - strokePx / 2f).coerceAtLeast(0f)
            canvas.drawRoundRect(
                boxStroke, strokeCorner, strokeCorner,
                ui.stroke(
                    tint(ColorMath.lerp(ui[Role.ON_SURFACE_VARIANT], ui[Role.PRIMARY], progress)),
                    strokePx,
                ),
            )
        }

        if (progress > 0f) {
            // Галочка не возникает целиком, а прорисовывается: на кадр берётся
            // начало ломаной длиной в долю от полной — то же самое делает
            // AnimatedVectorDrawable через trimPathEnd. Отставание от заливки
            // намеренное: отметка ложится на уже налитую коробку, а не
            // проступает сквозь неё, и на снятии первой же и уходит.
            val drawn = ((progress - CHECK_DELAY) / (1f - CHECK_DELAY)).coerceIn(0f, 1f)
            if (drawn > 0f) {
                // Галочка не гасится вместе с коробкой. Приглушение —
                // свойство самого элемента, а отметка внутри него обязана
                // остаться читаемой: платформа её и вовсе вырезает насквозь,
                // до полного контраста с коробкой, а Compose рисует
                // непрозрачным `onPrimary`. Погашенная до 38% отметка
                // получалась бледнее обеих реализаций.
                checkPaint.color = ui[Role.ON_PRIMARY]
                checkSegment.reset()
                checkMeasure.getSegment(0f, checkLength * drawn, checkSegment, true)
                canvas.drawPath(checkSegment, checkPaint)
            }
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
                // Волна привязана к коробке, а не к точке касания: нажать могли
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

    override val accessibilityLabel: CharSequence? get() = label

    override val accessibilityClassName: String get() = ClassNames.CHECKBOX

    override val isAccessibilityClickable: Boolean get() = true

    override val isAccessibilityCheckable: Boolean get() = true

    override val isAccessibilityChecked: Boolean get() = checked

    override val isAccessibilityEnabled: Boolean get() = enabled

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        if (!enabled) return false
        host = ui
        checked = !checked
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /** Галочка задана долями стороны коробки — так она не зависит от плотности. */
    private fun buildCheck() {
        val size = box.width()
        check.reset()
        check.moveTo(box.left + size * CHECK_X1, box.top + size * CHECK_Y1)
        check.lineTo(box.left + size * CHECK_X2, box.top + size * CHECK_Y2)
        check.lineTo(box.left + size * CHECK_X3, box.top + size * CHECK_Y3)
        // Мерка разбирает путь в момент установки, а не при каждом запросе:
        // после пересборки ломаной её надо навести заново, иначе отрезок
        // возьмётся по прежней геометрии.
        checkMeasure.setPath(check, false)
        checkLength = checkMeasure.length
    }

    /** Доля отметки на момент [now]: 0 — коробка пуста, 1 — залита с галочкой. */
    private fun progressAt(now: Long): Float {
        val target = if (checked) 1f else 0f
        val fraction = ((now - animStart) / Motion.DURATION_SHORT_4.toFloat()).coerceIn(0f, 1f)
        // standard, а не emphasized: выразительную кривую M3 отводит крупным
        // переходам, а смена отметки — мелкая служебная. На двух сотнях
        // миллисекунд emphasized успевает отыграть почти весь ход за первую
        // треть времени, и прорисовки галочки попросту не видно.
        return animFrom + (target - animFrom) * Motion.standard.getInterpolation(fraction)
    }

    /** Выключенный компонент M3 — та же палитра, но в 38% непрозрачности. */
    private fun tint(color: Int, alpha: Float = 1f): Int {
        val result = if (enabled) alpha else alpha * DISABLED_ALPHA
        return if (result >= 1f) color else ColorMath.withAlpha(color, result)
    }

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
            // коробке; при выводе по содержимому латиница в RTL повисла бы у
            // противоположного края, оторвавшись от флажка.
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

        const val BOX_DP = 18f
        const val STROKE_DP = 2f
        const val CORNER_DP = 2f
        const val STATE_LAYER_RADIUS_DP = 20f
        const val GAP_DP = 16f
        const val MIN_HEIGHT_DP = 48f
        const val VERTICAL_PADDING_DP = 8f
        const val DISABLED_ALPHA = 0.38f

        /** Доля перелёта, на которой галочка начинает прорисовываться. */
        const val CHECK_DELAY = 0.3f

        const val CHECK_X1 = 0.22f
        const val CHECK_Y1 = 0.52f
        const val CHECK_X2 = 0.42f
        const val CHECK_Y2 = 0.72f
        const val CHECK_X3 = 0.78f
        const val CHECK_Y3 = 0.32f
    }
}
