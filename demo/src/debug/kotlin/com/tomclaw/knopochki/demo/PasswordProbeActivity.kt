package com.tomclaw.knopochki.demo

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.widget.TextField

/**
 * Замерочный стенд: маскировка пароля у нас против штатной.
 *
 * Сверху — наш [TextField] с `password = true` без фокуса: точки в этот
 * момент рисует сам узел, а не подведённый `EditText`. Снизу — обычный
 * системный `EditText` с тем же `inputType`, тем же текстом, кеглем и
 * шрифтом: его точки ставит `PasswordTransformationMethod` платформы.
 *
 * Оба показывают одно слово одной длины, начинаются с одного отступа. Если
 * символ, размер и шаг точек совпадают — маскировка нарисована как в
 * оригинале. Экран временный, нужен только для сверки.
 */
class PasswordProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(0f), dp(80f), dp(0f), dp(0f))

        // Наш узел: TextField в фокус не входит, точки рисует он сам.
        val ours = KnopochkiView(this)
        ours.root = TextField(
            label = "Пароль",
            text = "secret",
            password = true,
        )
        root.addView(ours, LinearLayout.LayoutParams(MATCH, dp(56f)).also { it.topMargin = dp(24f) })

        // Штатный EditText той же длины, кегля и шрифта. Фон и подчёркивание
        // убираем, отступ слева — 16dp, как у нашего поля.
        val native = EditText(this)
        native.setText("secret")
        native.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        native.isFocusable = false
        native.background = null
        native.includeFontPadding = false
        native.setPadding(dp(16f), 0, dp(16f), 0)
        native.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        native.typeface = Typeface.DEFAULT
        native.setTextColor(0xFF1D1B20.toInt())
        root.addView(native, LinearLayout.LayoutParams(MATCH, dp(56f)).also { it.topMargin = dp(24f) })

        setContentView(root)
    }

    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    }
}
