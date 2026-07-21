package com.tomclaw.knopochki.draw

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.tomclaw.knopochki.theme.ColorMath

/**
 * Слои состояния Material 3: полупрозрачная плёнка «контентного» цвета
 * поверх компонента при наведении, фокусе, нажатии и перетаскивании.
 *
 * Это половина ощущения нативности — без них интерфейс выглядит мёртвым,
 * даже если цвета и формы верные.
 */
object StateLayer {

    const val HOVER = 0.08f
    const val FOCUS = 0.10f
    const val PRESSED = 0.10f
    const val DRAGGED = 0.16f

    fun draw(
        canvas: Canvas,
        bounds: RectF,
        cornerPx: Float,
        contentColor: Int,
        alpha: Float,
        paint: Paint,
    ) {
        if (alpha <= 0f) return
        paint.reset()
        paint.isAntiAlias = true
        paint.color = ColorMath.withAlpha(contentColor, alpha)
        canvas.drawRoundRect(bounds, cornerPx, cornerPx, paint)
    }
}
