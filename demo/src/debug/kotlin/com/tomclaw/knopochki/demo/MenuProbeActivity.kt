package com.tomclaw.knopochki.demo

import android.app.Activity
import android.os.Bundle
import com.tomclaw.knopochki.core.Alignment
import com.tomclaw.knopochki.core.Anchor
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Popup
import com.tomclaw.knopochki.core.Box
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.widget.Button
import com.tomclaw.knopochki.widget.ButtonStyle
import com.tomclaw.knopochki.widget.Checkbox
import com.tomclaw.knopochki.widget.Dialog
import com.tomclaw.knopochki.widget.Menu
import com.tomclaw.knopochki.widget.RadioGroup
import com.tomclaw.knopochki.widget.Radio
import com.tomclaw.knopochki.widget.Snackbar
import com.tomclaw.knopochki.widget.Tooltip

/**
 * Временная площадка для проверки анимаций на устройстве.
 *
 * Отдельная активность, чтобы не трогать демо: MainActivity правят
 * параллельно, и общий файл пришлось бы делить.
 *
 * Собрано всё, у чего движение видно только покадрово: раскрытие меню и
 * подсказки, уход диалога, передача очереди между снекбарами, заливка
 * флажка и рост точки в радиокнопке. Два снекбара разведены по кнопкам
 * намеренно — очередь проверяется вторым нажатием поверх висящей полосы,
 * а не двумя вызовами в одном кадре.
 *
 * Нижний якорь оставлен на месте: у него меню обязано перевернуться вверх,
 * и этот случай должен быть виден на том же экране без прокрутки.
 */
class MenuProbeActivity : Activity() {

    private val popups = Popup()
    private val snackbar = Snackbar()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val view = KnopochkiView(this)

        val dialog = Dialog("Удалить черновик?", "Восстановить его будет нельзя.")
            .addAction("Отмена")
            .addAction("Удалить") { snackbar.show("Черновик удалён", "Вернуть") }

        val menuAnchor = Button("Меню", ButtonStyle.FILLED)
        val tipAnchor = Button("Подсказка", ButtonStyle.OUTLINED)
        val dialogButton = Button("Диалог", ButtonStyle.TONAL)
        val firstBar = Button("Снекбар: удалено", ButtonStyle.FILLED)
        val secondBar = Button("Снекбар: сохранено", ButtonStyle.TONAL)
        val bottomAnchor = Button("Меню у нижнего края", ButtonStyle.TONAL)

        menuAnchor.onClick = { showMenu(menuAnchor) }
        bottomAnchor.onClick = { showMenu(bottomAnchor) }
        tipAnchor.onClick = {
            Tooltip(popups, "Пропадёт сама через полторы секунды").showAt(tipAnchor)
        }
        dialogButton.onClick = { dialog.visible = true }
        firstBar.onClick = { snackbar.show("Черновик удалён", "Вернуть") }
        secondBar.onClick = { snackbar.show("Изменения сохранены", "Открыть") }

        val group = RadioGroup()
        val controls = Column(spacingDp = 8f, paddingDp = 16f)
            .add(menuAnchor)
            .add(tipAnchor)
            .add(dialogButton)
            .add(firstBar)
            .add(secondBar)
            .add(Checkbox("Флажок"))
            .add(Radio("Каждый час", group))
            .add(Radio("Раз в сутки", group))

        view.root = Box()
            .add(Insets(controls, applyTop = true, applyBottom = false))
            .add(Anchor(bottomAnchor, Alignment.START, Alignment.END, marginVerticalDp = 96f))
            // Полоса обязана встать НАД навигационной панелью: в edge-to-edge
            // нижняя часть экрана принадлежит системе.
            .add(Insets(snackbar, applyBottom = true, applySides = true))
            // Диалог модальный и лежит выше содержимого, но ниже слоя окон:
            // меню, раскрытое из диалога, обязано оказаться поверх него.
            .add(dialog)
            // Слой окон идёт последним: пока меню раскрыто, оно обязано
            // забирать касания раньше всего, что лежит под ним.
            .add(popups)

        setContentView(view)
    }

    /** Меню собирается на месте: своего состояния между показами у него нет. */
    private fun showMenu(anchor: Node) {
        Menu(popups)
            .item("Обновить", Icons.REFRESH) { snackbar.show("Обновить") }
            .item("Поделиться", Icons.SHARE) { snackbar.show("Поделиться") }
            .item("Переименовать", Icons.EDIT) { snackbar.show("Переименовать") }
            .divider()
            .item("Настройки", Icons.SETTINGS) { snackbar.show("Настройки") }
            .item("Удалить", Icons.DELETE, enabled = false)
            .showAt(anchor)
    }
}
