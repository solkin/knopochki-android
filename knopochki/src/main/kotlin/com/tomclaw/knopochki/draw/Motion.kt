package com.tomclaw.knopochki.draw

import android.graphics.Path
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator

/**
 * Токены движения Material 3.
 *
 * Кривые задаются штатным [PathInterpolator] — тем же классом, которым
 * пользуется платформа, поэтому ощущение движения совпадает с системным.
 */
object Motion {

    const val DURATION_SHORT_1 = 50L
    const val DURATION_SHORT_2 = 100L
    const val DURATION_SHORT_3 = 150L
    const val DURATION_SHORT_4 = 200L
    const val DURATION_MEDIUM_1 = 250L
    const val DURATION_MEDIUM_2 = 300L
    const val DURATION_MEDIUM_3 = 350L
    const val DURATION_MEDIUM_4 = 400L
    const val DURATION_LONG_1 = 450L
    const val DURATION_LONG_2 = 500L
    const val DURATION_LONG_3 = 550L
    const val DURATION_LONG_4 = 600L

    val standard: Interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
    val standardAccelerate: Interpolator = PathInterpolator(0.3f, 0f, 1f, 1f)
    val standardDecelerate: Interpolator = PathInterpolator(0f, 0f, 0f, 1f)

    val emphasizedDecelerate: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccelerate: Interpolator = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    /**
     * Emphasized — двухсегментная кривая, одним кубическим безье не выражается.
     * Контрольные точки стоит сверить с актуальной спецификацией: на глаз
     * характер верный (медленный старт, резкий разгон, мягкое торможение),
     * но за точность цифр до третьего знака не поручусь.
     */
    val emphasized: Interpolator = PathInterpolator(
        Path().apply {
            moveTo(0f, 0f)
            cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
            cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
        }
    )
}
