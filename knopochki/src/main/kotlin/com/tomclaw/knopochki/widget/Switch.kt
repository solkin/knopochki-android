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
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Переключатель M3: дорожка с ползунком и подпись со стороны, обратной
 * началу вёрстки (в RTL дорожка справа, подпись слева).
 *
 * Ползунок ведётся вручную от [AnimationUtils.currentAnimationTimeMillis], а не
 * `ValueAnimator`: аниматор тянул бы за собой отдельный источник кадров, тогда
 * как кадр здесь и так рисует [com.tomclaw.knopochki.core.KnopochkiView] — достаточно
 * попросить следующий через [UiContext.requestFrame], ровно как это делает
 * [Ripple].
 *
 * Цвета дорожки и ползунка переливаются вместе с положением: мгновенная смена
 * на середине перелёта выдаёт подделку сильнее, чем неточная кривая движения.
 */
class Switch(
    label: CharSequence,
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


    private val track = RectF()
    private val trackStroke = RectF()
    private val stateBounds = RectF()

    private var layout: StaticLayout? = null
    private var builtWidth = -1
    /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var builtTextScale = 0f
    private var builtRtl = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var trackWidthPx = 0f
    private var trackHeightPx = 0f
    private var strokePx = 0f
    private var thumbOffPx = 0f
    private var thumbOnPx = 0f
    private var edgePx = 0f
    private var travelPx = 0f
    private var stateRadiusPx = 0f
    private var labelLeftPx = 0

    private var thumbX = 0f
    private var textLeft = 0f
    private var textTop = 0f

    private var pressed = false

    /** Момент начала перелёта и положение, с которого он стартовал. */
    private var animStart = 0L
    private var animFrom = 0f

    /**
     * Контекст с последнего измерения. Состояние переключателя меняют и без
     * касания — из кода приложения, — а перерисовку и оповещение сервисов
     * доступности запросить всё равно надо; больше контекст взять неоткуда.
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
            // Стартуем от фактического положения ползунка: иначе быстрое
            // двойное переключение швыряет его от края к краю.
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
        trackWidthPx = ui.dp(TRACK_WIDTH_DP)
        trackHeightPx = ui.dp(TRACK_HEIGHT_DP)
        strokePx = ui.dp(STROKE_DP)
        thumbOffPx = ui.dp(THUMB_OFF_DP) / 2f
        thumbOnPx = ui.dp(THUMB_ON_DP) / 2f
        edgePx = ui.dp(THUMB_EDGE_DP)
        travelPx = trackWidthPx - edgePx * 2f
        stateRadiusPx = ui.dp(STATE_LAYER_RADIUS_DP)
        labelLeftPx = ceil(trackWidthPx + ui.dp(GAP_DP)).toInt()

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
        val centerY = (t + b) / 2f
        // Индикатор стоит со стороны начала вёрстки, подпись занимает остаток:
        // в RTL это правый край и остаток слева от него.
        val trackLeft = if (rtl) r - trackWidthPx else l.toFloat()
        track.set(
            trackLeft,
            centerY - trackHeightPx / 2f,
            trackLeft + trackWidthPx,
            centerY + trackHeightPx / 2f,
        )
        textLeft = if (rtl) l.toFloat() else (l + labelLeftPx).toFloat()
        textTop = centerY - (layout?.height ?: 0) / 2f
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (now - animStart < Motion.DURATION_SHORT_4) ui.requestFrame()
        updateThumb(progress)

        val corner = Shape.resolve(Shape.FULL, track.height(), ui.density)
        val trackColor =
            ColorMath.lerp(ui[Role.SURFACE_CONTAINER_HIGHEST], ui[Role.PRIMARY], progress)
        canvas.drawRoundRect(track, corner, corner, ui.fill(tint(trackColor)))

        // Обводка есть только у выключенной дорожки и гаснет по ходу перелёта.
        if (progress < 1f) {
            trackStroke.set(track)
            trackStroke.inset(strokePx / 2f, strokePx / 2f)
            val strokeCorner = Shape.resolve(Shape.FULL, trackStroke.height(), ui.density)
            canvas.drawRoundRect(
                trackStroke, strokeCorner, strokeCorner,
                ui.stroke(tint(ui[Role.OUTLINE], 1f - progress), strokePx),
            )
        }

        // Слой состояния лежит под ползунком: он должен обводить его нимбом,
        // а не забеливать сам ползунок.
        val stateColor = ColorMath.lerp(ui[Role.ON_SURFACE], ui[Role.PRIMARY], progress)

        // Цель клавиатурного фокуса — ползунок, а не строка целиком и даже не
        // дорожка: подложка круглая, накрывает только ползунок и едет вместе с
        // ним, подпись остаётся нетронутой. Так поступает и сама платформа: у
        // `Switch` под фокусом круглый нимб вокруг ползунка, тогда как у
        // `Button` подложка идёт по всему контейнеру.
        //
        // Круг тот же, что и у волны, и лежит под ней: одновременно нажатый и
        // сфокусированный переключатель в M3 показывает оба слоя, нажатие —
        // верхний.
        if (isFocused) {
            StateLayer.draw(
                canvas, stateBounds, stateRadiusPx,
                stateColor, StateLayer.FOCUS, ui.paint,
            )
        }

        if (ripple.draw(canvas, stateBounds, stateRadiusPx, stateColor, ui.paint)) {
            ui.requestFrame()
        }

        val thumbColor = ColorMath.lerp(ui[Role.OUTLINE], ui[Role.ON_PRIMARY], progress)
        val thumbRadius = thumbOffPx + (thumbOnPx - thumbOffPx) * progress
        canvas.drawCircle(thumbX, track.centerY(), thumbRadius, ui.fill(tint(thumbColor)))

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
                updateThumb(progressAt(AnimationUtils.currentAnimationTimeMillis()))
                // Волна привязана к ползунку, а не к точке касания: нажать
                // могли по подписи, далеко за пределами круга состояния.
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

    override val accessibilityClassName: String get() = ClassNames.SWITCH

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

    /** Положение ползунка на момент [now]: 0 — выключен, 1 — включён. */
    private fun progressAt(now: Long): Float {
        val target = if (checked) 1f else 0f
        val fraction = ((now - animStart) / Motion.DURATION_SHORT_4.toFloat()).coerceIn(0f, 1f)
        return animFrom + (target - animFrom) * Motion.emphasized.getInterpolation(fraction)
    }

    /** Центр ползунка и круг слоя состояния вокруг него. */
    private fun updateThumb(progress: Float) {
        // Включённый ползунок стоит у дальнего края дорожки, а дальний край
        // в RTL — левый: движение включения идёт от начала вёрстки к концу.
        thumbX = if (rtl) {
            track.right - edgePx - travelPx * progress
        } else {
            track.left + edgePx + travelPx * progress
        }
        val centerY = track.centerY()
        stateBounds.set(
            thumbX - stateRadiusPx,
            centerY - stateRadiusPx,
            thumbX + stateRadiusPx,
            centerY + stateRadiusPx,
        )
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
            // индикатору; при выводе по содержимому латиница в RTL повисла бы
            // у противоположного края, оторвавшись от переключателя.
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

        const val TRACK_WIDTH_DP = 52f
        const val TRACK_HEIGHT_DP = 32f
        const val THUMB_OFF_DP = 16f
        const val THUMB_ON_DP = 24f

        /** Центр ползунка отстоит от края дорожки на столько в обоих положениях. */
        const val THUMB_EDGE_DP = 16f

        const val STROKE_DP = 2f
        const val STATE_LAYER_RADIUS_DP = 20f
        const val GAP_DP = 16f
        const val MIN_HEIGHT_DP = 48f
        const val VERTICAL_PADDING_DP = 8f
        const val DISABLED_ALPHA = 0.38f
    }
}
