package com.tomclaw.knopochki.demo

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowInsetsController
import java.util.Locale
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.Scroll
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.NavigationBar
import com.tomclaw.knopochki.widget.Tabs
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextStyle
import com.tomclaw.knopochki.widget.TopAppBar

/**
 * Временная площадка для проверки навигации и вкладок на устройстве.
 *
 * Отдельная активность, чтобы не трогать демо: MainActivity правят
 * параллельно, и общий файл пришлось бы делить.
 *
 * Экран собран так, чтобы обе анимации было видно сразу: полоса вкладок
 * сверху, пилюля нижней навигации снизу, а между ними подпись с текущим
 * выбором — по ней видно, что колбэки доходят.
 */
class NavProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val view = KnopochkiView(uiContext())
        val state = Text("Вкладка: Обзор · Пункт: Главная", TextStyle.BODY_LARGE)

        var tabName = "Обзор"
        var itemName = "Главная"
        fun update() {
            state.text = "Вкладка: $tabName · Пункт: $itemName"
        }

        // Три вкладки в ширину экрана — режим равных долей.
        val tabs = Tabs()
            .tab("Обзор") { tabName = "Обзор"; update() }
            .tab("Уведомления") { tabName = "Уведомления"; update() }
            .tab("Файлы") { tabName = "Файлы"; update() }

        // Семь вкладок в ширину не помещаются — ряд становится лентой.
        val scrollableTabs = Tabs()
            .tab("Все")
            .tab("Непрочитанные")
            .tab("Избранные")
            .tab("Черновики")
            .tab("Отправленные")
            .tab("Архив")
            .tab("Корзина")

        // Ряд с иконками — 64dp вместо 48dp.
        val iconTabs = Tabs()
            .tab("Люди", Icons.PERSON)
            .tab("Звёзды", Icons.STAR)
            .tab("Сердца", Icons.FAVORITE)

        val bar = NavigationBar()
            .item(Icons.HOME, "Главная") { itemName = "Главная"; update() }
            .item(Icons.SEARCH, "Поиск") { itemName = "Поиск"; update() }
            .item(Icons.FAVORITE, "Избранное") { itemName = "Избранное"; update() }
            .item(Icons.NOTIFICATIONS, "Уведомления") { itemName = "Уведомления"; update() }
            .item(Icons.SETTINGS, "Настройки") { itemName = "Настройки"; update() }

        val content = Column(spacingDp = 16f, paddingDp = 20f)
            .add(state)
            .add(
                Text(
                    "Ниже лента: семь вкладок в ширину не помещаются и прокручиваются.",
                    TextStyle.BODY_SMALL,
                    Role.ON_SURFACE_VARIANT,
                )
            )
            .add(scrollableTabs)
            .add(
                Text(
                    "Ряд с иконками — 64dp вместо 48dp.",
                    TextStyle.BODY_SMALL,
                    Role.ON_SURFACE_VARIANT,
                )
            )
            .add(iconTabs)

        view.root = Column()
            .add(TopAppBar("Навигация и вкладки"))
            .add(tabs)
            // Нижнюю вставку содержимое не трогает: её забирает панель.
            .addFilling(Scroll(Insets(content, applyBottom = false)))
            .add(bar)

        setContentView(view)
        makeSystemBarsTransparent()
    }

    /**
     * Зеркальная вёрстка по требованию: `am start … --ez rtl true`.
     *
     * Штатный переключатель разработчика (`debug.force_rtl`) на свежих
     * сборках до приложения не доходит, а менять локаль всего устройства
     * ради одного экрана слишком грубо. Направление берётся из контекста,
     * поэтому достаточно подсунуть узлам контекст с другой конфигурацией.
     */
    private fun uiContext(): Context {
        if (!intent.getBooleanExtra("rtl", false)) return this
        val config = Configuration(resources.configuration)
        config.setLayoutDirection(Locale.forLanguageTag("ar"))
        return createConfigurationContext(config)
    }

    /** Edge-to-edge: без него нижняя вставка нулевая и проверять нечего. */
    @Suppress("DEPRECATION")
    private fun makeSystemBarsTransparent() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        }
    }
}
