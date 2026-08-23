package com.tomclaw.knopochki.demo

import android.app.Activity
import android.view.Menu
import android.view.View
import com.google.android.material.bottomappbar.BottomAppBar
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.textfield.TextInputLayout
import com.tomclaw.knopochki.core.UiContext

/**
 * Один снимок для сверки: как называется, что рисуется и в какой коробке.
 *
 * Размеры необязательны, и это главное в этом классе. Ширина задаётся
 * только тому, кто тянется на всю выданную: полю ввода, сегментам, нижней
 * панели. Чип и расширенная кнопка меряются по содержимому, и растянуть их
 * значило бы стереть ровно то, ради чего они снимаются, — отступы вокруг
 * подписи. Высота задаётся тем, у кого своей нет вовсе: боковая навигация
 * живёт во весь экран.
 */
class Probe(
    val name: String,
    val view: View,
    val widthDp: Float? = null,
    val heightDp: Float? = null,
    val beforeCapture: (() -> Unit)? = null,
)

/**
 * Эталонная сторона стенда: настоящие виджеты Material Components.
 *
 * Собраны из XML, а не кодом. Половина вида компонента M3 приезжает через
 * `materialThemeOverlay` его стиля — отступы `TextInputEditText`, обводка
 * сегмента, тень расширенной кнопки. Собранный конструктором виджет этого
 * оверлея не получает и выглядит иначе, чем в живом приложении, — сверять
 * такое бессмысленно.
 *
 * Состояние, которое видно (выбранный пункт, отмеченный чип), ставится не
 * здесь, а в [Probe.beforeCapture] — то есть после присоединения к окну.
 * Выставленное до этого не доживает: боковая навигация перестраивает меню
 * на attach и теряет выбор, а пилюля под иконкой у неё вдобавок
 * появляется анимацией, и снятый слишком рано кадр застаёт её пустой.
 */
object References {

    /** Ширина, в которой меряются растяжимые компоненты. */
    private const val WIDE_DP = 320f

    fun build(activity: Activity, ui: UiContext): List<Probe> {
        val inflater = activity.layoutInflater
        val probes = ArrayList<Probe>()

        // ------------------------------------------------------- поля ввода

        probes += Probe(
            "ref_filled_field_empty",
            inflater.inflate(R.layout.probe_filled_field, null),
            WIDE_DP,
        )
        probes += Probe(
            "ref_filled_field_value",
            inflater.inflate(R.layout.probe_filled_field, null).also {
                (it as TextInputLayout).editText?.setText("Value")
            },
            WIDE_DP,
        )
        probes += Probe(
            "ref_outlined_field_empty",
            inflater.inflate(R.layout.probe_outlined_field, null),
            WIDE_DP,
        )
        probes += Probe(
            "ref_outlined_field_value",
            inflater.inflate(R.layout.probe_outlined_field, null).also {
                (it as TextInputLayout).editText?.setText("Value")
            },
            WIDE_DP,
        )

        // ------------------------------------------------------------ чипы

        // Чипы едут одним столбцом: сверяется у них раскладка вокруг
        // подписи, и разрезать её по файлам незачем. Столбец широкий, но
        // сами чипы внутри него — по содержимому.
        probes += Probe("ref_chips", inflater.inflate(R.layout.probe_chips, null), WIDE_DP)

        // ------------------------------------------------- расширенный FAB

        // Ширина не задаётся: у расширенной кнопки сверяются как раз отступы
        // вокруг подписи, а растянутая по ширине показала бы вместо них
        // пустоту по краям.
        probes += Probe(
            "ref_extended_fab",
            inflater.inflate(R.layout.probe_extended_fab, null),
        )
        probes += Probe(
            "ref_extended_fab_plain",
            inflater.inflate(R.layout.probe_extended_fab_plain, null),
        )

        // ------------------------------------------- сегментированная кнопка

        val segmented = inflater.inflate(R.layout.probe_segmented, null)
                as com.google.android.material.button.MaterialButtonToggleGroup
        probes += Probe(
            "ref_segmented",
            segmented,
            WIDE_DP,
            beforeCapture = { segmented.check(R.id.probe_seg_2) },
        )

        // ------------------------------------------------ боковая навигация

        val rail = inflater.inflate(R.layout.probe_nav_rail, null) as NavigationRailView
        rail.fitsSystemWindows = false
        addItems(rail.menu)
        probes += Probe(
            "ref_nav_rail",
            rail,
            widthDp = 80f,
            heightDp = 320f,
            // Выбор ставится уже после присоединения к окну: заданный раньше
            // не доживает до кадра — меню перестраивается, и пилюля пропадает.
            beforeCapture = { rail.selectedItemId = ITEM_HOME },
        )

        // --------------------------------------------- нижняя панель действий

        probes += Probe(
            "ref_bottom_app_bar",
            inflater.inflate(R.layout.probe_bottom_app_bar, null).also { view ->
                val bar = view as BottomAppBar
                bar.menu.add(Menu.NONE, 1, Menu.NONE, "Edit")
                    .setIcon(R.drawable.probe_ic_edit)
                    .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                bar.menu.add(Menu.NONE, 2, Menu.NONE, "Share")
                    .setIcon(R.drawable.probe_ic_share)
                    .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                bar.menu.add(Menu.NONE, 3, Menu.NONE, "Delete")
                    .setIcon(R.drawable.probe_ic_delete)
                    .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            },
            WIDE_DP,
        )

        return probes
    }

    private const val ITEM_HOME = 1

    private fun addItems(menu: Menu) {
        menu.add(Menu.NONE, ITEM_HOME, Menu.NONE, "Home")
            .setIcon(R.drawable.probe_ic_home)
        menu.add(Menu.NONE, 2, Menu.NONE, "Favorites")
            .setIcon(R.drawable.probe_ic_favorite)
        menu.add(Menu.NONE, 3, Menu.NONE, "Settings")
            .setIcon(R.drawable.probe_ic_settings)
    }
}
