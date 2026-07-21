package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Текст.
 *
 * Разметку делает штатный [StaticLayout] — свой перенос строк не пишем
 * принципиально: в TCUILite `StringUtil.wrapText` наращивал подстроку по
 * символу и звал `stringWidth` на каждом шаге, а на Android это вдобавок
 * развалило бы эмодзи, RTL и сложные письменности.
 *
 * Layout пересобирается только при смене текста, стиля или ширины.
 * Цвет менять можно свободно: [StaticLayout] рисует той же кистью,
 * которую ему дали, поэтому морфинг темы не требует пересборки.
 *
 * [maxLines] обрезает по числу строк, [ellipsize] дорисовывает многоточие у
 * последней. И то и другое считает сам [StaticLayout] — как и `TextView`,
 * так что перенос, эмодзи и RTL остаются платформенными.
 */
class Text(
    text: CharSequence,
    style: TextStyle = TextStyle.BODY_LARGE,
    var role: Int = Role.ON_SURFACE,
    align: TextAlign = TextAlign.START,
    private val maxLines: Int = Int.MAX_VALUE,
    private val ellipsize: Boolean = false,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private var layout: StaticLayout? = null
    private var builtWidth = -1
    /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
    private var builtTextScale = 0f

    /**
     * Контекст запоминается на measure: смена текста из кода должна
     * приводить к переизмерению, а контекст в узел иначе не попадает —
     * он приходит только аргументом measure/layout/draw.
     */
    private var host: UiContext? = null

    var text: CharSequence = text
        set(value) {
            if (field == value) return
            field = value
            layout = null
            host?.requestLayout()
        }

    var style: TextStyle = style
        set(value) {
            if (field == value) return
            field = value
            layout = null
            host?.requestLayout()
        }

    /** Выравнивание вшито в готовый layout — смена требует пересборки. */
    var align: TextAlign = align
        set(value) {
            if (field == value) return
            field = value
            layout = null
            host?.requestLayout()
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val size = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            else -> {
                configurePaint(ui)
                val desired = ceil(Layout.getDesiredWidth(text, paint)).toInt()
                if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.AT_MOST) {
                    minOf(size, desired)
                } else {
                    desired
                }
            }
        }
        ensureLayout(ui, width)
        setMeasured(width, layout?.height ?: 0)
    }

    private fun configurePaint(ui: UiContext) {
        paint.textSize = ui.sp(style.sizeSp)
        paint.typeface = if (style.isMedium) ui.medium else ui.regular
    }

    private fun ensureLayout(ui: UiContext, width: Int) {
        if (layout != null && builtWidth == width && builtTextScale == ui.textScale) return

        configurePaint(ui)

        // M3 задаёт межстрочное расстояние явно, шрифтовое — добираем добавкой.
        val extra = (ui.sp(style.lineHeightSp) - paint.fontSpacing).coerceAtLeast(0f)

        val builder = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width)
            .setAlignment(
                when (align) {
                    TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TextAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                }
            )
            .setLineSpacing(extra, 1f)
            .setIncludePad(false)
        // Многоточие имеет смысл только с пределом строк: без него текст
        // просто переносится и обрезать нечего.
        if (maxLines != Int.MAX_VALUE) builder.setMaxLines(maxLines)
        if (ellipsize) builder.setEllipsize(TextUtils.TruncateAt.END)
        layout = builder.build()

        builtWidth = width
        builtTextScale = ui.textScale
    }

    /** Статический текст тоже должен читаться скринридером. */
    override val accessibilityLabel: CharSequence get() = text

    override val accessibilityClassName: String get() = ClassNames.TEXT

    override fun draw(canvas: Canvas, ui: UiContext) {
        val text = layout ?: return
        paint.color = ui[role]
        val save = canvas.save()
        canvas.translate(left.toFloat(), top.toFloat())
        text.draw(canvas)
        canvas.restoreToCount(save)
    }
}
