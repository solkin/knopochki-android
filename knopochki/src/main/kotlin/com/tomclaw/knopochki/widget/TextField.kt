package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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

/** Вариант поля ввода M3. */
enum class TextFieldStyle {

    /** Рамка по периметру и вырез под всплывшей подписью. */
    OUTLINED,

    /**
     * Заливка со скруглением сверху и подчёркивающей линией снизу.
     *
     * Вариант M3 по умолчанию — и по спецификации, и в теме Material,
     * где `textInputStyle` указывает именно на него.
     */
    FILLED,
}

/**
 * Поле ввода Material 3 — outlined и filled.
 *
 * Обрамление, плавающую подпись и вырез в рамке рисует узел; сам текст,
 * курсор и выделение — настоящий системный `EditText`, который хост
 * подводит вплотную (см. [TextEditable]).
 *
 * Разделение именно такое, потому что нарисовать рамку легко, а
 * воспроизвести автозамену, ручки выделения, буфер обмена и подсказки
 * клавиатуры — нет. В TCUILite поле открывало модальный `TextBox` на
 * весь экран; здесь ввод происходит на месте.
 *
 * **Вертикаль у вариантов разная, и это не украшение.** У outlined значение
 * стоит по центру рамки, а подпись всплывает на неё сверху, в вырез. У
 * filled вырезать нечего: подпись всплывает внутрь контейнера, и место ей
 * освобождает само значение — оно опущено ниже центра. Отсюда три опорные
 * величины, снятые с настоящего `TextInputLayout` (см. [PADDING_TOP_DP],
 * [COLLAPSED_TOP_DP]), а не выведенные из «полвысоты».
 */
class TextField(
    val label: String,
    text: String = "",
    val style: TextFieldStyle = TextFieldStyle.OUTLINED,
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

    /**
     * Контур заливки filled-поля: скругление только сверху.
     *
     * Отдельным путём, а не двумя `drawRoundRect`: у прямоугольника с
     * разными радиусами по углам штатного вызова нет, а склейка из двух
     * фигур оставляет шов по стыку — на сплошной заливке он виден.
     */
    private val fillPath = Path()

    /** Радиусы углов заливки: по два числа на угол, по часовой от левого верхнего. */
    private val fillRadii = FloatArray(8)

    /**
     * Метрики шрифта, переиспользуемые между кадрами.
     *
     * `paint.fontMetrics` создаёт объект на каждое обращение, а вертикаль
     * filled-поля считается по `top`/`bottom` — тем самым резерву под
     * выносные, который платформенный `TextView` закладывает через
     * `includeFontPadding`. Без него базовая линия значения уезжает на два
     * пикселя вверх относительно оригинала.
     */
    private val metrics = Paint.FontMetrics()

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

        if (style == TextFieldStyle.FILLED) {
            drawFilledContainer(canvas, ui, corner, stroke, outline)
        } else {
            val half = stroke / 2f
            notch.set(box.left + half, box.top + half, box.right - half, box.bottom - half)
            canvas.drawRoundRect(notch, corner, corner, ui.stroke(outline, stroke))
        }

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
        // цветом контейнера, иначе подпись ляжет поверх рамки. У filled
        // рамки нет вовсе — резать нечего, подпись всплывает внутрь.
        if (floating && style == TextFieldStyle.OUTLINED) {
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

        // Подпись едет от места, где её застаёт покой, к своему верхнему
        // положению и по дороге уменьшается. Оба конца зависят от варианта:
        // у outlined подпись всплывает на рамку, у filled — внутрь заливки.
        val restingBaseline = restingLabelBaseline(ui)
        val floatingBaseline = if (style == TextFieldStyle.FILLED) {
            // Внутри контейнера, под верхней кромкой. Отсчёт от подъёма строки
            // (`ascent`), а не от полной высоты с резервом под выносные:
            // именно так ставит всплывшую подпись `CollapsingTextHelper`.
            box.top + ui.dp(COLLAPSED_TOP_DP) - labelPaint.ascent()
        } else {
            box.top - (labelPaint.ascent() + labelPaint.descent()) / 2f
        }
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
                canvas.drawText(shown, textX, valueBaseline(ui), valuePaint)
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

    /**
     * Базовая линия значения в однострочном поле.
     *
     * У outlined значение стоит по центру рамки. У filled — ниже: сверху
     * отведено место под всплывшую подпись, и отсчёт идёт от [PADDING_TOP_DP]
     * вниз на полную высоту строки с резервом под выносные (`top`), ровно
     * как у `TextView` с включённым `includeFontPadding`. По центру значение
     * у filled не стоит никогда, даже когда подпись ещё не всплыла.
     */
    private fun valueBaseline(ui: UiContext): Float {
        if (style != TextFieldStyle.FILLED) {
            return box.centerY() - (valuePaint.ascent() + valuePaint.descent()) / 2f
        }
        valuePaint.getFontMetrics(metrics)
        return box.top + ui.dp(PADDING_TOP_DP) - metrics.top
    }

    /**
     * Куда встаёт подпись, пока не всплыла.
     *
     * У outlined и у однострочного filled это разные места, и подменить одно
     * другим нельзя: у outlined подпись обязана лечь ровно на будущее
     * значение, иначе при вводе текст прыгнет из-под неё, а у filled она
     * стоит по центру контейнера — там, где значения не будет никогда.
     * Так и в оригинале: filled-поле разводит покой подписи и место
     * значения намеренно, освобождая ей верх.
     */
    private fun restingLabelBaseline(ui: UiContext): Float = when {
        !isSingleLine -> box.top + ui.dp(VERTICAL_PADDING_DP) - valuePaint.ascent()
        style == TextFieldStyle.FILLED ->
            (box.top + box.bottom - ui.dp(STROKE_DP)) / 2f -
                (labelPaint.ascent() + labelPaint.descent()) / 2f

        else -> box.centerY() - (valuePaint.ascent() + valuePaint.descent()) / 2f
    }

    /**
     * Заливка filled-поля и подчёркивающая линия под ней.
     *
     * Скругление только сверху: снизу его съедает активная линия, и
     * закруглённые нижние углы отрезали бы ей концы. Линия рисуется
     * прямоугольником по нижней кромке, а не обводкой — обводка легла бы
     * по всему периметру.
     */
    private fun drawFilledContainer(
        canvas: Canvas,
        ui: UiContext,
        corner: Float,
        stroke: Float,
        outline: Int,
    ) {
        fillRadii[0] = corner
        fillRadii[1] = corner
        fillRadii[2] = corner
        fillRadii[3] = corner
        fillRadii[4] = 0f
        fillRadii[5] = 0f
        fillRadii[6] = 0f
        fillRadii[7] = 0f
        fillPath.reset()
        fillPath.addRoundRect(box, fillRadii, Path.Direction.CW)
        canvas.drawPath(fillPath, ui.fillRole(Role.SURFACE_CONTAINER_HIGHEST))

        notch.set(box.left, box.bottom - stroke, box.right, box.bottom)
        canvas.drawRect(notch, ui.fill(outline))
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
        TextStyle.BODY_LARGE.applyTo(valuePaint, ui)
        // Выравнивание кисти, а не пересчёт координаты: ширину строки иначе
        // пришлось бы мерить на каждом кадре.
        valuePaint.textAlign = horizontalAlign
    }

    /**
     * Кисть подписи: кегль и разрядка едут вместе с всплытием.
     *
     * [TextStyle.applyTo] сюда не годится — у подписи нет одной роли, она
     * на полпути между двумя. Поэтому и размер, и разрядка берутся
     * интерполяцией: разрядка у мелкой роли заметно крупнее, и оставить её
     * от одного конца значило бы, что подпись на лету меняет ширину рывком.
     */
    private fun configureLabelPaint(ui: UiContext) {
        val large = ui.sp(TextStyle.BODY_LARGE.sizeSp)
        val small = ui.sp(TextStyle.BODY_SMALL.sizeSp)
        labelPaint.textSize = large + (small - large) * labelProgress
        labelPaint.letterSpacing = TextStyle.BODY_LARGE.letterSpacing +
            (TextStyle.BODY_SMALL.letterSpacing - TextStyle.BODY_LARGE.letterSpacing) * labelProgress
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
        //
        // У filled-поля область не по границам узла, а ровно по строке
        // значения. Редактор центрирует текст в том, что ему выдали, и на
        // полной высоте поставил бы его посередине — то есть выше, чем
        // рисовал узел, и текст подскочил бы при входе в поле.
        val editorTop = when {
            !isSingleLine -> top + verticalInset
            style == TextFieldStyle.FILLED -> top + paddingTopInset
            else -> top
        }
        val editorBottom = when {
            !isSingleLine -> bottom - verticalInset
            style == TextFieldStyle.FILLED -> top + paddingTopInset + valueLineHeight
            else -> bottom
        }
        if (rtl) {
            out.set(left + trailing, editorTop, right - editorInset, editorBottom)
        } else {
            out.set(left + editorInset, editorTop, right - trailing, editorBottom)
        }
    }

    private var editorInset = 0
    private var eyeInset = 0
    private var verticalInset = 0

    /** Отступ до строки значения у filled и полная высота этой строки. */
    private var paddingTopInset = 0
    private var valueLineHeight = 0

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
        paddingTopInset = ui.dp(PADDING_TOP_DP).toInt()
        // Высота строки с резервом под выносные — та же, по которой узел
        // считает базовую линию значения. Совпадение здесь и означает, что
        // текст не сдвинется, когда его подхватит настоящий редактор.
        valuePaint.getFontMetrics(metrics)
        valueLineHeight = (metrics.bottom - metrics.top).toInt()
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

        /**
         * Отступ сверху до строки значения у filled-поля — `paddingTop`
         * его `TextInputEditText`. Вместе со всплывшей подписью,
         * занимающей верх, из него и складывается высота в 56dp.
         */
        const val PADDING_TOP_DP = 24f

        /** Верх строки всплывшей подписи — `boxCollapsedPaddingTop`. */
        const val COLLAPSED_TOP_DP = 10f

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
