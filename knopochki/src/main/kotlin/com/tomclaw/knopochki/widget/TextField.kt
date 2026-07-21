package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.ImeAction
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.TextEditable
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role

/**
 * Поле ввода Material 3, вариант outlined.
 *
 * Обрамление, плавающую подпись и вырез в рамке рисует узел; сам текст,
 * курсор и выделение — настоящий системный `EditText`, который хост
 * подводит вплотную (см. [TextEditable]).
 *
 * Разделение именно такое, потому что нарисовать рамку легко, а
 * воспроизвести автозамену, ручки выделения, буфер обмена и подсказки
 * клавиатуры — нет. В TCUILite поле открывало модальный `TextBox` на
 * весь экран; здесь ввод происходит на месте.
 */
class TextField(
    val label: String,
    text: String = "",
    private val containerRole: Int = Role.SURFACE,
    private val password: Boolean = false,
    private val singleLine: Boolean = true,
    private val minLines: Int = 1,
    override val imeAction: ImeAction = ImeAction.DONE,
    var onTextChange: ((String) -> Unit)? = null,
    var onAction: (() -> Unit)? = null,
) : Node(), TextEditable {

    /**
     * Многострочное поле: Enter вставляет перевод строки, а не жмёт кнопку
     * действия, значение переносится, а поле высотой в [minLines] строк
     * прокручивает содержимое внутри редактора. Пароль многострочным не
     * бывает — там перенос выдал бы длину секрета.
     */
    override val isSingleLine: Boolean get() = singleLine || password

    private val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val notch = RectF()

    /** Показывать ли пароль открыто — переключает глазок. */
    private var passwordVisible = false

    /** Область касания глазка на замыкающей стороне (в RTL — на левой). */
    private val eyeBounds = RectF()

    private var focused = false

    /**
     * Поле показано как активное.
     *
     * Подложки у поля ввода нет — и не должно быть: фокус здесь и так выражен
     * рамкой в 2dp и подписью в цвете акцента, а плёнка поверх этого только
     * замутнила бы вводимый текст. Ровно так же поступает платформа: у
     * `EditText` под фокусом меняются рамка и цвет, отдельной подложки нет,
     * тогда как у `Button` она идёт по всему контейнеру.
     *
     * Источников у этого вида два, и вид у них общий: фокус редактора
     * ([focused], приходит от настоящего `EditText`) и клавиатурный обход
     * табом ([isFocused], ставит [com.tomclaw.knopochki.core.FocusManager]).
     * Разделять их незачем — пользователю в обоих случаях сообщается одно:
     * ввод пойдёт сюда.
     */
    private val active: Boolean get() = focused || isFocused

    /**
     * Значение [isFocused] на прошлом кадре.
     *
     * Менеджер фокуса о смене не уведомляет — он просто пишет в поле узла,
     * общего для всех виджетов. Поэтому переход ловим на кадре: подпись
     * обязана всплыть плавно, а не прыгнуть, как при мгновенной установке.
     */
    private var keyboardFocused = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var labelProgress = 0f
    private var animationStart = 0L
    private var animatingFrom = 0f
    private var animating = false

    override var text: CharSequence = text
        set(value) {
            if (field == value) return
            field = value
            updateLabelTarget(animated = false)
        }

    val value: String get() = text.toString()

    init {
        // Поле, созданное сразу с текстом, обязано открыться с поднятой
        // подписью — иначе она ляжет поверх значения.
        labelProgress = if (text.isNotEmpty()) 1f else 0f
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        rtl = ui.isRtl
        val width = View.MeasureSpec.getSize(widthSpec)
        val height = if (isSingleLine) {
            ui.dp(HEIGHT_DP).toInt()
        } else {
            // Многострочное — высотой в [minLines] строк плюс отступы сверху и
            // снизу; дальше содержимое прокручивает сам редактор.
            configureValuePaint(ui)
            val lineHeight = valuePaint.descent() - valuePaint.ascent()
            (ui.dp(VERTICAL_PADDING_DP) * 2f + lineHeight * maxOf(1, minLines)).toInt()
        }
        setMeasured(width, height)
    }

    /**
     * Ширина подписи и кегль, при котором она измерена.
     *
     * Кегль подписи едет вместе с её всплытием, поэтому одним значением на
     * весь узел не обойтись — но и мерить строку каждый кадр незачем: в
     * покое размер не меняется, и шейпинг там чистая трата.
     */
    private var labelWidthPx = 0f
    private var labelWidthForSize = 0f

    private fun labelWidth(): Float {
        if (labelWidthForSize != labelPaint.textSize) {
            labelWidthPx = labelPaint.measureText(label)
            labelWidthForSize = labelPaint.textSize
        }
        return labelWidthPx
    }

    /** Перенос многострочного значения в покое — общий кэш на кадры. */
    private var layoutCache: StaticLayout? = null
    private var layoutText: CharSequence = ""
    private var layoutWidth = -1
    private var layoutTextSize = 0f

    private fun valueLayout(widthPx: Int): StaticLayout {
        val current = layoutCache
        // Кегль в ключе тоже: системная настройка размера шрифта меняет его при
        // той же ширине, и без сверки перенос остался бы меренным по-старому.
        if (current != null && layoutText == text &&
            layoutWidth == widthPx && layoutTextSize == valuePaint.textSize
        ) {
            return current
        }
        val built = StaticLayout.Builder
            .obtain(text, 0, text.length, valuePaint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
        layoutCache = built
        layoutText = text
        layoutWidth = widthPx
        layoutTextSize = valuePaint.textSize
        return built
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        box.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        if (keyboardFocused != isFocused) {
            keyboardFocused = isFocused
            updateLabelTarget(animated = true)
        }
        advanceAnimation(ui)

        val stroke = ui.dp(if (active) STROKE_FOCUSED_DP else STROKE_DP)
        val corner = Shape.resolve(Shape.EXTRA_SMALL, box.height(), ui.density)
        val outline = if (active) ui[Role.PRIMARY] else ui[Role.OUTLINE]

        val half = stroke / 2f
        notch.set(box.left + half, box.top + half, box.right - half, box.bottom - half)
        canvas.drawRoundRect(notch, corner, corner, ui.stroke(outline, stroke))

        configureValuePaint(ui)
        configureLabelPaint(ui)

        val padding = ui.dp(PADDING_DP)
        val floating = labelProgress > 0.01f

        // Глазок пароля стоит на замыкающей стороне и съедает там место у
        // текста: в LTR это правый край, в RTL — левый.
        val trailingInset = if (password) ui.dp(EYE_TOUCH_DP) else padding
        val contentLeft = box.left + if (rtl) trailingInset else padding
        val contentRight = box.right - if (rtl) padding else trailingInset

        // Содержимое поля идёт от начала вёрстки — в RTL от правой рамки.
        // Кисти при этом выравнены по той же стороне, поэтому [textX] — это
        // край текста, а не всегда его левый угол. Замыкающая сторона (глазок)
        // тексту не мешает: якорь на противоположной, ведущей.
        val textX = if (rtl) box.right - padding else box.left + padding

        // Вырез в рамке под плавающей подписью: закрашиваем кусок линии
        // цветом контейнера, иначе подпись ляжет поверх рамки.
        if (floating) {
            val labelWidth = labelWidth()
            val gap = ui.dp(NOTCH_PADDING_DP)
            val notchLeft = if (rtl) textX - labelWidth else textX
            notch.set(
                notchLeft - gap,
                box.top - stroke,
                notchLeft + labelWidth + gap,
                box.top + stroke,
            )
            canvas.drawRect(notch, ui.fillRole(containerRole))
        }

        // Подпись и значение живут между внутренними отступами и за них не
        // выходят. Длинное значение платформа именно обрезает, а не сжимает
        // многоточием: `ellipsize` у `TextInputEditText` не задан, и
        // `TextView` по умолчанию режет по кромке.
        //
        // Отсекаем только по горизонтали: плавающая подпись поднимается выше
        // рамки, и прямоугольник по высоте коробки срезал бы её. Вырез в
        // рамке остаётся снаружи — он шире текста на свой зазор, и общее
        // отсечение оставило бы под подписью полоску нестёртой рамки.
        val clip = canvas.save()
        canvas.clipRect(
            contentLeft,
            // Вверх с запасом в высоту поля: подпись всплывает выше рамки,
            // и прямоугольник по границам узла срезал бы ей макушку.
            (top - height).toFloat(),
            contentRight,
            bottom.toFloat(),
        )

        // Подпись: едет от места первой строки значения к верхней рамке и
        // уменьшается. У однострочного поля первая строка — по центру, у
        // многострочного — вверху под отступом.
        val restingBaseline = if (isSingleLine) {
            box.centerY() - (valuePaint.ascent() + valuePaint.descent()) / 2f
        } else {
            box.top + ui.dp(VERTICAL_PADDING_DP) - valuePaint.ascent()
        }
        val floatingBaseline = box.top - (labelPaint.ascent() + labelPaint.descent()) / 2f
        val baseline = restingBaseline + (floatingBaseline - restingBaseline) * labelProgress
        labelPaint.color = when {
            active -> ui[Role.PRIMARY]
            else -> ui[Role.ON_SURFACE_VARIANT]
        }
        canvas.drawText(label, textX, baseline, labelPaint)

        // Здесь именно [focused], а не [active]: текст перестаёт рисовать узел
        // только тогда, когда его подхватил настоящий EditText — вместе с
        // курсором. Обход табом редактор ещё не подводит, и по [active] текст
        // пропал бы с экрана вовсе.
        if (!focused && text.isNotEmpty()) {
            valuePaint.color = ui[Role.ON_SURFACE]
            if (isSingleLine) {
                // Пароль вне фокуса рисуем точками: значение тут рисует узел, а
                // не редактор, и без маски оно светилось бы открытым текстом.
                // Глазок снимает маску — тогда показываем как есть.
                val masked = password && !passwordVisible
                val shown = if (masked) MASK.repeat(text.length) else text.toString()
                canvas.drawText(
                    shown,
                    textX,
                    box.centerY() - (valuePaint.ascent() + valuePaint.descent()) / 2f,
                    valuePaint,
                )
            } else {
                // Многострочное значение переносим по словам: [StaticLayout]
                // разбивает раз при смене текста или ширины, а не каждый кадр.
                val layout = valueLayout(maxOf(0, (contentRight - contentLeft).toInt()))
                val save = canvas.save()
                canvas.translate(contentLeft, box.top + ui.dp(VERTICAL_PADDING_DP))
                layout.draw(canvas)
                canvas.restoreToCount(save)
            }
        }
        canvas.restoreToCount(clip)

        // Глазок — поверх, вне отсечения текста. Открытый глаз предлагает
        // показать, перечёркнутый — снова скрыть.
        if (password) {
            val eyeCenterX = if (rtl) box.left + trailingInset / 2f else box.right - trailingInset / 2f
            eyeBounds.set(eyeCenterX - trailingInset / 2f, box.top, eyeCenterX + trailingInset / 2f, box.bottom)
            val iconSize = ui.dp(EYE_ICON_DP)
            val glyph = if (passwordVisible) Icons.VISIBILITY_OFF else Icons.VISIBILITY
            GlyphCache.draw(
                canvas, glyph,
                eyeCenterX - iconSize / 2f, box.centerY() - iconSize / 2f,
                iconSize, ui[Role.ON_SURFACE_VARIANT], ui.paint,
            )
        }
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return contains(event.x, event.y)
            MotionEvent.ACTION_UP -> {
                // Тап по глазку только переключает маскировку и не открывает ввод.
                if (password && eyeBounds.contains(event.x, event.y)) {
                    passwordVisible = !passwordVisible
                    // Если поле в фокусе — редактор перечитает тип и покажет/скроет.
                    ui.refreshEditor()
                    ui.invalidate()
                    return true
                }
                if (contains(event.x, event.y)) {
                    ui.requestEdit(this)
                    return true
                }
            }
        }
        return false
    }

    // ------------------------------------------------------------ анимация

    private fun updateLabelTarget(animated: Boolean) {
        val target = if (active || text.isNotEmpty()) 1f else 0f
        if (labelProgress == target) return
        if (!animated) {
            labelProgress = target
            animating = false
            return
        }
        animatingFrom = labelProgress
        animationStart = AnimationUtils.currentAnimationTimeMillis()
        animating = true
    }

    private fun advanceAnimation(ui: UiContext) {
        if (!animating) return
        val target = if (active || text.isNotEmpty()) 1f else 0f
        val elapsed = AnimationUtils.currentAnimationTimeMillis() - animationStart
        val fraction = (elapsed.toFloat() / Motion.DURATION_SHORT_4).coerceIn(0f, 1f)
        val eased = Motion.standard.getInterpolation(fraction)
        labelProgress = animatingFrom + (target - animatingFrom) * eased
        if (fraction >= 1f) {
            labelProgress = target
            animating = false
        } else {
            ui.requestFrame()
        }
    }

    private fun configureValuePaint(ui: UiContext) {
        valuePaint.textSize = ui.sp(TextStyle.BODY_LARGE.sizeSp)
        valuePaint.typeface = ui.regular
        // Выравнивание кисти, а не пересчёт координаты: ширину строки иначе
        // пришлось бы мерить на каждом кадре.
        valuePaint.textAlign = horizontalAlign
    }

    private fun configureLabelPaint(ui: UiContext) {
        val large = ui.sp(TextStyle.BODY_LARGE.sizeSp)
        val small = ui.sp(TextStyle.BODY_SMALL.sizeSp)
        labelPaint.textSize = large + (small - large) * labelProgress
        labelPaint.typeface = ui.regular
        labelPaint.textAlign = horizontalAlign
    }

    private val horizontalAlign: Paint.Align
        get() = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT

    // -------------------------------------------------------- TextEditable

    /**
     * Область редактора между отступами. Со стороны глазка отступ шире, чтобы
     * настоящий `EditText` не заезжал под иконку; в RTL эта сторона — левая.
     * Текст внутри выравнивает сам `EditText`: хост ставит ему `Gravity.START`,
     * а она разрешается по направлению вёрстки.
     */
    override fun editorBounds(out: Rect) {
        val trailing = if (password) eyeInset else editorInset
        // У многострочного поля редактор начинается от верхнего отступа, а не
        // от кромки: так первая строка живого редактора встаёт ровно туда, где
        // узел рисовал значение в покое, и текст не подскакивает при входе.
        val editorTop = if (isSingleLine) top else top + verticalInset
        val editorBottom = if (isSingleLine) bottom else bottom - verticalInset
        if (rtl) {
            out.set(left + trailing, editorTop, right - editorInset, editorBottom)
        } else {
            out.set(left + editorInset, editorTop, right - trailing, editorBottom)
        }
    }

    private var editorInset = 0
    private var eyeInset = 0
    private var verticalInset = 0

    override val editorTextSizePx: Float get() = valuePaint.textSize

    override var editorTextColor: Int = 0
        private set

    override val editorTypeface: Typeface get() = valuePaint.typeface ?: Typeface.DEFAULT

    override fun onEditorTextChanged(value: CharSequence) {
        text = value
        onTextChange?.invoke(value.toString())
    }

    override fun onEditorFocusChanged(focused: Boolean) {
        if (this.focused == focused) return
        this.focused = focused
        updateLabelTarget(animated = true)
    }

    override val isPasswordField: Boolean get() = password && !passwordVisible

    /** Кнопка действия («Готово», «Дальше») завершает ввод и зовёт [onAction]. */
    override fun onEditorAction(): Boolean {
        onAction?.invoke()
        return true
    }

    override fun prepareEditor(ui: UiContext) {
        editorInset = ui.dp(PADDING_DP).toInt()
        eyeInset = ui.dp(EYE_TOUCH_DP).toInt()
        verticalInset = ui.dp(VERTICAL_PADDING_DP).toInt()
        editorTextColor = ui[Role.ON_SURFACE]
        configureValuePaint(ui)
    }

    // ---------------------------------------------------------- доступность

    override val accessibilityLabel: CharSequence get() = label

    override val accessibilityClassName: String get() = ClassNames.EDIT_TEXT

    override val isAccessibilityClickable: Boolean get() = true

    override val accessibilityStateDescription: CharSequence?
        get() = when {
            text.isEmpty() -> null
            // Пароль под маской не зачитываем вслух — иначе TalkBack произнёс
            // бы настоящие символы. Что это поле пароля, сервис доступности
            // берёт из inputType редактора.
            isPasswordField -> null
            else -> text
        }

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        ui.requestEdit(this)
        return true
    }

    private companion object {
        const val HEIGHT_DP = 56f
        const val PADDING_DP = 16f

        /** Отступ сверху и снизу у многострочного поля — до первой и после последней строки. */
        const val VERTICAL_PADDING_DP = 16f
        const val STROKE_DP = 1f
        const val STROKE_FOCUSED_DP = 2f
        const val NOTCH_PADDING_DP = 4f

        /** Зона касания глазка и размер его иконки, как у trailing-иконки M3. */
        const val EYE_TOUCH_DP = 48f
        const val EYE_ICON_DP = 24f

        /** Точка-маска пароля вне фокуса — та же, что рисует `EditText`. */
        const val MASK = "•"
    }
}
