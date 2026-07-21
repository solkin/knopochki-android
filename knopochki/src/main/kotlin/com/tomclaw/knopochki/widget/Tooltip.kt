package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Popup
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role

/**
 * Простая подсказка M3 (plain tooltip).
 *
 * Как и меню, это только содержимое всплывающего окна: позицию у якоря,
 * переворот у края экрана и раскрытие берёт на себя [Popup].
 *
 * От меню отличается ровно двумя вещами, и обе — следствие того, что
 * подсказка не элемент управления, а пояснение к чужому. Она не ловит
 * касания, и она уходит сама.
 *
 * Отсчёт до автоскрытия идёт по часам кадра. Своего таймера у узла нет, а
 * `Handler` завёл бы в движке второй источник кадров помимо
 * [UiContext.requestFrame] — тот самый, из-за которого потом ловят
 * перерисовки после отсоединения от окна. Плата известна: пока подсказка
 * висит, кадры запрашиваются подряд все полторы секунды.
 */
class Tooltip(
    private val popups: Popup,
    text: String,
) : Node() {

    /**
     * Текст рисует вложенный [Text]: длинное пояснение переносится по
     * словам, а свой перенос строк здесь писать незачем. Общую кисть из
     * [UiContext] брать нельзя — `StaticLayout` запоминает ту, что ему дали,
     * и чужой узел менял бы вид уже свёрстанного текста.
     */
    private val textNode =
        Text(text, TextStyle.BODY_SMALL, Role.INVERSE_ON_SURFACE, TextAlign.CENTER)

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттеру нужно чем-то просить разметку. */
    private var host: UiContext? = null

    private var paddingPx = 0
    private var verticalPaddingPx = 0

    /** Момент показа — от него отсчитывается автоскрытие. */
    private var shownAt = 0L

    var text: CharSequence
        get() = textNode.text
        set(value) {
            if (textNode.text == value) return
            textNode.text = value
            // Текст меняет и ширину плашки, и её озвучку — нужен полный круг.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Показать подсказку у [anchor]. Повторный вызов поверх висящей плашки
     * заводит отсчёт заново: моргать и тут же появляться она не должна.
     */
    fun showAt(anchor: Node) {
        shownAt = AnimationUtils.currentAnimationTimeMillis()
        popups.show(this, anchor)
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        paddingPx = ui.dp(PADDING_DP).toInt()
        verticalPaddingPx = ui.dp(VERTICAL_PADDING_DP).toInt()

        // Подсказка в две строки читается, в пять — уже нет: 200dp держат её
        // короткой, а перенос делает своё дело внутри этой границы.
        val limit = ui.dp(MAX_WIDTH_DP).toInt()
        val widthSize = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val mode = View.MeasureSpec.getMode(widthSpec)
        val room = if (mode == View.MeasureSpec.UNSPECIFIED) limit else minOf(widthSize, limit)

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        textNode.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, room - paddingPx * 2),
                View.MeasureSpec.AT_MOST,
            ),
            free,
        )

        val desired = textNode.measuredWidth + paddingPx * 2
        val width = when (mode) {
            View.MeasureSpec.EXACTLY -> widthSize
            View.MeasureSpec.AT_MOST -> minOf(widthSize, desired)
            else -> desired
        }
        // 24dp — минимум, а не размер: перенесённая подсказка растёт под текст.
        val content = maxOf(
            ui.dp(MIN_HEIGHT_DP).toInt(),
            textNode.measuredHeight + verticalPaddingPx * 2,
        )
        val heightSize = maxOf(0, View.MeasureSpec.getSize(heightSpec))
        val height = when (View.MeasureSpec.getMode(heightSpec)) {
            View.MeasureSpec.EXACTLY -> heightSize
            View.MeasureSpec.AT_MOST -> minOf(heightSize, content)
            else -> content
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        // Плашка обтягивает текст, поэтому он центрируется в ней целиком —
        // и сторона начала вёрстки на это уже не влияет.
        val x = l + (width - textNode.measuredWidth) / 2
        val y = t + (height - textNode.measuredHeight) / 2
        textNode.layout(x, y, x + textNode.measuredWidth, y + textNode.measuredHeight)
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.EXTRA_SMALL, bounds.height(), ui.density)
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.INVERSE_SURFACE))
        textNode.draw(canvas, ui)

        // Уходящую плашку [Popup] дорисовывает сам, и отсчёт на ней вёлся
        // бы вхолостую — закрывать уже закрытое незачем.
        if (!popups.isShowing) return
        if (AnimationUtils.currentAnimationTimeMillis() - shownAt >= TIMEOUT_MS) {
            popups.dismiss()
        }
        // Кадр просим и на том проходе, где подсказка закрылась: решение о
        // следующем кадре окно принимает до того, как рисует содержимое, и
        // об уходе, начатом внутри draw, узнать оно уже не успевает.
        ui.requestFrame()
    }

    /**
     * Подсказка ничего не делает и потому ничего не ловит: она поясняет чужой
     * элемент, а не заменяет его собой.
     */
    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean = false

    /**
     * Пока плашка висит, [Popup] модален, и всё, что под ним, из дерева
     * доступности выпадает. Без подписи здесь дерево осталось бы пустым, а
     * сама подсказка — непрочитанной.
     */
    override val accessibilityLabel: CharSequence get() = textNode.text

    private companion object {
        const val MAX_WIDTH_DP = 200f
        const val MIN_HEIGHT_DP = 24f
        const val PADDING_DP = 8f
        const val VERTICAL_PADDING_DP = 4f

        const val TIMEOUT_MS = 1500L
    }
}
