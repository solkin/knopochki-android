package com.tomclaw.knopochki.demo

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowInsetsController
import android.window.OnBackInvokedDispatcher
import com.tomclaw.knopochki.core.Box
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.core.LazyColumn
import com.tomclaw.knopochki.core.ListAdapter
import com.tomclaw.knopochki.core.Navigator
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Popup
import com.tomclaw.knopochki.core.Scroll
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.theme.SystemPalette
import com.tomclaw.knopochki.widget.BottomSheet
import com.tomclaw.knopochki.widget.Dialog
import com.tomclaw.knopochki.widget.Icon
import com.tomclaw.knopochki.widget.ListItem
import com.tomclaw.knopochki.widget.Menu
import com.tomclaw.knopochki.widget.Snackbar
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextStyle
import com.tomclaw.knopochki.widget.TopAppBar

/**
 * Демонстрация Knopochki.
 *
 * Разводящий экран перечисляет разделы; каждый раздел — отдельный экран
 * в стеке [Navigator] с возвратом кнопкой, свайпом от края и системной
 * кнопкой «назад». Наложения (диалог, нижний лист, снэкбар, меню) живут
 * над всем деревом и здесь же, в хосте: разделы только просят их показать
 * через [DemoHost].
 */
class MainActivity : Activity(), DemoHost {

    private lateinit var view: KnopochkiView
    private lateinit var navigator: Navigator
    private lateinit var dialog: Dialog
    private lateinit var sheet: BottomSheet

    override val popups = Popup()
    private val snackbar = Snackbar()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        view = KnopochkiView(this)
        dialog = Dialog("Delete draft?", "It cannot be restored.")
            .addAction("Cancel")
            .addAction("Delete") {
                snack("Draft deleted", "Undo") { snack("Restored") }
            }
        sheet = BottomSheet(sheetContent())
        navigator = Navigator(homeScreen())

        view.root = Box()
            .add(navigator)
            .add(popups)
            .add(dialog)
            .add(sheet)
            .add(Insets(snackbar, applyBottom = true, applySides = true))

        setContentView(view)
        setUpBackHandling()
        makeSystemBarsTransparent()
    }

    // ------------------------------------------------------- разводящий экран

    private fun homeScreen(): Node {
        val appBar = TopAppBar(title = "Knopochki")
        appBar.action(Icons.FAVORITE, "Skin") { showSkinMenu(appBar) }

        val content = Column()
        content.add(
            Column(paddingDp = 20f, spacingDp = 4f).add(
                Text(
                    "One Canvas, zero dependencies. The whole look is a palette of 78 " +
                        "numbers — 312 bytes — swappable at runtime.",
                    TextStyle.BODY_MEDIUM,
                    Role.ON_SURFACE_VARIANT,
                )
            )
        )
        for (section in demoSections) {
            content.add(
                ListItem(
                    section.title,
                    section.summary,
                    leading = Icon(section.icon),
                    trailing = Icon(Icons.CHEVRON_RIGHT, role = Role.ON_SURFACE_VARIANT),
                ) { push(section.screen(this@MainActivity)) }
            )
        }

        val scroll = Scroll(Insets(content))
        scroll.nested = appBar
        scroll.onScroll = appBar::onContentScrolled
        return Column()
            .add(appBar)
            .addFilling(scroll)
    }

    private fun showSkinMenu(appBar: TopAppBar) {
        val anchor = appBar.lastAction ?: return
        Menu(popups)
            .item("Material You", Icons.FAVORITE) { applyDynamic() }
            .item("M3 baseline", Icons.REFRESH) { applySkin(Palette.BASELINE) }
            .item("Retro TCUILite", Icons.EDIT) { applySkin(Palette.fromSeed(RETRO_SEED)) }
            .divider()
            .item("Toggle dark", Icons.VISIBILITY) { toggleDark() }
            .showAt(anchor)
    }

    /** Пример содержимого нижнего листа: список крутится внутри листа. */
    private fun sheetContent(): Node = Column()
        .add(
            Column(spacingDp = 4f, paddingDp = 16f)
                .add(Text("Save to", TextStyle.TITLE_MEDIUM, Role.ON_SURFACE))
                .add(
                    Text(
                        "The list scrolls inside the sheet; the sheet itself drags down by the handle.",
                        TextStyle.BODY_MEDIUM,
                        Role.ON_SURFACE_VARIANT,
                    )
                )
        )
        .addFilling(
            LazyColumn(object : ListAdapter {
                override val count = 20
                override fun createRow(type: Int): Node = ListItem("")
                override fun bindRow(row: Node, index: Int) {
                    val item = row as ListItem
                    item.headline = "Folder ${index + 1}"
                    item.supporting = "edited today"
                    item.onClick = { sheet.dismiss() }
                }
            })
        )

    // --------------------------------------------------------- DemoHost

    override fun snack(text: String, action: String?, onAction: (() -> Unit)?) {
        if (action != null) {
            snackbar.show(text, action) { onAction?.invoke() }
        } else {
            snackbar.show(text)
        }
    }

    override fun push(screen: Node) {
        navigator.push(screen)
    }

    override fun pop() {
        navigator.pop()
    }

    override fun showDialog() {
        dialog.visible = true
    }

    override fun showSheet() {
        sheet.show()
    }

    override fun applySkin(palette: Palette) {
        view.setSkin(palette, animated = true)
    }

    override fun applyDynamic() {
        val palette = SystemPalette.read(this)
        if (palette == null) {
            snack("Material You needs Android 12")
            return
        }
        applySkin(palette)
    }

    override fun toggleDark() {
        view.isDark = !view.isDark
        updateBarAppearance()
    }

    // ---------------------------------------------------------------- назад

    private fun setUpBackHandling() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                if (!handleBack()) finish()
            }
        }
    }

    @Deprecated("До API 33 другого способа нет")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!handleBack()) super.onBackPressed()
    }

    /** Порядок разбора — от самого верхнего слоя вниз. */
    private fun handleBack(): Boolean = when {
        popups.isShowing -> {
            popups.dismiss(); true
        }

        dialog.visible -> {
            dialog.visible = false; true
        }

        sheet.visible -> {
            sheet.dismiss(); true
        }

        else -> navigator.pop()
    }

    // -------------------------------------------------------- системные панели

    @Suppress("DEPRECATION")
    private fun makeSystemBarsTransparent() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        updateBarAppearance()
    }

    private fun updateBarAppearance() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(
            if (view.isDark) 0 else light,
            light,
        )
    }
}
