package com.tomclaw.knopochki.demo

import android.app.Activity
import android.os.Bundle
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.Scroll
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.Button
import com.tomclaw.knopochki.widget.ButtonStyle
import com.tomclaw.knopochki.widget.Checkbox
import com.tomclaw.knopochki.widget.Chip
import com.tomclaw.knopochki.widget.IconButton
import com.tomclaw.knopochki.widget.IconButtonStyle
import com.tomclaw.knopochki.widget.ListItem
import com.tomclaw.knopochki.widget.RadioGroup
import com.tomclaw.knopochki.widget.Radio
import com.tomclaw.knopochki.widget.Slider
import com.tomclaw.knopochki.widget.Switch
import com.tomclaw.knopochki.widget.TextField
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextStyle

/**
 * Замерочный стенд: как клавиатурный фокус показывают наши компоненты.
 *
 * Раньше здесь стояли штатные виджеты фреймворка — по ним смотрели, чем
 * именно Android обозначает фокус. Выяснилось, что общего обозначения нет:
 * у `Button` подложка по всей форме контейнера, у `CheckBox` круг только
 * вокруг коробки, у `Switch` круг вокруг ползунка, а у `EditText` фокус
 * выражен рамкой и цветом. Теперь на стенде наши узлы — сверяем, что
 * каждый показывает фокус своей формой, а не общей рамкой поверх границ.
 *
 * Компоненты идут по одному в строке и в том же порядке, в каком их
 * обходит Tab: так по кадрам видно, куда фокус переехал и что подсветил.
 * Подпись сверху пишет последнее действие — по ней проверяется, что Enter
 * не просто двигает фокус, а активирует узел под ним.
 */
class FocusProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val view = KnopochkiView(this)
        val state = Text("Действие: —", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
        fun report(what: String) {
            state.text = "Действие: $what"
        }

        val group = RadioGroup()

        val iconButton = IconButton(Icons.FAVORITE, IconButtonStyle.STANDARD) {
            report("кнопка-иконка")
        }
        // Без подписи узел для сервисов доступности не существует, а вместе с
        // ними его теряет и клавиатурный обход: порядок у них общий.
        iconButton.accessibilityLabel = "В избранное"

        val slider = Slider(value = 40f, valueRange = 0f..100f) { report("ползунок: ${it.toInt()}") }
        slider.accessibilityLabel = "Громкость"

        val content = Column(spacingDp = 12f, paddingDp = 20f)
            .add(state)
            .add(
                Text(
                    "Фокус проводится клавишей Tab, активация — Enter.",
                    TextStyle.BODY_SMALL,
                    Role.ON_SURFACE_VARIANT,
                )
            )
            .add(Button("Кнопка", ButtonStyle.FILLED) { report("кнопка") })
            .add(Checkbox("Флажок") { report("флажок: $it") })
            .add(Switch("Переключатель") { report("переключатель: $it") })
            .add(Radio("Радио — первая", group) { report("радио 1: $it") })
            .add(Radio("Радио — вторая", group) { report("радио 2: $it") })
            .add(Chip("Чип") { report("чип: $it") })
            .add(ListItem("Строка списка", "С пояснением") { report("строка списка") })
            // Вырез под плавающей подписью закрашивается цветом того, что лежит
            // под полем: здесь это фон экрана, а не поверхность карточки.
            .add(TextField("Поле ввода", containerRole = Role.BACKGROUND))
            .add(iconButton)
            .add(slider)

        view.root = Column().addFilling(Scroll(Insets(content)))
        setContentView(view)
    }
}
