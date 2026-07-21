package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.ImeAction
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.TextEditable
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Строка поиска M3, пристыкованный (docked) вид.
 *
 * Полноэкранного режима у неё нет намеренно: раскрытие на весь экран — это
 * уже отдельный экран с подсказками и историей запросов, и жить он должен в
 * навигации приложения, а не внутри одного узла.
 *
 * Ввод отдан настоящему [android.widget.EditText], который хост подводит
 * вплотную (см. [TextEditable]). Своего курсора, выделения и связи с
 * клавиатурой строка не изобретает: именно по ним «ненативность» видна
 * сразу — теряются автозамена, ручки выделения, буфер обмена и голосовой
 * ввод. Пока строка в фокусе, текст рисует редактор, а узел — только
 * контейнер, иконки и подсказку.
 *
 * Подсказка остаётся видимой и в фокусе, пока строка пуста: у поиска нет
 * плавающей подписи, которая объяснила бы, что тут ищут, и пустая строка с
 * курсором ничего пользователю не говорит.
 */
class SearchBar(
    private val hint: String,
    var onQueryChange: ((String) -> Unit)? = null,
    var onSubmit: ((String) -> Unit)? = null,
) : Node(), TextEditable {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val metrics = Paint.FontMetrics()
    private val bounds = RectF()
    private val clearBounds = RectF()
    private val clearRipple = Ripple()

    /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
    override fun onRecycled() {
        super.onRecycled()
        clearRipple.reset()
        clearPressed = false
    }

    /** Контекст с последнего measure — сеттеру нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    /** Строка под системным редактором: текст в кадре рисует не она. */
    private var editing = false

    private var searchPath: Path? = null
    private var clearPath: Path? = null

    private var paddingPx = 0f
    private var iconSizePx = 0f
    private var touchSizePx = 0f

    private var leadingLeft = 0f
    private var trailingLeft = 0f
    private var iconTop = 0f

    private var textLeft = 0f
    private var textRight = 0f
    private var textX = 0f
    private var baseline = 0f

    private var hintDisplay: CharSequence = hint
    private var valueDisplay: CharSequence = ""

    /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var measuredTextScale = 0f

    private var clearPressed = false

    /**
     * Текущий запрос. Присваивание из кода обработчик [onQueryChange] не
     * дёргает: тот означает «пользователь поменял», и хост, который сам же
     * выставил значение, получил бы эхо собственной правки.
     */
    var query: String = ""
        set(value) {
            if (field == value) return
            field = value
            // Подрезка обновляется здесь, а не в кадре: разметки при вводе
            // не случается, и ждать её значило бы рисовать прежнюю строку.
            refreshValue()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /** Канал системного редактора; наружу тот же запрос под своим именем. */
    override var text: CharSequence
        get() = query
        set(value) {
            query = value.toString()
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        paddingPx = ui.dp(PADDING_DP)
        iconSizePx = ui.dp(ICON_DP)
        touchSizePx = ui.dp(TOUCH_SIZE_DP)
        if (measuredTextScale != ui.textScale) {
            configurePaint(ui)
            measuredTextScale = ui.textScale
        }
        // Контуры берутся один раз на измерении: обращение к кэшу упаковывает
        // ключ в java.lang.Long, а это аллокация — в кадре ей не место.
        searchPath = GlyphCache.path(Icons.SEARCH, iconSizePx)
        clearPath = GlyphCache.path(Icons.CLOSE, iconSizePx)

        // Своей ширины у строки поиска нет: она тянется во всю выданную,
        // как и любая шапка экрана.
        setMeasured(
            maxOf(0, View.MeasureSpec.getSize(widthSpec)),
            ceil(ui.dp(HEIGHT_DP)).toInt(),
        )
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())

        // Иконка поиска — у начала строки, кнопка очистки — у конца; в RTL
        // это те же отступы от зеркальных краёв.
        leadingLeft = if (rtl) r - paddingPx - iconSizePx else l + paddingPx
        trailingLeft = if (rtl) l + paddingPx else r - paddingPx - iconSizePx
        iconTop = bounds.centerY() - iconSizePx / 2f

        // Нажимаемая область очистки больше самой картинки: 48dp — минимум
        // под палец, и урезать его до размера иконки нельзя.
        val clearCenter = trailingLeft + iconSizePx / 2f
        clearBounds.set(
            clearCenter - touchSizePx / 2f,
            bounds.centerY() - touchSizePx / 2f,
            clearCenter + touchSizePx / 2f,
            bounds.centerY() + touchSizePx / 2f,
        )

        // Отступы по краям одинаковые, поэтому область текста в обеих
        // вёрстках одна и та же — меняется только край, от которого она
        // отсчитывается. Место под очистку резервируется всегда: появись
        // она только с первой буквой, строка прыгала бы при вводе.
        textLeft = l + paddingPx * 2f + iconSizePx
        textRight = r - paddingPx * 2f - iconSizePx
        textX = if (rtl) textRight else textLeft
        paint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        baseline = bounds.centerY() - (metrics.ascent + metrics.descent) / 2f

        refreshHint()
        refreshValue()
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)
        // Пристыкованная строка лежит на поверхности, а не парит над ней:
        // тень появляется только у раскрытого во весь экран варианта.
        Elevation.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = corner,
            level = ELEVATION,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.SURFACE_CONTAINER_HIGH))

        // Клавиатурный фокус — плёнка по форме самой строки: обводка по
        // границам узла не совпала бы с таблеткой.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, ui[Role.ON_SURFACE], StateLayer.FOCUS, ui.paint)
        }

        val variant = ui[Role.ON_SURFACE_VARIANT]
        val leading = searchPath
        if (leading != null) {
            GlyphCache.draw(canvas, leading, leadingLeft, iconTop, variant, ui.paint)
        }

        // Очистка показывается только когда есть что очищать: пустая строка
        // с крестиком обещает действие, которого нет.
        if (query.isNotEmpty()) {
            val clearCorner = Shape.resolve(Shape.FULL, clearBounds.height(), ui.density)
            if (clearRipple.draw(canvas, clearBounds, clearCorner, variant, ui.paint)) {
                ui.requestFrame()
            }
            val trailing = clearPath
            if (trailing != null) {
                GlyphCache.draw(canvas, trailing, trailingLeft, iconTop, variant, ui.paint)
            }
        }

        if (query.isEmpty()) {
            paint.color = variant
            canvas.drawText(hintDisplay, 0, hintDisplay.length, textX, baseline, paint)
            return
        }
        // Пока строка в фокусе, текст рисует EditText — вместе с курсором.
        if (!editing) {
            paint.color = ui[Role.ON_SURFACE]
            canvas.drawText(valueDisplay, 0, valueDisplay.length, textX, baseline, paint)
        }
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
                if (query.isNotEmpty() && clearBounds.contains(event.x, event.y)) {
                    clearRipple.press(event.x, event.y, clearBounds)
                    clearPressed = true
                    ui.requestFrame()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (clearPressed && !clearBounds.contains(event.x, event.y)) {
                    clearRipple.cancel()
                    clearPressed = false
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (clearPressed) {
                    clearPressed = false
                    clearRipple.release()
                    ui.requestFrame()
                    clear(ui)
                    return true
                }
                if (!bounds.contains(event.x, event.y)) return false
                ui.requestEdit(this)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                clearRipple.cancel()
                clearPressed = false
                return false
            }
        }
        return false
    }

    // -------------------------------------------------------- TextEditable

    /**
     * Редактор занимает ровно ту полосу, в которой узел рисует значение, —
     * между иконками. Текст внутри выравнивает сам [android.widget.EditText]:
     * хост ставит ему `Gravity.START`, а эта гравитация разрешается по
     * направлению вёрстки.
     */
    override fun editorBounds(out: Rect) {
        out.set(textLeft.toInt(), top, textRight.toInt(), bottom)
    }

    override val editorTextSizePx: Float get() = paint.textSize

    override var editorTextColor: Int = 0
        private set

    override val editorTypeface: Typeface get() = paint.typeface ?: Typeface.DEFAULT

    override fun prepareEditor(ui: UiContext) {
        editorTextColor = ui[Role.ON_SURFACE]
        configurePaint(ui)
    }

    override fun onEditorTextChanged(value: CharSequence) {
        val updated = value.toString()
        if (query == updated) return
        query = updated
        onQueryChange?.invoke(updated)
    }

    override fun onEditorFocusChanged(focused: Boolean) {
        if (editing == focused) return
        editing = focused
        host?.invalidate()
    }

    /** Клавиатура показывает «Поиск», а не перенос строки. */
    override val imeAction: ImeAction get() = ImeAction.SEARCH

    /**
     * Запрос отправляется по кнопке «Поиск» — как и ждёт рука. Уход фокуса
     * (тап мимо) поиск не запускает: это отказ, а не отправка. Пустую строку
     * не отправляем; true завершает ввод — хост прячет клавиатуру.
     */
    override fun onEditorAction(): Boolean {
        if (query.isNotEmpty()) onSubmit?.invoke(query)
        return true
    }

    // ---------------------------------------------------------- доступность

    override val accessibilityLabel: CharSequence get() = hint

    override val accessibilityClassName: String get() = ClassNames.EDIT_TEXT

    override val isAccessibilityClickable: Boolean get() = true

    override val accessibilityStateDescription: CharSequence?
        get() = if (query.isEmpty()) null else query

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        ui.requestEdit(this)
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /**
     * Очистка. Начатую правку она заканчивает, и это не упрощение.
     *
     * Хост читает текст узла в момент подведения редактора и обратного
     * канала не имеет: оставь строку в фокусе — и в `EditText` остался бы
     * прежний текст, а следующая буква вернула бы его целиком. Отцепить и
     * тут же подцепить редактор заново тоже нельзя: гашение и показ
     * клавиатуры — две независимые заявки к системе, порядок их обработки
     * не гарантирован, и строка рискует остаться в фокусе без клавиатуры,
     * из которого её уже ничем не вывести. Поэтому правка честно
     * завершается, а следующий тап начинает её заново с пустой строкой.
     */
    private fun clear(ui: UiContext) {
        if (query.isEmpty()) return
        query = ""
        onQueryChange?.invoke("")
        if (editing) ui.requestEdit(null)
        ui.invalidate()
    }

    private fun configurePaint(ui: UiContext) {
        paint.textSize = ui.sp(TextStyle.BODY_LARGE.sizeSp)
        paint.typeface = ui.regular
        paint.getFontMetrics(metrics)
    }

    private fun refreshHint() {
        val limit = textRight - textLeft
        if (limit <= 0f) return
        hintDisplay = TextUtils.ellipsize(hint, paint, limit, TextUtils.TruncateAt.END)
    }

    private fun refreshValue() {
        val limit = textRight - textLeft
        if (limit <= 0f) return
        valueDisplay = TextUtils.ellipsize(query, paint, limit, TextUtils.TruncateAt.END)
    }

    private companion object {
        const val HEIGHT_DP = 56f
        const val PADDING_DP = 16f
        const val ICON_DP = 24f

        /** Минимум под палец для кнопки очистки, а не размер её картинки. */
        const val TOUCH_SIZE_DP = 48f

        const val ELEVATION = Elevation.LEVEL_0
    }
}
