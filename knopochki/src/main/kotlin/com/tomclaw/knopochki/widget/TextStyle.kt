package com.tomclaw.knopochki.widget

import android.graphics.Paint
import com.tomclaw.knopochki.core.UiContext

/**
 * Типографическая шкала Material 3 (подмножество).
 *
 * Размеры в sp, поэтому системная настройка размера шрифта работает
 * сама собой — это одна из вещей, по которым «ненативность» видна сразу.
 *
 * [letterSpacing] — не украшение и не мелочь. В M3 разрядка задана у
 * большинства ролей, и без неё подпись оказывается уже настоящей: на
 * «Suggestion» набегает ровно 1dp, и чип выходит на пиксель короче
 * платформенного. Величина в em (доля кегля) — в таком виде её принимает
 * [Paint.setLetterSpacing], и она сама следует за размером шрифта.
 * Числа взяты из `TextAppearance.M3.Sys.Typescale.*`.
 */
enum class TextStyle(
    val sizeSp: Float,
    val lineHeightSp: Float,
    val isMedium: Boolean,
    val letterSpacing: Float,
) {
    DISPLAY_SMALL(36f, 44f, false, 0f),
    HEADLINE_MEDIUM(28f, 36f, false, 0f),
    HEADLINE_SMALL(24f, 32f, false, 0f),
    TITLE_LARGE(22f, 28f, false, 0f),
    TITLE_MEDIUM(16f, 24f, true, 0.009375f),
    TITLE_SMALL(14f, 20f, true, 0.00714286f),
    BODY_LARGE(16f, 24f, false, 0.03125f),
    BODY_MEDIUM(14f, 20f, false, 0.01785714f),
    BODY_SMALL(12f, 16f, false, 0.03333333f),
    LABEL_LARGE(14f, 20f, true, 0.00714286f),
    LABEL_MEDIUM(12f, 16f, true, 0.04166667f),
    LABEL_SMALL(11f, 16f, true, 0.04545455f);

    /**
     * Настраивает кисть под эту роль целиком: кегль, начертание, разрядка.
     *
     * Одной точкой, а не тремя присваиваниями на каждом узле: разрядку в
     * своё время как раз и забыли поставить везде, где ставили кегль, — а
     * забыть её в одном месте из семнадцати заметно только по снимку.
     */
    fun applyTo(paint: Paint, ui: UiContext) {
        paint.textSize = ui.sp(sizeSp)
        paint.typeface = if (isMedium) ui.medium else ui.regular
        paint.letterSpacing = letterSpacing
    }
}

/**
 * Выравнивание строк внутри абзаца.
 *
 * Растяжения здесь нет: выключка по обоим краям — это работа
 * `Layout.Alignment`, а не смещение готовой строки, и делать вид, что она
 * поддержана, хуже, чем её отсутствие. Выравнивание узла в контейнере —
 * другое дело и живёт в [com.tomclaw.knopochki.core.Alignment].
 */
enum class TextAlign { START, CENTER, END }
