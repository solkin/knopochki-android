package com.tomclaw.knopochki.demo

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.tomclaw.knopochki.draw.Ripple

/**
 * Замерочный стенд: штатный ripple платформы против нашего.
 *
 * Сверху — обычная `View` с [RippleDrawable], снизу — тот же прямоугольник,
 * по которому работает наш [Ripple]. Размер, подложка и цвет отклика
 * совпадают.
 *
 * Главное здесь — оба отклика запускает **одно** касание, и запускает их в
 * одинаковой точке своего прямоугольника. Иначе сверять нечего: снимок
 * экрана приходит с задержкой в полторы-две сотни миллисекунд, разброс у
 * неё того же порядка, что и сама разница, которую ищем. Два отдельных
 * нажатия дают два несопоставимых отсчёта времени, а один кадр с обеими
 * половинами сравнивает их между собой без всяких часов.
 *
 * Цвет обоим задан один и тот же — чёрный в десять процентов, слой нажатия
 * M3. Наш [Ripple] накладывает эту долю сам, поэтому платформе она отдана
 * уже в составе цвета.
 *
 * Экран временный, нужен только для сверки.
 */
class RippleProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFFFFFFFF.toInt())

        val boxWidth = (328 * density).toInt()
        val boxHeight = (72 * density).toInt()
        val left = (16 * density).toInt()
        val platformTop = (80 * density).toInt()
        val oursTop = (240 * density).toInt()

        val platform = View(this)
        platform.background = RippleDrawable(
            ColorStateList.valueOf(RIPPLE_COLOR),
            ColorDrawable(BOX_COLOR),
            null,
        )
        root.addView(
            platform,
            FrameLayout.LayoutParams(boxWidth, boxHeight).apply {
                leftMargin = left
                topMargin = platformTop
            },
        )

        // Наш слой лежит поверх всего и ловит касание за обоих: штатной
        // `View` для отклика нужен свой `setPressed`, и раздать его проще
        // отсюда, чем поднимать событие через контейнер.
        val ours = OursView(
            context = this,
            box = RectF(
                left.toFloat(), oursTop.toFloat(),
                (left + boxWidth).toFloat(), (oursTop + boxHeight).toFloat(),
            ),
            platform = platform,
            platformOffsetY = (oursTop - platformTop).toFloat(),
        )
        root.addView(
            ours,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
    }

    private class OursView(
        context: Context,
        private val box: RectF,
        private val platform: View,
        private val platformOffsetY: Float,
    ) : View(context) {

        private val ripple = Ripple()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Точка внутри нашей коробки один в один переносится в
            // платформенную — она ровно такая же и стоит строго выше.
            val x = event.x
            val y = event.y
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    ripple.press(x, y, box)
                    platform.drawableHotspotChanged(x - box.left, y - platformOffsetY - box.top)
                    platform.isPressed = true
                }

                MotionEvent.ACTION_UP -> {
                    ripple.release()
                    platform.isPressed = false
                }

                MotionEvent.ACTION_CANCEL -> {
                    ripple.cancel()
                    platform.isPressed = false
                }
            }
            invalidate()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            paint.reset()
            paint.isAntiAlias = true
            paint.color = BOX_COLOR
            canvas.drawRect(box, paint)
            // Наш узел сам берёт долю нажатия от цвета содержимого, поэтому
            // сюда идёт непрозрачный чёрный, а не готовые десять процентов.
            if (ripple.draw(canvas, box, 0f, 0xFF000000.toInt(), paint)) invalidate()
        }
    }

    private companion object {
        const val BOX_COLOR = 0xFFE8E8E8.toInt()

        /** Слой нажатия M3: чёрный, десять процентов. */
        const val RIPPLE_COLOR = 0x1A000000
    }
}
