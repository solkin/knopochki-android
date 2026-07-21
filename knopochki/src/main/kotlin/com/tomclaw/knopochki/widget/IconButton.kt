package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/** Варианты кнопки-иконки Material 3. */
enum class IconButtonStyle { STANDARD, FILLED, TONAL, OUTLINED }

/**
 * Кнопка-иконка M3.
 *
 * Главное в ней — расхождение видимого и нажимаемого. Иконка занимает 24dp,
 * а кнопка меряется на 48dp: это минимум для пальца из рекомендаций по
 * доступности, и урезать его до размера картинки — самая частая ошибка
 * самодельных панелей. Контейнер у STANDARD не рисуется вовсе, но площадь
 * та же, что у остальных вариантов, поэтому иконки в шапке стоят по одной
 * сетке независимо от стиля.
 *
 * Контур иконки берётся из кэша на разметке: в кадре не остаётся ни разбора
 * строки, ни поиска по кэшу, ни одной аллокации.
 */
class IconButton(
    icon: Glyph,
    var style: IconButtonStyle = IconButtonStyle.STANDARD,
    var onClick: (() -> Unit)? = null,
) : Node() {

    private val ripple = Ripple()

    /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
    override fun onRecycled() {
        super.onRecycled()
        ripple.reset()
        pressed = false
    }

    private val bounds = RectF()
    private val strokeRect = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var path: Path? = null
    private var sizePx = 0f
    private var iconSizePx = 0f
    private var strokePx = 0f
    private var iconLeft = 0f
    private var iconTop = 0f
    private var pressed = false

    var icon: Glyph = icon
        set(value) {
            if (field === value) return
            field = value
            // Размер кнопки от иконки не зависит, поэтому меняется только
            // картинка — и то, что читает вслух TalkBack.
            resolvePath()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    var enabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                // Выключение посреди нажатия оставило бы висеть волну и
                // «взведённое» состояние до следующего касания.
                ripple.cancel()
                host?.requestFrame()
                pressed = false
            }
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Подпись для TalkBack. У иконки своего текста нет, а узел без подписи
     * для сервисов доступности не существует вовсе — назвать кнопку обязан
     * хозяин. Подставить сюда нечего: «галочка» вместо «Сохранить» не
     * говорит пользователю ничего.
     */
    override var accessibilityLabel: CharSequence? = null

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        sizePx = ui.dp(SIZE_DP)
        iconSizePx = ui.dp(ICON_DP)
        strokePx = ui.dp(STROKE_DP)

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
        // Круг 48dp центрируется в выданной площади: растягивать его нечем,
        // это фиксированная область касания, а не блок вёрстки.
        val x = l + (width - sizePx) / 2f
        val y = t + (height - sizePx) / 2f
        bounds.set(x, y, x + sizePx, y + sizePx)
        iconLeft = bounds.centerX() - iconSizePx / 2f
        iconTop = bounds.centerY() - iconSizePx / 2f
        resolvePath()
    }

    override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

    override fun draw(canvas: Canvas, ui: UiContext) {
        // FULL на квадрате даёт радиус в половину стороны, то есть круг —
        // и по нему же обрезается волна нажатия.
        val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)
        val content = contentColor(ui)

        if (style == IconButtonStyle.FILLED || style == IconButtonStyle.TONAL) {
            canvas.drawRoundRect(bounds, corner, corner, ui.fill(containerColor(ui)))
        }

        if (style == IconButtonStyle.OUTLINED) {
            // Обводка идёт по осевой линии, поэтому внешний край остаётся на
            // своих 48dp только после поджатия на половину толщины.
            strokeRect.set(bounds)
            strokeRect.inset(strokePx / 2f, strokePx / 2f)
            val strokeCorner = Shape.resolve(Shape.FULL, strokeRect.height(), ui.density)
            canvas.drawRoundRect(
                strokeRect, strokeCorner, strokeCorner,
                ui.stroke(outlineColor(ui), strokePx),
            )
        }

        // Цель клавиатурного фокуса — сама кнопка, и форма у неё круглая: тот
        // же круг 48dp, по которому обрезается волна. У STANDARD контейнер не
        // рисуется вовсе, и подложка фокуса оказывается единственным, что
        // очерчивает область нажатия, — квадрат здесь выдал бы, что круга под
        // иконкой на самом деле нет.
        //
        // Слой лежит под волной: одновременно нажатая и сфокусированная кнопка
        // в M3 показывает оба состояния, и нажатие обязано быть верхним.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, content, StateLayer.FOCUS, ui.paint)
        }

        if (ripple.draw(canvas, bounds, corner, content, ui.paint)) {
            ui.requestFrame()
        }

        val ready = path ?: return
        GlyphCache.draw(canvas, ready, iconLeft, iconTop, content, ui.paint)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!enabled) return false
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

    override val isAccessibilityEnabled: Boolean get() = enabled

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        if (!enabled) return false
        val action = onClick ?: return false
        action()
        return true
    }

    // ------------------------------------------------------------ внутреннее

    /** До первого измерения размер неизвестен, и брать из кэша нечего. */
    private fun resolvePath() {
        if (iconSizePx <= 0f) return
        path = GlyphCache.path(icon, iconSizePx)
    }

    /**
     * Выключенный компонент M3 не перекрашивается в серый, а гасится альфой
     * поверх той же роли: так он остаётся выключенным в любом скине.
     */
    private fun containerColor(ui: UiContext): Int = when {
        !enabled -> ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_CONTAINER_ALPHA)
        style == IconButtonStyle.FILLED -> ui[Role.PRIMARY]
        else -> ui[Role.SECONDARY_CONTAINER]
    }

    private fun contentColor(ui: UiContext): Int = when {
        !enabled -> ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_ALPHA)
        else -> when (style) {
            IconButtonStyle.FILLED -> ui[Role.ON_PRIMARY]
            IconButtonStyle.TONAL -> ui[Role.ON_SECONDARY_CONTAINER]
            IconButtonStyle.STANDARD, IconButtonStyle.OUTLINED -> ui[Role.ON_SURFACE_VARIANT]
        }
    }

    private fun outlineColor(ui: UiContext): Int =
        if (enabled) {
            ui[Role.OUTLINE]
        } else {
            ColorMath.withAlpha(ui[Role.ON_SURFACE], DISABLED_CONTAINER_ALPHA)
        }

    private companion object {
        /** Минимум под палец, а не размер картинки. */
        const val SIZE_DP = 48f
        const val ICON_DP = 24f
        const val STROKE_DP = 1f

        const val DISABLED_ALPHA = 0.38f
        const val DISABLED_CONTAINER_ALPHA = 0.12f
    }
}
