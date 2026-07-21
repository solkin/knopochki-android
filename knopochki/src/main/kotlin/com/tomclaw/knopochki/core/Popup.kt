package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.draw.Motion

/**
 * Слой всплывающих окон с привязкой к якорю.
 *
 * Без него не сделать ни меню, ни подсказку, ни выпадающий список, ни
 * выбор даты: [Box] умеет только полноэкранные слои, а этим нужно
 * встать рядом с конкретным узлом и не вылезти за границы экрана.
 *
 * Позиция пересчитывается на каждой укладке, а не запоминается при показе:
 * якорь может уехать вместе с прокруткой, и меню обязано уехать за ним.
 *
 * Раскрывается от той кромки якоря, к которой прижалось, — так глаз
 * связывает окно с тем, что его открыло.
 */
class Popup : Node() {

    private var content: Node? = null
    private var anchor: Node? = null
    private var onDismiss: (() -> Unit)? = null

    private var showing = false
    private var animStart = 0L
    private var animFrom = 0f

    private var host: UiContext? = null
    private var marginPx = 0

    private val contentRect = RectF()

    /** Границы слоя прозрачности: содержимое плюс запас под тень. */
    private val layerRect = RectF()
    private var originX = 0f
    private var originY = 0f

    val isShowing: Boolean get() = showing

    /** Показать [content] рядом с [anchor]. Повторный вызов заменяет содержимое. */
    fun show(content: Node, anchor: Node, onDismiss: (() -> Unit)? = null) {
        this.content = content
        this.anchor = anchor
        this.onDismiss = onDismiss
        if (!showing) {
            animFrom = progressAt(AnimationUtils.currentAnimationTimeMillis())
            animStart = AnimationUtils.currentAnimationTimeMillis()
            showing = true
        }
        host?.requestLayout()
        host?.invalidate()
    }

    fun dismiss() {
        if (!showing) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        animFrom = progressAt(now)
        animStart = now
        showing = false
        host?.invalidate()
        onDismiss?.invoke()
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        marginPx = ui.dp(MARGIN_DP).toInt()
        val width = View.MeasureSpec.getSize(widthSpec)
        val height = View.MeasureSpec.getSize(heightSpec)
        content?.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, width - marginPx * 2),
                View.MeasureSpec.AT_MOST,
            ),
            View.MeasureSpec.makeMeasureSpec(
                maxOf(0, height - marginPx * 2),
                View.MeasureSpec.AT_MOST,
            ),
        )
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        position()
    }

    private fun position() {
        val body = content ?: return
        val target = anchor ?: return
        val ui = host ?: return

        val safeTop = top + ui.insetTop + marginPx
        val safeBottom = bottom - ui.insetBottom - marginPx
        val safeLeft = left + ui.insetLeft + marginPx
        val safeRight = right - ui.insetRight - marginPx

        val bodyWidth = body.measuredWidth
        val bodyHeight = body.measuredHeight

        // Сначала пробуем под якорем; не влезло — переворачиваем наверх;
        // не влезло и там — прижимаем к нижней безопасной границе.
        var y = target.bottom
        var grownFromTop = true
        if (y + bodyHeight > safeBottom) {
            val above = target.top - bodyHeight
            if (above >= safeTop) {
                y = above
                grownFromTop = false
            } else {
                y = maxOf(safeTop, safeBottom - bodyHeight)
            }
        }

        var x = if (ui.isRtl) target.right - bodyWidth else target.left
        x = x.coerceIn(safeLeft, maxOf(safeLeft, safeRight - bodyWidth))

        body.layout(x, y, x + bodyWidth, y + bodyHeight)
        contentRect.set(
            x.toFloat(), y.toFloat(),
            (x + bodyWidth).toFloat(), (y + bodyHeight).toFloat(),
        )
        originX = target.left.coerceIn(x, x + bodyWidth).toFloat()
        originY = if (grownFromTop) y.toFloat() else (y + bodyHeight).toFloat()
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val body = content ?: return
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (!showing && progress <= 0f) return
        if (now - animStart < currentDuration) ui.requestFrame()

        val scale = MIN_SCALE + (1f - MIN_SCALE) * progress
        val save = canvas.save()
        canvas.scale(scale, scale, originX, originY)
        if (progress < 1f) {
            // Слой нужен только на время перелёта: постоянный saveLayer —
            // это лишний внеэкранный буфер на каждом кадре.
            //
            // Границы слоя берутся с запасом вокруг содержимого. Тень лежит
            // ЗА его прямоугольником, и слой ровно по содержимому её просто
            // срезает: во время анимации окно оказывалось без тени, а по её
            // окончании тень появлялась разом — как будто выпрыгивала.
            val bleed = ui.dp(SHADOW_BLEED_DP)
            layerRect.set(contentRect)
            layerRect.inset(-bleed, -bleed)
            canvas.saveLayerAlpha(layerRect, (progress * 255).toInt())
            body.draw(canvas, ui)
            canvas.restore()
        } else {
            body.draw(canvas, ui)
        }
        canvas.restoreToCount(save)
    }

    /**
     * Закрытие заметно короче раскрытия: 150 мс против 250.
     *
     * Раскрытие объясняет, откуда взялось окно, и его стоит показать.
     * Закрытие ничего не объясняет: решение уже принято, и всё, что делает
     * долгий уход, — держит палец над экраном лишнее время.
     */
    private val currentDuration: Long
        get() = if (showing) ENTER_MS else EXIT_MS

    /** Доля раскрытия: 0 — окна нет, 1 — раскрыто. */
    private fun progressAt(now: Long): Float {
        val target = if (showing) 1f else 0f
        if (animStart == 0L) return target
        val fraction = ((now - animStart).toFloat() / currentDuration).coerceIn(0f, 1f)
        val curve =
            if (showing) Motion.emphasizedDecelerate else Motion.emphasizedAccelerate
        return animFrom + (target - animFrom) * curve.getInterpolation(fraction)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        if (showing) content?.let(action)
    }

    /** Раскрытое окно закрывает подложку: TalkBack не должен уходить под него. */
    override val isAccessibilityModal: Boolean get() = showing

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!showing) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            !contentRect.contains(event.x, event.y)
        ) {
            dismiss()
            return true
        }
        content?.onTouch(event, ui)
        // Пока окно раскрыто, наружу не пропускаем ничего.
        return true
    }

    private companion object {
        val ENTER_MS = Motion.DURATION_MEDIUM_1
        val EXIT_MS = Motion.DURATION_SHORT_3

        const val MARGIN_DP = 8f
        const val MIN_SCALE = 0.8f

        /** Запас вокруг содержимого, в котором помещается тень. */
        const val SHADOW_BLEED_DP = 32f
    }
}
