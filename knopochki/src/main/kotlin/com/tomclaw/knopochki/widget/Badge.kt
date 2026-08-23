package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Role

/**
 * Бейдж M3 — точка или число на углу иконки.
 *
 * Не узел, а рисовалка вроде [com.tomclaw.knopochki.draw.Ripple]: бейдж
 * никогда не стоит в дереве сам по себе, он всегда висит на чужой иконке.
 * Отдельным узлом он был бы целью для пальца и отдельным пунктом для
 * TalkBack — то есть 6dp кружком, в который не попасть и который читается
 * как самостоятельный элемент. Поэтому владелец держит его полем, кладёт
 * рядом со своей иконкой и приписывает к своей же подписи.
 *
 * Видов два, и они не «одно с разным текстом»: точка 6dp говорит «здесь
 * что-то новое», число 16dp говорит сколько. У них разные размеры и разные
 * смещения от кромки иконки — в ресурсах Material это тоже две разные
 * пары величин.
 *
 * Размеры сняты с `m3_comp_badge_size`, `m3_comp_badge_large_size`,
 * `mtrl_badge_long_text_horizontal_padding`, `m3_badge_with_text_vertical_padding`,
 * `m3_badge_offset` и `m3_badge_with_text_offset`.
 */
class Badge {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val bounds = RectF()

    /** Тесные границы строки — нужны только на замере, объект переиспользуется. */
    private val textBounds = Rect()

    private var text: String? = null
    private var halfWidthPx = 0f
    private var halfHeightPx = 0f
    private var offsetXPx = 0f
    private var offsetYPx = 0f
    private var baseline = 0f

    /**
     * Что показывать: [NONE] — ничего, [DOT] — точка без числа, иначе само
     * число. Отрицательные значения служебные, потому что ноль — законное
     * число на бейдже, а не его отсутствие.
     */
    var number: Int = NONE

    val isVisible: Boolean get() = number != NONE

    /**
     * Считает размер бейджа и его отступ от иконки.
     *
     * Зовётся на замере владельца, а не в кадре: ширина зависит от строки,
     * а мерить строку каждую отрисовку — тот же мусор, что и резать подпись.
     */
    fun measure(ui: UiContext) {
        when {
            number == NONE -> {
                text = null
                halfWidthPx = 0f
                halfHeightPx = 0f
            }

            number == DOT -> {
                text = null
                halfHeightPx = ui.dp(DOT_DP) / 2f
                halfWidthPx = halfHeightPx
                offsetXPx = ui.dp(OFFSET_DP)
                // Смещение отмеряется от кромки иконки, а не от центра
                // бейджа: `offsetAlignmentMode = edge` в теме M3.
                offsetYPx = ui.dp(OFFSET_DP) - halfHeightPx
            }

            else -> {
                TEXT_STYLE.applyTo(paint, ui)
                val value = if (number > MAX_NUMBER) "$MAX_NUMBER+" else number.toString()
                text = value
                val half = ui.dp(TEXT_DP) / 2f
                paint.getTextBounds(value, 0, value.length, textBounds)
                halfHeightPx = maxOf(half, textBounds.height() / 2f + ui.dp(PADDING_V_DP))
                // Круглый бейдж на одну цифру, вытянутый на несколько:
                // ширина не опускается ниже высоты.
                halfWidthPx = maxOf(
                    maxOf(half, paint.measureText(value) / 2f + ui.dp(PADDING_H_DP)),
                    halfHeightPx,
                )
                offsetXPx = ui.dp(TEXT_OFFSET_X_DP)
                offsetYPx = ui.dp(TEXT_OFFSET_Y_DP) - halfHeightPx
            }
        }
    }

    /**
     * Ставит бейдж на верхний угол иконки со стороны конца строки — в RTL
     * это левый угол.
     *
     * @param iconLeft левая кромка иконки владельца
     * @param iconTop верхняя кромка иконки владельца
     * @param iconSizePx сторона иконки
     */
    fun layout(iconLeft: Float, iconTop: Float, iconSizePx: Float, rtl: Boolean) {
        if (number == NONE) return
        val centerX = if (rtl) {
            iconLeft - halfWidthPx + offsetXPx
        } else {
            iconLeft + iconSizePx + halfWidthPx - offsetXPx
        }
        val centerY = iconTop + offsetYPx
        bounds.set(
            centerX - halfWidthPx, centerY - halfHeightPx,
            centerX + halfWidthPx, centerY + halfHeightPx,
        )
        // Базовая линия считается здесь: paint.fontMetrics выделяет объект,
        // а ascent/descent отдают то же самое числами.
        baseline = centerY - (paint.ascent() + paint.descent()) / 2f
    }

    /**
     * Рисует бейдж. Владелец зовёт это последним: бейдж перекрывает иконку,
     * а не наоборот.
     */
    fun draw(canvas: Canvas, ui: UiContext) {
        if (number == NONE) return
        val corner = bounds.height() / 2f
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.ERROR))
        val value = text ?: return
        paint.color = ui[Role.ON_ERROR]
        canvas.drawText(value, bounds.centerX(), baseline, paint)
    }

    /**
     * Подпись владельца вместе с бейджем.
     *
     * Значок, который видно, но не слышно, — это потерянная для TalkBack
     * часть экрана. Формулировки взяты у Material: она тоже озвучивает
     * бейдж как уведомления, хотя считать им можно что угодно.
     */
    fun describe(label: CharSequence): CharSequence = when {
        number == NONE -> label
        number == DOT -> Strings.current.badgeDot(label)
        number > MAX_NUMBER -> Strings.current.badgeOverflow(label, MAX_NUMBER)
        else -> Strings.current.badgeCount(label, number)
    }

    companion object {
        /** Бейджа нет. */
        const val NONE = -2

        /** Точка без числа. */
        const val DOT = -1

        /** `m3_badge_max_number`: дальше цифры не помещаются и ничего не значат. */
        const val MAX_NUMBER = 999

        private val TEXT_STYLE = TextStyle.LABEL_SMALL

        private const val DOT_DP = 6f
        private const val TEXT_DP = 16f
        private const val PADDING_H_DP = 4f
        private const val PADDING_V_DP = 2f

        private const val OFFSET_DP = 6f
        private const val TEXT_OFFSET_X_DP = 12f
        private const val TEXT_OFFSET_Y_DP = 14f
    }
}
