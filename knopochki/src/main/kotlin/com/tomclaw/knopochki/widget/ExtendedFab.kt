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
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Расширенная плавающая кнопка M3: иконка и подпись в одной таблетке.
 *
 * От [Fab] отличается не только шириной. Обычная кнопка — квадрат с
 * глифом, и назвать своё действие она может только через
 * [Node.accessibilityLabel]; расширенная говорит о нём прямо на экране,
 * поэтому и ставят её там, где действие неочевидно.
 *
 * Иконка здесь — [Glyph], а не строка-символ, как у [Fab]. У квадратной
 * кнопки символ строкой оправдан: «+» и «✕» покрывают почти всё, ради
 * чего её ставят, и заодно даром достаётся системный шрифт. Здесь рядом
 * стоит настоящая подпись, и глиф из шрифта уехал бы от неё по базовой
 * линии и по оптическому весу — иконка обязана быть контуром.
 *
 * **Отступы несимметричны, и это не опечатка.** С иконкой слева 16dp,
 * справа 20dp; без иконки — 20dp с обеих сторон. Так в `m3_extended_fab_*`:
 * иконка визуально тяжелее своего бокса и без поджатия слева таблетка
 * кажется съехавшей вправо.
 *
 * Ширина не опускается ниже [MIN_WIDTH_DP] и не растёт выше [MAX_WIDTH_DP]:
 * короткая подпись иначе даёт огрызок, неотличимый от обычной кнопки, а
 * длинная — полосу во весь экран. Не поместившаяся подпись подрезается
 * многоточием.
 */
class ExtendedFab(
    text: String,
    icon: Glyph? = null,
    var onClick: (() -> Unit)? = null,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val ripple = Ripple()

    /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
    override fun onRecycled() {
        super.onRecycled()
        ripple.reset()
        pressed = false
    }

    private val bounds = RectF()

    private var heightPx = 0f
    private var iconSizePx = 0f
    private var startPaddingPx = 0f
    private var endPaddingPx = 0f
    private var iconGapPx = 0f

    private var textWidth = 0f
    private var textLeft = 0f
    private var iconLeft = 0f
    private var iconTop = 0f
    private var intrinsicWidth = 0f
    private var measuredScale = 0f
    private var pressed = false

    /** Контур иконки, добытый на разметке — в кадре кэшу не место. */
    private var iconPath: Path? = null

    /** Подпись, уже подрезанная под коробку, и её ширина. */
    private var display: CharSequence = text
    private var displayWidth = 0f

    /** Ширина, под которую считалась подрезка. Ключ кэша, а не размер. */
    private var ellipsizedFor = -1f

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    var text: String = text
        set(value) {
            if (field == value) return
            field = value
            measuredScale = 0f
            ellipsizedFor = -1f
            // Ширина зависит от подписи — новой длине нужен перемер, а не кадр.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /** Иконка. Её появление и пропажа меняют ширину, а не только картинку. */
    var icon: Glyph? = icon
        set(value) {
            if (field === value) return
            field = value
            host?.requestLayout()
            host?.invalidate()
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        heightPx = ui.dp(HEIGHT_DP)
        iconSizePx = ui.dp(ICON_DP)
        iconGapPx = ui.dp(ICON_GAP_DP)
        // Слева поджато только когда слева есть иконка.
        startPaddingPx = ui.dp(if (icon != null) START_PADDING_DP else END_PADDING_DP)
        endPaddingPx = ui.dp(END_PADDING_DP)

        // Сверяемся с масштабом текста, а не с плотностью экрана: системная
        // настройка размера шрифта меняет `sp`, не трогая `density`.
        if (measuredScale != ui.textScale) {
            LABEL_STYLE.applyTo(paint, ui)
            textWidth = paint.measureText(text)
            measuredScale = ui.textScale
            ellipsizedFor = -1f
        }

        val leading = if (icon != null) iconSizePx + iconGapPx else 0f
        intrinsicWidth = (startPaddingPx + leading + textWidth + endPaddingPx)
            .coerceIn(ui.dp(MIN_WIDTH_DP), ui.dp(MAX_WIDTH_DP))

        val size = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, ceil(intrinsicWidth).toInt())
            else -> ceil(intrinsicWidth).toInt()
        }

        // Многоточие ставится здесь, а не в кадре: TextUtils.ellipsize
        // выделяет строку, а в draw аллокациям не место.
        val available = maxOf(0f, width - startPaddingPx - leading - endPaddingPx)
        if (ellipsizedFor != available) {
            display = TextUtils.ellipsize(text, paint, available, TextUtils.TruncateAt.END)
            displayWidth = paint.measureText(display, 0, display.length)
            ellipsizedFor = available
        }

        setMeasured(width, ceil(heightPx).toInt())
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        val y = t + (height - heightPx) / 2f
        bounds.set(l.toFloat(), y, r.toFloat(), y + heightPx)

        iconPath = icon?.let { GlyphCache.path(it, iconSizePx) }
        iconTop = bounds.centerY() - iconSizePx / 2f

        // Содержимое прижато к началу вёрстки, пока оно уже коробки: когда
        // подпись коротка и ширину задал минимум, пара «иконка + подпись»
        // центрируется целиком — иначе у минимальной кнопки всё съезжает
        // влево, а справа зияет пустота.
        val leading = if (icon != null) iconSizePx + iconGapPx else 0f
        val content = leading + displayWidth
        val free = bounds.width() - startPaddingPx - endPaddingPx - content
        val slack = maxOf(0f, free) / 2f

        if (rtl) {
            var edge = bounds.right - startPaddingPx - slack
            if (icon != null) {
                iconLeft = edge - iconSizePx
                edge -= iconSizePx + iconGapPx
            }
            textLeft = edge - displayWidth
            return
        }
        var edge = bounds.left + startPaddingPx + slack
        if (icon != null) {
            iconLeft = edge
            edge += iconSizePx + iconGapPx
        }
        textLeft = edge
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.LARGE, bounds.height(), ui.density)
        val content = ui[Role.ON_PRIMARY_CONTAINER]

        Elevation.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = corner,
            level = Elevation.LEVEL_3,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.PRIMARY_CONTAINER))

        // Клавиатурный фокус — подложка по всему контейнеру, той же формой,
        // что и волна. Под волной: нажатая и одновременно сфокусированная
        // кнопка в M3 показывает оба слоя, и нажатие обязано быть верхним.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, content, StateLayer.FOCUS, ui.paint)
        }

        if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
            ui.requestFrame()
        }

        iconPath?.let { path ->
            GlyphCache.draw(canvas, path, iconLeft, iconTop, content, ui.paint)
        }

        paint.color = content
        // ascent/descent отдают те же числа, а fontMetrics выделяет объект
        // на каждый кадр — правило то же, что в NavigationBar и Tabs.
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(display, 0, display.length, textLeft, baseline, paint)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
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
                }
                return pressed
            }
            MotionEvent.ACTION_UP -> {
                if (!pressed) return false
                pressed = false
                ripple.release()
                ui.requestFrame()
                onClick?.invoke()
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

    override val accessibilityLabel: CharSequence get() = text

    override val accessibilityClassName: String get() = ClassNames.BUTTON

    override val isAccessibilityClickable: Boolean get() = true

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        val action = onClick ?: return false
        action()
        return true
    }

    private companion object {
        val LABEL_STYLE = TextStyle.LABEL_LARGE

        /**
         * Размеры из ресурсов Material: `m3_comp_extended_fab_primary_container_height`,
         * `m3_extended_fab_start_padding`, `m3_extended_fab_end_padding`,
         * `m3_extended_fab_icon_padding`, `mtrl_extended_fab_min_width`.
         */
        const val HEIGHT_DP = 56f
        const val ICON_DP = 24f
        const val ICON_GAP_DP = 12f
        const val START_PADDING_DP = 16f
        const val END_PADDING_DP = 20f
        const val MIN_WIDTH_DP = 120f
        const val MAX_WIDTH_DP = 320f
    }
}
