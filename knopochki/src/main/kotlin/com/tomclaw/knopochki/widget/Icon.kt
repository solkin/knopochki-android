package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Path
import android.view.View
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Иконка заданного размера, окрашенная ролью.
 *
 * Размер фиксированный и не тянется: иконка — глиф, и растянутая по ширине
 * контейнера она выглядит поломкой вёрстки, а не решением. Выданную площадь
 * узел не занимает, а центрируется в ней — в ряду это ничего не меняет, а в
 * колонке даёт единственное осмысленное поведение.
 *
 * Цвет задаётся ролью, а не числом: иконка обязана пережить смену скина
 * вместе со всем остальным. Роль [Role.ON_SURFACE] по умолчанию — та же,
 * что у обычного текста.
 *
 * Контур берётся из кэша один раз на разметке. В [draw] не остаётся ни
 * разбора строки, ни поиска по кэшу, ни одной аллокации.
 */
class Icon(
    icon: Glyph,
    sizeDp: Float = 24f,
    role: Int = Role.ON_SURFACE,
) : Node() {

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var path: Path? = null
    private var sizePx = 0f
    private var iconLeft = 0f
    private var iconTop = 0f

    var icon: Glyph = icon
        set(value) {
            if (field === value) return
            field = value
            // Размер от иконки не зависит, поэтому разметку трогать незачем —
            // достаточно взять другой контур и перерисоваться.
            resolvePath()
            host?.invalidate()
        }

    var sizeDp: Float = sizeDp
        set(value) {
            if (field == value) return
            field = value
            host?.requestLayout()
            host?.invalidate()
        }

    var role: Int = role
        set(value) {
            if (field == value) return
            field = value
            host?.invalidate()
        }

    /**
     * Подпись для TalkBack. По умолчанию её нет, и это осознанно: иконка
     * рядом с подписью — украшение, и озвучивать её значит читать одно и то
     * же дважды. Иконке, которая несёт смысл сама по себе, имя должен дать
     * хозяин.
     */
    override var accessibilityLabel: CharSequence? = null

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        sizePx = ui.dp(sizeDp)
        val intrinsic = ceil(sizePx).toInt()

        val widthSize = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> widthSize
            View.MeasureSpec.AT_MOST -> minOf(widthSize, intrinsic)
            else -> intrinsic
        }
        val heightSize = View.MeasureSpec.getSize(heightSpec)
        val height = when (View.MeasureSpec.getMode(heightSpec)) {
            View.MeasureSpec.EXACTLY -> heightSize
            View.MeasureSpec.AT_MOST -> minOf(heightSize, intrinsic)
            else -> intrinsic
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        iconLeft = l + (width - sizePx) / 2f
        iconTop = t + (height - sizePx) / 2f
        resolvePath()
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val ready = path ?: return
        GlyphCache.draw(canvas, ready, iconLeft, iconTop, ui[role], ui.paint)
    }

    /** До первого измерения размер неизвестен, и брать из кэша нечего. */
    private fun resolvePath() {
        if (sizePx <= 0f) return
        path = GlyphCache.path(icon, sizePx)
    }
}
