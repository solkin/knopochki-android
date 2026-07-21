package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role

/** Форма индикатора. */
enum class ProgressStyle { LINEAR, CIRCULAR }

/**
 * Индикатор выполнения M3, линейный и круговой.
 *
 * Два режима. Определённый показывает долю, неопределённый — что работа
 * идёт. Разделены они не флагом-украшением: неопределённый индикатор
 * обязан крутиться постоянно и потому каждый кадр просит следующий, а
 * определённый — статичен, и держать из-за него бесконечную анимацию
 * значило бы не давать экрану уснуть.
 *
 * Неопределённая анимация не выдумана «по мотивам», а снята с платформы:
 * ключевые кадры разобраны из `framework-res.apk` и повторены здесь один
 * в один. Почему именно с платформы, а не со спецификации Material: у
 * пользователя на экране рядом с нашим индикатором крутится системный —
 * в диалогах, в WebView, в чужих экранах, — и разница в характере движения
 * читается мгновенно. Спецификация же описывает более поздний вариант
 * (цикл 1800 мс у линейного, ~5400 мс у кругового), которого в
 * `android.widget.ProgressBar` нет.
 *
 * Разобранные исходники:
 * - линейный — `vector_drawable_progress_indeterminate_horizontal` плюс
 *   `progress_indeterminate_horizontal_rect1/rect2` (обе по 2000 мс);
 * - круговой — `vector_drawable_progress_bar_medium` плюс
 *   `progress_indeterminate_material` (1333 мс) и
 *   `progress_indeterminate_rotation_material` (4444 мс).
 *
 * Сверено не на глаз: `ExtrasProbeActivity` в демо ставит рядом настоящий
 * `ProgressBar` и наш узел, каждый кадр снимает с обоих геометрию
 * индикатора и пишет её в лог. На линейном края полос совпали с точностью
 * до пикселя, на круговом — середина дуги до 0.3°.
 *
 * Где мы сознательно расходимся с платформой — сказано у [drawCircular].
 */
class Progress(
    var style: ProgressStyle = ProgressStyle.LINEAR,
    progress: Float = 0f,
    indeterminate: Boolean = false,
) : Node() {

    private val bar = RectF()
    private val arc = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var trackHalfPx = 0f
    private var strokePx = 0f

    /**
     * Начало отсчёта бесконечной анимации, [NOT_STARTED] — ещё не пошла.
     *
     * Фаза считается от собственного начала, а не от абсолютных часов, по
     * той же причине, по которой так устроен платформенный `ProgressBar`:
     * анимация должна начинаться с первого кадра показа. Индикатор,
     * пойманный в середине цикла — с уже уползающей за край полосой, —
     * выглядит как подхваченный чужой, а не как только что запущенный.
     */
    private var startedAtMs = NOT_STARTED

    /**
     * Подпись для TalkBack. Своего текста у индикатора нет, назвать его
     * обязан хозяин — иначе для сервисов доступности его не существует.
     */
    override var accessibilityLabel: CharSequence? = null

    var indeterminate: Boolean = indeterminate
        set(value) {
            if (field == value) return
            field = value
            // Включение — всегда с начала цикла, как `setIndeterminate` у
            // платформы: она пересоздаёт анимацию, а не продолжает старую.
            startedAtMs = NOT_STARTED
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /** Доля выполнения, 0..1. В неопределённом режиме не используется. */
    var progress: Float = progress.coerceIn(0f, 1f)
        set(value) {
            val next = value.coerceIn(0f, 1f)
            if (field == next) return
            field = next
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        trackHalfPx = ui.dp(TRACK_HEIGHT_DP) / 2f
        strokePx = ui.dp(STROKE_DP)

        val size = View.MeasureSpec.getSize(widthSpec)
        if (style == ProgressStyle.CIRCULAR) {
            val diameter = ui.dp(CIRCULAR_SIZE_DP).toInt()
            setMeasured(minOf(size, diameter), diameter)
            return
        }
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.UNSPECIFIED -> ui.dp(LINEAR_INTRINSIC_DP).toInt()
            else -> size
        }
        setMeasured(width, ui.dp(TRACK_HEIGHT_DP).toInt())
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        if (indeterminate) ui.requestFrame()
        if (style == ProgressStyle.CIRCULAR) drawCircular(canvas, ui) else drawLinear(canvas, ui)
    }

    // ------------------------------------------------------------- линейный

    /**
     * Дорожка во всю ширину и поверх неё индикатор.
     *
     * В неопределённом режиме индикаторов два, и это не украшение: у
     * платформы это `rect1_grp` и `rect2_grp` — два прямоугольника
     * шириной 288 при вьюпорте 360, каждый со своими `translateX` и
     * `scaleX`. Ведущая полоса выходит слева, растягивается почти на
     * три четверти дорожки и уходит за правый край; догоняющая стартует
     * позже и повторяет тот же путь. Одна полоса вместо двух читается
     * как «подвисло»: в цикле есть участок, где первая уже ушла, и экран
     * остаётся пустым.
     */
    private fun drawLinear(canvas: Canvas, ui: UiContext) {
        val centerY = (top + bottom) / 2f
        val corner = Shape.resolve(Shape.FULL, trackHalfPx * 2f, ui.density)

        bar.set(left.toFloat(), centerY - trackHalfPx, right.toFloat(), centerY + trackHalfPx)
        canvas.drawRoundRect(bar, corner, corner, ui.fillRole(Role.SURFACE_CONTAINER_HIGHEST))

        // Кисть у контекста одна на всех, поэтому берём её после дорожки и
        // до конца метода больше ни за какой другой ролью не обращаемся.
        val paint = ui.fillRole(Role.PRIMARY)
        if (!indeterminate) {
            drawSpan(canvas, ui, centerY, corner, paint, 0f, progress)
            return
        }

        val t = phase(LINEAR_CYCLE_MS)

        val leadCenter = LEAD_FROM + LEAD_SPAN * leadTranslateX.getInterpolation(t)
        val leadHalf = BAR_HALF * leadScaleAt(leadScaleX.getInterpolation(t))
        drawSpan(canvas, ui, centerY, corner, paint, leadCenter - leadHalf, leadCenter + leadHalf)

        val trailCenter = TRAIL_FROM + TRAIL_SPAN * trailTranslateX.getInterpolation(t)
        val trailHalf = BAR_HALF * trailScaleAt(trailScaleX.getInterpolation(t))
        drawSpan(canvas, ui, centerY, corner, paint, trailCenter - trailHalf, trailCenter + trailHalf)
    }

    /**
     * Кусок дорожки от [from] до [to] в долях ширины.
     *
     * Доли приходят и отрицательные, и больше единицы — полосы у платформы
     * заезжают за края дорожки и там обрезаются, а не разворачиваются.
     */
    private fun drawSpan(
        canvas: Canvas,
        ui: UiContext,
        centerY: Float,
        corner: Float,
        paint: Paint,
        from: Float,
        to: Float,
    ) {
        var a = from.coerceIn(0f, 1f)
        var b = to.coerceIn(0f, 1f)
        if (b <= a) return
        if (ui.isRtl) {
            val mirrored = 1f - b
            b = 1f - a
            a = mirrored
        }
        val startX = left.toFloat()
        val span = (right - left).toFloat()
        val x0 = startX + span * a
        val x1 = startX + span * b
        if (x1 - x0 < 1f) return
        bar.set(x0, centerY - trackHalfPx, x1, centerY + trackHalfPx)
        canvas.drawRoundRect(bar, corner, corner, paint)
    }

    // ------------------------------------------------------------- круговой

    /**
     * Дуга одновременно меняет длину и вращается.
     *
     * У платформы это два независимых по времени движения: обрезка пути
     * (`trimPathStart`/`trimPathEnd`/`trimPathOffset`, цикл 1333 мс) и
     * равномерное вращение всей группы (720° за 4444 мс). Периоды нарочно
     * несоизмеримы, поэтому картинка не повторяется каждую секунду и глаз
     * не цепляется за такт — ровно этого не хватало варианту с одним
     * оборотом за цикл.
     *
     * Само движение снято точно: по замеру середина дуги держится в
     * пределах 0.3° от платформенной на всём цикле. А вот статическая
     * геометрия у нас своя, и это осознанно:
     * - кольцо у платформы вписано радиусом 18dp в габарит 48dp, у нас
     *   занимает габарит целиком (радиус 22dp);
     * - концы дуги у платформы срезаны прямо (`strokeLineCap="square"`),
     *   у нас скруглены — так же, как у определённого индикатора.
     *
     * Из-за меньшего радиуса тот же колпачок в 2dp закрывает у платформы
     * больший угол, и её дуга всё время читается примерно на 3° длиннее
     * нашей. Это разница в облике, а не в анимации: подгонять её значило
     * бы ломать единство с определённым режимом.
     */
    private fun drawCircular(canvas: Canvas, ui: UiContext) {
        val inset = strokePx / 2f
        arc.set(
            left + inset, top + inset,
            right - inset, bottom - inset,
        )

        val paint = ui.stroke(ui[Role.SURFACE_CONTAINER_HIGHEST], strokePx)
        paint.strokeCap = Paint.Cap.ROUND
        if (!indeterminate) {
            canvas.drawArc(arc, 0f, 360f, false, paint)
        }

        val start: Float
        val sweep: Float
        if (indeterminate) {
            val elapsed = elapsedMs()
            val trim = phaseOf(elapsed, TRIM_CYCLE_MS)
            // Голова уходит вперёд в первой половине цикла, хвост догоняет
            // во второй — отсюда и «дышащая» дуга. Плюс сама обрезка едет
            // по кругу (`trimPathOffset`), плюс группа вращается.
            val trimStart = TRIM_TRAVEL * trimStartInterpolator.getInterpolation(trim)
            val trimEnd = TRIM_TRAVEL * trimEndInterpolator.getInterpolation(trim)
            val spin = phaseOf(elapsed, SPIN_CYCLE_MS) * SPIN_DEGREES
            start = TOP_ANGLE + spin + (trimStart + TRIM_OFFSET_TRAVEL * trim) * FULL_TURN
            sweep = (trimEnd - trimStart) * FULL_TURN
        } else {
            start = TOP_ANGLE
            sweep = FULL_TURN * progress
        }

        val indicator = ui.stroke(ui[Role.PRIMARY], strokePx)
        indicator.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(arc, start, sweep, false, indicator)
    }

    // ---------------------------------------------------------------- время

    /**
     * Сколько прошло с начала анимации. Отсчёт заводится первым кадром:
     * раньше просто неоткуда — узел мог быть построен задолго до показа.
     */
    private fun elapsedMs(): Long {
        val now = AnimationUtils.currentAnimationTimeMillis()
        if (startedAtMs == NOT_STARTED) startedAtMs = now
        return now - startedAtMs
    }

    private fun phase(cycleMs: Long): Float = phaseOf(elapsedMs(), cycleMs)

    private fun phaseOf(elapsed: Long, cycleMs: Long): Float =
        (elapsed % cycleMs).toFloat() / cycleMs

    // ---------------------------------------------------------- доступность

    override val accessibilityClassName: String get() = ClassNames.VIEW

    override val accessibilityStateDescription: CharSequence?
        get() = if (indeterminate) null else "${(progress * 100).toInt()}%"

    private companion object {
        const val TRACK_HEIGHT_DP = 4f
        const val LINEAR_INTRINSIC_DP = 240f
        const val CIRCULAR_SIZE_DP = 48f
        const val STROKE_DP = 4f

        const val NOT_STARTED = Long.MIN_VALUE

        // ------------------------------------------------------- линейный

        /** Длительность обоих `objectAnimator` у `rect1_grp` и `rect2_grp`. */
        const val LINEAR_CYCLE_MS = 2000L

        /**
         * Полуширина полосы в долях дорожки: путь `rect1`/`rect2` — это
         * прямоугольник от -144 до 144 при вьюпорте шириной 360.
         */
        const val BAR_HALF = 144f / 360f

        /**
         * Центр полосы в долях дорожки — это `translateX`, сдвинутый на
         * центр вьюпорта (группа `progress_group` стоит в 180) и делённый
         * на его ширину. Ведущая полоса — `rect2_grp`, догоняющая —
         * `rect1_grp`: имена у платформы обратны порядку появления.
         */
        const val LEAD_FROM = (180f - 197.60001f) / 360f
        const val LEAD_SPAN = (422.60001f - (-197.60001f)) / 360f
        const val TRAIL_FROM = (180f - 522.59998f) / 360f
        const val TRAIL_SPAN = (199.60001f - (-522.59998f)) / 360f

        /**
         * Узлы ломаных, по которым едет `scaleX`.
         *
         * У платформы значение задано путём `M 0,0.1 L 1,0.57 L 2,0.91 L 3,0.1`,
         * а `ObjectAnimator` идёт по такому пути равномерно по длине дуги, а
         * не по абсциссе. Отсюда неравные доли времени на звеньях: они
         * посчитаны как накопленная длина ломаной.
         */
        const val LEAD_SCALE_1 = 0.32061515f
        const val LEAD_SCALE_2 = 0.62679637f
        const val SCALE_MIN = 0.1f
        const val LEAD_SCALE_TOP_1 = 0.571379510698f
        const val LEAD_SCALE_TOP_2 = 0.909950256348f
        const val TRAIL_SCALE_TOP = 0.826849212646f

        // ------------------------------------------------------- круговой

        /** `progress_indeterminate_material`: обрезка пути. */
        const val TRIM_CYCLE_MS = 1333L

        /** `progress_indeterminate_rotation_material`: 720° за 4444 мс. */
        const val SPIN_CYCLE_MS = 4444L
        const val SPIN_DEGREES = 720f

        const val TRIM_TRAVEL = 0.75f
        const val TRIM_OFFSET_TRAVEL = 0.25f
        const val FULL_TURN = 360f

        /** `drawArc` считает от трёх часов, а путь платформы стартует с двенадцати. */
        const val TOP_ANGLE = -90f

        // ------------------------------------------------- кривые платформы

        val leadTranslateX: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                cubicTo(0.0375f, 0f, 0.128764607715f, 0.0895380946618f, 0.25f, 0.218553507947f)
                cubicTo(
                    0.322410320025f, 0.295610602487f,
                    0.436666666667f, 0.417591408114f,
                    0.483333333333f, 0.489826169306f,
                )
                cubicTo(0.69f, 0.80972296795f, 0.793333333333f, 0.950016125212f, 1f, 1f)
            },
        )

        val leadScaleX: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                cubicTo(
                    0.06834272400867f, 0.01992566661414f,
                    0.19220331656133f, 0.15855429260523f,
                    0.33333333333333f, 0.34926160892842f,
                )
                cubicTo(
                    0.38410433133433f, 0.41477913453861f,
                    0.54945792615267f, 0.68136029463551f,
                    0.66666666666667f, 0.68279962777002f,
                )
                cubicTo(0.752586273196f, 0.68179620963216f, 0.737253971954f, 0.878896194318f, 1f, 1f)
            },
        )

        val trailTranslateX: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                lineTo(0.2f, 0f)
                cubicTo(
                    0.3958333333336f, 0f,
                    0.474845090492f, 0.206797621729f,
                    0.5916666666664f, 0.417082932942f,
                )
                cubicTo(0.7151610251224f, 0.639379624869f, 0.81625f, 0.974556908664f, 1f, 1f)
            },
        )

        val trailScaleX: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                lineTo(0.3665f, 0f)
                cubicTo(
                    0.47252618112021f, 0.062409910275f,
                    0.61541608570164f, 0.5f,
                    0.68325f, 0.5f,
                )
                cubicTo(0.75475061236836f, 0.5f, 0.75725829093844f, 0.814510098964f, 1f, 1f)
            },
        )

        val trimStartInterpolator: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                lineTo(0.5f, 0f)
                cubicTo(0.7f, 0f, 0.6f, 1f, 1f, 1f)
            },
        )

        val trimEndInterpolator: Interpolator = PathInterpolator(
            Path().apply {
                moveTo(0f, 0f)
                cubicTo(0.2f, 0f, 0.1f, 1f, 0.5f, 1f)
                lineTo(1f, 1f)
            },
        )

        /** Треугольник 0.1 → 0.827 → 0.1: звенья равной длины, отсюда ровно половина. */
        fun trailScaleAt(fraction: Float): Float {
            val up = if (fraction <= 0.5f) fraction else 1f - fraction
            return SCALE_MIN + (TRAIL_SCALE_TOP - SCALE_MIN) * (up * 2f)
        }

        /** Ломаная 0.1 → 0.571 → 0.910 → 0.1 с долями по длине звеньев. */
        fun leadScaleAt(fraction: Float): Float = when {
            fraction <= LEAD_SCALE_1 -> lerp(
                SCALE_MIN, LEAD_SCALE_TOP_1,
                fraction / LEAD_SCALE_1,
            )

            fraction <= LEAD_SCALE_2 -> lerp(
                LEAD_SCALE_TOP_1, LEAD_SCALE_TOP_2,
                (fraction - LEAD_SCALE_1) / (LEAD_SCALE_2 - LEAD_SCALE_1),
            )

            else -> lerp(
                LEAD_SCALE_TOP_2, SCALE_MIN,
                (fraction - LEAD_SCALE_2) / (1f - LEAD_SCALE_2),
            )
        }

        fun lerp(from: Float, to: Float, fraction: Float): Float =
            from + (to - from) * fraction
    }
}
