package com.tomclaw.knopochki.widget

/**
 * Типографическая шкала Material 3 (подмножество).
 *
 * Размеры в sp, поэтому системная настройка размера шрифта работает
 * сама собой — это одна из вещей, по которым «ненативность» видна сразу.
 */
enum class TextStyle(
    val sizeSp: Float,
    val lineHeightSp: Float,
    val isMedium: Boolean,
) {
    DISPLAY_SMALL(36f, 44f, false),
    HEADLINE_MEDIUM(28f, 36f, false),
    HEADLINE_SMALL(24f, 32f, false),
    TITLE_LARGE(22f, 28f, false),
    TITLE_MEDIUM(16f, 24f, true),
    TITLE_SMALL(14f, 20f, true),
    BODY_LARGE(16f, 24f, false),
    BODY_MEDIUM(14f, 20f, false),
    BODY_SMALL(12f, 16f, false),
    LABEL_LARGE(14f, 20f, true),
    LABEL_MEDIUM(12f, 16f, true),
    LABEL_SMALL(11f, 16f, true),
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
