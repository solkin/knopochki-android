package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Размер плавающей кнопки.
 *
 * Числа сняты с ресурсов Material: `design_fab_size_mini` 40dp,
 * `design_fab_size_normal` 56dp, крупная 96dp; глиф 24 и 36dp по
 * `design_fab_image_size` и `m3_comp_extended_fab_large_icon_size`.
 * Скругления — 12, 16 и 28dp по спецификации формы.
 *
 * Размер глифа задан в sp, а не в dp: символ рисуется текстом, и растёт
 * он вместе с системной настройкой размера шрифта.
 */
enum class FabSize(
    val containerDp: Float,
    val symbolSp: Float,
    val cornerToken: Float,
) {

    /**
     * 40dp. Второстепенное действие; по гайдам ставится над основной
     * кнопкой, а не вместо неё — пара «маленькая сверху, обычная снизу»
     * даёт два действия, не превращая угол экрана в панель инструментов.
     */
    SMALL(40f, 24f, Shape.MEDIUM),

    /** 56dp — размер по умолчанию, `design_fab_size_normal`. */
    STANDARD(56f, 24f, Shape.LARGE),

    /** 96dp. Одно-единственное действие на весь экран, глиф крупнее. */
    LARGE(96f, 36f, Shape.EXTRA_LARGE),
}

/**
 * Плавающая кнопка действия M3.
 *
 * Символ задаётся строкой, а не ресурсом: разбор `VectorDrawable` тянет за
 * собой ресурсную систему, от которой движок как раз и отказался. Глиф
 * рисуется обычным текстом, поэтому даром достаются и хинтинг, и цветные
 * эмодзи, и системный шрифт целиком — «+», «✕», «✎» покрывают почти всё,
 * ради чего FAB и ставят.
 *
 * Квадрат не растягивается ни при какой ширине и центрируется в выданной
 * площади. Прижать его к краю — работа контейнера, а не кнопки:
 * `Column.add(fab, align = Alignment.END)` или [com.tomclaw.knopochki.core.Anchor].
 */
class Fab(
    symbol: String,
    var size: FabSize = FabSize.STANDARD,
    var onClick: (() -> Unit)? = null,
) : Node() {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val ripple = Ripple()

    /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
    override fun onRecycled() {
        super.onRecycled()
        ripple.reset()
        pressed = false
    }

    private val bounds = RectF()

    private var sizePx = 0f
    private var measuredDensity = 0f
    private var measuredSize: FabSize? = null
    private var pressed = false


    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    var symbol: String = symbol
        set(value) {
            if (field == value) return
            field = value
            // Размер у кнопки фиксированный, поэтому смена глифа разметку
            // не трогает — только картинку и озвучку.
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Подпись для TalkBack. Глиф — не текст: «плюс» вместо «Написать»
     * пользователю не говорит ничего, поэтому назвать кнопку должен хозяин.
     * Пока не назвал, читается сам глиф: плохо, но лучше, чем кнопка,
     * которой для сервисов доступности не существует вовсе.
     */
    override var accessibilityLabel: CharSequence? = null
        get() = field ?: symbol

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        sizePx = ui.dp(size.containerDp)
        // Ключ кэша — плотность и размер: смена размера меняет и кегль глифа.
        if (measuredDensity != ui.density || measuredSize != size) {
            paint.textSize = ui.sp(size.symbolSp)
            paint.typeface = ui.regular
            measuredDensity = ui.density
            measuredSize = size
        }
        val intrinsic = ceil(sizePx).toInt()
        val size = View.MeasureSpec.getSize(widthSpec)
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> size
            View.MeasureSpec.AT_MOST -> minOf(size, intrinsic)
            else -> intrinsic
        }
        setMeasured(width, intrinsic)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        // Квадрат не растягивается ни при какой ширине, поэтому в выданной
        // площади он центрируется. Прижать его к краю — дело контейнера:
        // `Column.add(fab, align = Alignment.END)`.
        val x = l + (width - sizePx) / 2f
        val y = t + (height - sizePx) / 2f
        bounds.set(x, y, x + sizePx, y + sizePx)
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(size.cornerToken, bounds.height(), ui.density)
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

        // Клавиатурный фокус — подложка по всему контейнеру, тем же скруглением,
        // что и волна. Под волной: нажатая и одновременно сфокусированная
        // кнопка в M3 показывает оба слоя, и нажатие обязано быть верхним.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, content, StateLayer.FOCUS, ui.paint)
        }

        if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
            ui.requestFrame()
        }

        paint.color = content
        // ascent/descent отдают те же числа, а fontMetrics выделяет объект
        // на каждый кадр — правило то же, что в NavigationBar и Tabs.
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(symbol, bounds.centerX(), baseline, paint)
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

    override val accessibilityClassName: String get() = ClassNames.BUTTON

    override val isAccessibilityClickable: Boolean get() = true

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        val action = onClick ?: return false
        action()
        return true
    }
}
