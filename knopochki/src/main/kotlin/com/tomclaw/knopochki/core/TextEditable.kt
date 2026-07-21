package com.tomclaw.knopochki.core

import android.graphics.Rect
import android.graphics.Typeface
import android.view.inputmethod.EditorInfo

/**
 * Кнопка действия на клавиатуре и её смысл.
 *
 * Тонкая обёртка над `EditorInfo.IME_ACTION_*`, чтобы виджеты не тащили
 * платформенные константы. Однострочное поле показывает эту кнопку вместо
 * переноса строки; по её нажатию приходит [TextEditable.onEditorAction].
 */
enum class ImeAction(val imeOptions: Int) {
    /** Без явного действия — клавиатура сама выберет разумное. */
    DEFAULT(EditorInfo.IME_ACTION_UNSPECIFIED),
    DONE(EditorInfo.IME_ACTION_DONE),
    GO(EditorInfo.IME_ACTION_GO),
    SEARCH(EditorInfo.IME_ACTION_SEARCH),
    SEND(EditorInfo.IME_ACTION_SEND),
    NEXT(EditorInfo.IME_ACTION_NEXT),
}

/**
 * Узел, который умеет отдавать ввод настоящему [android.widget.EditText].
 *
 * Свой `InputConnection` здесь писать не стоит: потеряются автозамена,
 * выделение, ручки, буфер обмена, подсказки клавиатуры и голосовой ввод —
 * то есть ровно то, по чему «ненативность» видна сразу. В TCUILite поле
 * ввода открывало модальный `TextBox` на весь экран; здесь честный
 * системный редактор подводится вплотную к нарисованному полю.
 *
 * Пока поле в фокусе, текст рисует [android.widget.EditText] (вместе с
 * курсором и выделением), а узел рисует только обрамление.
 */
interface TextEditable {

    var text: CharSequence

    /**
     * Вызывается хостом перед подведением редактора: узел успевает
     * пересчитать метрики и цвета под текущую схему.
     */
    fun prepareEditor(ui: UiContext) = Unit

    /** Куда поставить редактор, в координатах хоста. */
    fun editorBounds(out: Rect)

    val editorTextSizePx: Float

    val editorTextColor: Int

    val editorTypeface: Typeface

    val isPasswordField: Boolean get() = false

    val isSingleLine: Boolean get() = true

    /** Какое действие показывает клавиатура вместо переноса строки. */
    val imeAction: ImeAction get() = ImeAction.DEFAULT

    fun onEditorTextChanged(value: CharSequence)

    fun onEditorFocusChanged(focused: Boolean)

    /**
     * Пользователь нажал кнопку действия IME (или Enter в однострочном поле).
     *
     * Возврат true означает «обработано и ввод завершён» — хост прячет
     * клавиатуру и снимает фокус с редактора. false оставляет всё как есть.
     */
    fun onEditorAction(): Boolean = false
}
