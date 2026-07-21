package com.tomclaw.knopochki.demo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.tomclaw.knopochki.draw.Elevation

/**
 * Замерочный стенд: настоящая тень платформы против нашей.
 *
 * Слева — обычная `View` с `elevation`, тень которой рисует система.
 * Справа — тот же силуэт, нарисованный [Elevation]. Геометрия, размер,
 * скругление, цвет плашки и фон совпадают, поэтому разницу в плотности
 * можно снять прямо со скриншота.
 *
 * Экран временный, нужен только для сверки.
 */
class ShadowCompareActivity : Activity() {

    private val backgroundColor = 0xFFEFECF4.toInt()
    private val pillColor = 0xFFF7F2FA.toInt()

    /** Уровни M3 и соответствующие им высоты платформы, в dp. */
    private val levels = intArrayOf(1, 2, 3)
    private val elevationsDp = floatArrayOf(1f, 3f, 6f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val root = FrameLayout(this)
        root.setBackgroundColor(backgroundColor)

        val pillWidth = (140 * density).toInt()
        val pillHeight = (40 * density).toInt()
        val stepY = (110 * density).toInt()
        val firstY = (80 * density).toInt()
        val nativeX = (24 * density).toInt()

        for (index in elevationsDp.indices) {
            val native = View(this)
            native.background = GradientDrawable().apply {
                setColor(pillColor)
                cornerRadius = pillHeight / 2f
            }
            native.outlineProvider = ViewOutlineProviderBackground
            native.elevation = elevationsDp[index] * density
            val params = FrameLayout.LayoutParams(pillWidth, pillHeight)
            params.leftMargin = nativeX
            params.topMargin = firstY + stepY * index
            root.addView(native, params)
        }

        val ours = OursView(this, pillWidth, pillHeight, firstY, stepY)
        root.addView(
            ours,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
    }

    private object ViewOutlineProviderBackground : android.view.ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) {
            view.background.getOutline(outline)
        }
    }

    /** Рисует наши тени в правой половине, ровно на тех же высотах. */
    private inner class OursView(
        context: Context,
        private val pillWidth: Int,
        private val pillHeight: Int,
        private val firstY: Int,
        private val stepY: Int,
    ) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val density = resources.displayMetrics.density

        override fun onDraw(canvas: Canvas) {
            val left = width - pillWidth - (24 * density)
            for (index in levels.indices) {
                val top = (firstY + stepY * index).toFloat()
                bounds.set(left, top, left + pillWidth, top + pillHeight)
                Elevation.draw(
                    canvas = canvas,
                    bounds = bounds,
                    cornerPx = pillHeight / 2f,
                    level = levels[index],
                    shadowColor = Color.BLACK,
                    density = density,
                    paint = paint,
                )
                paint.reset()
                paint.isAntiAlias = true
                paint.color = pillColor
                canvas.drawRoundRect(bounds, pillHeight / 2f, pillHeight / 2f, paint)
            }
        }
    }
}
