package com.tomclaw.knopochki.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.tomclaw.knopochki.core.Alignment
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.FlowRow
import com.tomclaw.knopochki.core.Frame
import com.tomclaw.knopochki.core.ImeAction
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.LazyRow
import com.tomclaw.knopochki.core.ListAdapter
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Pager
import com.tomclaw.knopochki.core.Popup
import com.tomclaw.knopochki.core.Row
import com.tomclaw.knopochki.core.Scroll
import com.tomclaw.knopochki.core.Spacer
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.Button
import com.tomclaw.knopochki.widget.ButtonStyle
import com.tomclaw.knopochki.widget.Checkbox
import com.tomclaw.knopochki.widget.Chip
import com.tomclaw.knopochki.widget.ChipStyle
import com.tomclaw.knopochki.widget.Divider
import com.tomclaw.knopochki.widget.ExtendedFab
import com.tomclaw.knopochki.widget.Fab
import com.tomclaw.knopochki.widget.FabSize
import com.tomclaw.knopochki.widget.SegmentedButton
import com.tomclaw.knopochki.widget.Icon
import com.tomclaw.knopochki.widget.IconButton
import com.tomclaw.knopochki.widget.IconButtonStyle
import com.tomclaw.knopochki.widget.Image
import com.tomclaw.knopochki.widget.ImageScale
import com.tomclaw.knopochki.widget.ListItem
import com.tomclaw.knopochki.widget.Menu
import com.tomclaw.knopochki.widget.BottomAppBar
import com.tomclaw.knopochki.widget.NavigationBar
import com.tomclaw.knopochki.widget.NavigationRail
import com.tomclaw.knopochki.widget.Pressable
import com.tomclaw.knopochki.widget.Progress
import com.tomclaw.knopochki.widget.ProgressStyle
import com.tomclaw.knopochki.widget.Radio
import com.tomclaw.knopochki.widget.RadioGroup
import com.tomclaw.knopochki.widget.Slider
import com.tomclaw.knopochki.widget.Surface
import com.tomclaw.knopochki.widget.Switch
import com.tomclaw.knopochki.widget.Tabs
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextField
import com.tomclaw.knopochki.widget.TextFieldStyle
import com.tomclaw.knopochki.widget.TextStyle
import com.tomclaw.knopochki.widget.TopAppBar

/**
 * Всё, что разделу нужно от приложения-хоста: наложения живут над всем
 * деревом, поэтому их держит [MainActivity], а разделы только просят.
 */
interface DemoHost {
    val popups: Popup
    fun snack(text: String, action: String? = null, onAction: (() -> Unit)? = null)
    fun push(screen: Node)
    fun pop()
    fun showDialog()
    fun showSheet()
    fun applySkin(palette: Palette)
    fun applyDynamic()
    fun toggleDark()
}

/** Пункт разводящего экрана: иконка, заголовок, пояснение и сам экран. */
class DemoSection(
    val icon: Glyph,
    val title: String,
    val summary: String,
    val screen: (DemoHost) -> Node,
)

/** Каталог разделов. Разводящий экран строится прямо из него. */
val demoSections: List<DemoSection> = listOf(
    DemoSection(Icons.ADD, "Buttons", "Filled, tonal, icon buttons, FAB and chips") { buttonsScreen(it) },
    DemoSection(Icons.CHECK, "Selection", "Switches, checkboxes, radios and a slider") { selectionScreen(it) },
    DemoSection(Icons.EDIT, "Text input", "System editor: password, multiline, IME actions") { inputScreen(it) },
    DemoSection(Icons.MENU, "Lists & grids", "10 000 rows on 16 nodes, with granular edits") { listsScreen(it) },
    DemoSection(Icons.VISIBILITY, "Layout", "Weights, spacer, flow, alignment and images") { layoutScreen(it) },
    DemoSection(Icons.HOME, "Navigation", "Tabs, pager and a navigation bar") { navigationScreen(it) },
    DemoSection(Icons.NOTIFICATIONS, "Overlays", "Dialog, bottom sheet, snackbar and menu") { overlaysScreen(it) },
    DemoSection(Icons.REFRESH, "Progress", "Linear and circular, determinate or not") { progressScreen(it) },
    DemoSection(Icons.FAVORITE, "Theming", "Swap the 312-byte skin and morph it live") { themingScreen(it) },
)

// ------------------------------------------------------------- каркас раздела

/**
 * Экран раздела: шапка с возвратом и прокручиваемая лента карточек. Возврат
 * работает и кнопкой шапки, и свайпом от края (это уже [Navigator]).
 */
fun sectionScreen(host: DemoHost, title: String, build: Column.() -> Unit): Node {
    val appBar = TopAppBar(
        title = title,
        navigationIcon = Icons.ARROW_BACK,
        navigationLabel = "Back",
        onNavigationClick = { host.pop() },
    )
    val content = Column(spacingDp = 16f, paddingDp = 20f).apply(build)
    val scroll = Scroll(Insets(content))
    scroll.nested = appBar
    scroll.onScroll = appBar::onContentScrolled
    return Column()
        .add(appBar)
        .addFilling(scroll)
}

/** Карточка: заголовок и тело на контейнерной подложке. */
fun card(title: String, spacingDp: Float = 10f, build: Column.() -> Unit): Node {
    val body = Column(spacingDp = spacingDp)
    body.add(Text(title, TextStyle.TITLE_MEDIUM, Role.ON_SURFACE))
    body.build()
    return Surface(body, Role.SURFACE_CONTAINER, Shape.LARGE, 16f)
}

// ------------------------------------------------------------------- кнопки

fun buttonsScreen(host: DemoHost): Node = sectionScreen(host, "Buttons") {
    add(card("Common buttons") {
        add(
            Row(spacingDp = 8f)
                .add(Button("Filled", ButtonStyle.FILLED) { host.snack("Filled") })
                .add(Button("Tonal", ButtonStyle.TONAL) { host.snack("Tonal") })
                .add(Button("Text", ButtonStyle.TEXT) { host.snack("Text") })
        )
        add(
            Row(spacingDp = 8f)
                .add(Button("Elevated", ButtonStyle.ELEVATED) { host.snack("Elevated") })
                .add(Button("Outlined", ButtonStyle.OUTLINED) { host.snack("Outlined") })
        )
        add(Text("Disabled", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row(spacingDp = 8f)
                .add(Button("Filled", ButtonStyle.FILLED, enabled = false) {})
                .add(Button("Outlined", ButtonStyle.OUTLINED, enabled = false) {})
        )
        // Реактивный enabled: переключатель гасит и зажигает кнопку на лету.
        val toggleable = Button("Enabled", ButtonStyle.FILLED) { host.snack("Tapped") }
        add(Text("Reactive enabled", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row(spacingDp = 12f)
                .add(toggleable, align = Alignment.CENTER)
                .add(Switch("On", checked = true) { toggleable.enabled = it }, align = Alignment.CENTER)
        )
    })
    add(card("Icon buttons") {
        val overflow = IconButton(Icons.MORE_VERT, IconButtonStyle.STANDARD) {}
        overflow.accessibilityLabel = "More"
        overflow.onClick = {
            Menu(host.popups)
                .item("Refresh", Icons.REFRESH) { host.snack("Refresh") }
                .item("Share", Icons.SHARE) { host.snack("Shared") }
                .divider()
                .item("Delete", Icons.DELETE) { host.snack("Deleted") }
                .showAt(overflow)
        }
        add(
            Row(spacingDp = 8f)
                .add(iconButton(host, Icons.FAVORITE, IconButtonStyle.FILLED, "Favorite"))
                .add(iconButton(host, Icons.SHARE, IconButtonStyle.TONAL, "Share"))
                .add(iconButton(host, Icons.DELETE, IconButtonStyle.OUTLINED, "Delete"))
                .add(overflow)
        )
    })
    add(card("Floating action button") {
        add(
            Row(spacingDp = 16f)
                .add(Fab("+", FabSize.STANDARD) { host.snack("Primary action") }, align = Alignment.CENTER)
                .add(Fab("★", FabSize.SMALL) { host.snack("Secondary action") }, align = Alignment.CENTER)
        )
        add(Text("Extended — the action names itself", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row(spacingDp = 16f)
                .add(
                    ExtendedFab("Compose", Icons.EDIT) { host.snack("Compose") },
                    align = Alignment.CENTER,
                )
                .add(ExtendedFab("Save") { host.snack("Saved") }, align = Alignment.CENTER)
        )
    })
    add(card("Segmented button") {
        add(Text("One of several — a value, not a section", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        val ranges = listOf("Day", "Week", "Month")
        add(
            SegmentedButton { index, _ -> host.snack(ranges[index]) }
                .segment(ranges[0])
                .segment(ranges[1], checked = true)
                .segment(ranges[2])
        )
        add(Text("Multi-select keeps a set, not a choice", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri")
        add(
            SegmentedButton(multiSelect = true) { index, checked ->
                host.snack(if (checked) days[index] else "${days[index]} off")
            }
                .segment(days[0], checked = true)
                .segment(days[1])
                .segment(days[2], checked = true)
                .segment(days[3])
                .segment(days[4])
        )
    })
    add(card("Chips") {
        add(Text("Scroll sideways — filters ride a horizontal list", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        val filters = listOf(
            "All", "Unread", "Important", "Attachments",
            "Starred", "Drafts", "Sent", "Archive",
        )
        val picked = BooleanArray(filters.size).also { it[0] = true }
        lateinit var chips: com.tomclaw.knopochki.core.LazyList
        chips = LazyRow(
            adapter = object : ListAdapter {
                override val count = filters.size
                override fun createRow(type: Int): Node = Chip("")
                override fun bindRow(row: Node, index: Int) {
                    val chip = row as Chip
                    chip.onCheckedChange = null
                    chip.label = filters[index]
                    chip.checked = picked[index]
                    chip.onCheckedChange = { value ->
                        picked[index] = value
                        chips.notifyRowsChanged()
                    }
                }
            },
            spacingDp = 8f,
        )
        add(chips)

        add(Text("Four families, four sets of paddings", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        val row = FlowRow(spacingDp = 8f, lineSpacingDp = 8f)
        row.add(
            Chip("Assist", style = ChipStyle.ASSIST, icon = Icons.FAVORITE) {
                host.snack("Assist")
            }
        )
        row.add(Chip("Suggestion", style = ChipStyle.SUGGESTION) { host.snack("Suggestion") })
        // Введённый чип убирает себя сам — ровно то, ради чего у него крестик.
        val input = Chip("Alice", style = ChipStyle.INPUT, icon = Icons.PERSON)
        input.onClose = {
            row.clear()
            host.snack("Removed")
        }
        row.add(input)
        add(row)
    })
}

private fun iconButton(host: DemoHost, icon: Glyph, style: IconButtonStyle, label: String) =
    IconButton(icon, style) { host.snack(label) }.also { it.accessibilityLabel = label }

// -------------------------------------------------------------------- выбор

fun selectionScreen(host: DemoHost): Node = sectionScreen(host, "Selection") {
    add(card("Toggles") {
        add(Switch("Notifications", checked = true))
        add(Switch("Auto-download"))
        add(Checkbox("Sync", checked = true))
        add(Checkbox("Wi-Fi only"))
        val group = RadioGroup()
        add(Radio("Every hour", group, checked = true))
        add(Radio("Once a day", group))
        add(Checkbox("Unavailable option", checked = true, enabled = false))
    })
    add(card("Slider") {
        val label = Text("40 of 100", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
        add(label)
        val slider = Slider(value = 40f, valueRange = 0f..100f) { value ->
            label.text = "${value.toInt()} of 100"
        }
        // Без подписи ползунок невидим и для TalkBack, и для обхода с клавиатуры.
        slider.accessibilityLabel = "Volume"
        add(slider)
    })
}

// -------------------------------------------------------------------- ввод

fun inputScreen(host: DemoHost): Node = sectionScreen(host, "Text input") {
    add(card("Filled") {
        add(
            Text(
                "The M3 default: a tinted container and an underline, no cutout to draw",
                TextStyle.BODY_SMALL,
                Role.ON_SURFACE_VARIANT,
            )
        )
        add(TextField(label = "Name", style = TextFieldStyle.FILLED, imeAction = ImeAction.NEXT))
        add(
            TextField(
                label = "City",
                text = "Amsterdam",
                style = TextFieldStyle.FILLED,
                imeAction = ImeAction.DONE,
            )
        )
    })
    add(card("Outlined") {
        add(TextField(label = "Name", containerRole = Role.SURFACE_CONTAINER, imeAction = ImeAction.NEXT))
        lateinit var server: TextField
        server = TextField(
            label = "Server",
            text = "im.tomclaw.com",
            containerRole = Role.SURFACE_CONTAINER,
            imeAction = ImeAction.GO,
            onAction = { host.snack("Connecting to ${server.value}") },
        )
        add(server)
        add(
            TextField(
                label = "Password",
                containerRole = Role.SURFACE_CONTAINER,
                password = true,
                imeAction = ImeAction.DONE,
            )
        )
        add(
            TextField(
                label = "Note",
                containerRole = Role.SURFACE_CONTAINER,
                singleLine = false,
                minLines = 3,
            )
        )
        add(
            Text(
                "Text is driven by a real system EditText — with autocorrect, selection and " +
                    "clipboard. The keyboard action reaches the field.",
                TextStyle.BODY_SMALL,
                Role.ON_SURFACE_VARIANT,
            )
        )
    })
}

// ------------------------------------------------------------------ компоновка

fun layoutScreen(host: DemoHost): Node = sectionScreen(host, "Layout") {
    add(card("Weights & alignment") {
        add(Text("Weights 1 : 2 : 1", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row(spacingDp = 8f)
                .add(Button("One", ButtonStyle.TONAL) { host.snack("Weight 1") }, weight = 1f)
                .add(Button("Two", ButtonStyle.FILLED) { host.snack("Weight 2") }, weight = 2f)
                .add(Button("Three", ButtonStyle.TONAL) { host.snack("Weight 1") }, weight = 1f)
        )
        add(Text("A spacer pushes to the edges", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row()
                .add(Text("Left", TextStyle.BODY_MEDIUM, Role.ON_SURFACE))
                .add(Spacer(), weight = 1f)
                .add(Text("Right", TextStyle.BODY_MEDIUM, Role.ON_SURFACE))
        )
        add(Text("Wrapping onto new lines", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            FlowRow(spacingDp = 8f, lineSpacingDp = 8f).also { flow ->
                for (tag in listOf("Work", "Personal", "Urgent", "Later", "Bills", "Trips", "Recipes", "Links")) {
                    flow.add(Chip(tag))
                }
            }
        )
        add(Text("Cross-axis alignment", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Row(spacingDp = 8f)
                .add(Fab("+") { host.snack("Top") }, align = Alignment.START)
                .add(Chip("Center"), align = Alignment.CENTER)
                .add(Chip("Bottom"), align = Alignment.END)
        )
    })
    add(card("Pressable — any node clickable") {
        add(
            Text(
                "Ripple, focus, keyboard and accessibility on any node",
                TextStyle.BODY_SMALL,
                Role.ON_SURFACE_VARIANT,
            )
        )
        add(
            Pressable(
                content = Column(spacingDp = 2f)
                    .add(Text("Card", TextStyle.BODY_LARGE, Role.ON_SURFACE))
                    .add(Text("Elevated, with ripple", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)),
                containerRole = Role.SURFACE_CONTAINER_LOW,
                cornerToken = Shape.MEDIUM,
                paddingDp = 16f,
                elevationLevel = Elevation.LEVEL_1,
                onClick = { host.snack("Card tapped") },
            )
        )
        add(
            Pressable(
                content = Text("Row without a background", TextStyle.BODY_LARGE, Role.ON_SURFACE),
                paddingDp = 12f,
                onClick = { host.snack("Row tapped") },
            )
        )
    })
    add(card("List items", spacingDp = 0f) {
        add(
            ListItem(
                "With icon and chevron",
                "Leading and trailing slots",
                leading = Icon(Icons.PERSON),
                trailing = Icon(Icons.CHEVRON_RIGHT, role = Role.ON_SURFACE_VARIANT),
            ) { host.snack("Row with slots") }
        )
        add(Divider())
        add(ListItem("Leading slot only", leading = Icon(Icons.STAR)) { host.snack("One row") })
    })
    add(card("Image & text") {
        add(
            Row(spacingDp = 12f)
                .add(Frame(Image(sampleImage, ImageScale.FIT, Shape.MEDIUM), widthDp = 120f, heightDp = 120f))
                .add(Frame(Image(sampleImage, ImageScale.CROP, Shape.MEDIUM), widthDp = 120f, heightDp = 120f))
        )
        add(Frame(Image(sampleImage, ImageScale.CROP, Shape.MEDIUM), aspectRatio = 16f / 9f))
        add(
            Text(
                "A long line that does not fit in the two lines it is given, so it is cut with an " +
                    "ellipsis exactly the way the system TextView does it.",
                TextStyle.BODY_MEDIUM,
                Role.ON_SURFACE_VARIANT,
                maxLines = 2,
                ellipsize = true,
            )
        )
    })
}

/** Готовый растр под демонстрацию — генерируем, чтобы не тащить ассет. */
private val sampleImage: Bitmap by lazy {
    val w = 480
    val h = 300
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(
        0f, 0f, w.toFloat(), h.toFloat(),
        0xFF6750A4.toInt(), 0xFFE8DEF8.toInt(), Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    paint.shader = null
    paint.color = 0xFFFFFFFF.toInt()
    canvas.drawCircle(w / 2f, h / 2f, 96f, paint)
    paint.color = 0xFF381E72.toInt()
    canvas.drawCircle(w / 2f, h / 2f, 60f, paint)
    bmp
}

// ------------------------------------------------------------------ навигация

fun navigationScreen(host: DemoHost): Node = sectionScreen(host, "Navigation") {
    add(card("Tabs") {
        val page = Text("Overview", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
        add(
            Tabs()
                .tab("Overview") { page.text = "Overview" }
                .tab("Files") { page.text = "Files" }
                .tab("Shared") { page.text = "Shared" }
        )
        add(page)
    })
    add(card("Pager") {
        add(Text("Drag sideways — it settles onto a page", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(
            Pager(object : ListAdapter {
                override val count = 5
                override fun createRow(type: Int): Node = Surface(
                    Column(spacingDp = 4f, paddingDp = 24f)
                        .add(Text("", TextStyle.TITLE_MEDIUM, Role.ON_SECONDARY_CONTAINER))
                        .add(Text("", TextStyle.BODY_SMALL, Role.ON_SECONDARY_CONTAINER)),
                    Role.SECONDARY_CONTAINER,
                    Shape.MEDIUM,
                    0f,
                )

                override fun bindRow(row: Node, index: Int) {
                    val body = (row as Surface).content as Column
                    (body.childAt(0) as Text).text = "Page ${index + 1}"
                    (body.childAt(1) as Text).text = "of 5"
                }
            })
        )
    })
    add(Text("Navigation bar", TextStyle.TITLE_MEDIUM, Role.ON_SURFACE))
    val label = Text("Home", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
    add(label)
    lateinit var navBar: NavigationBar
    navBar = NavigationBar()
        .item(Icons.HOME, "Home") { label.text = "Home" }
        .item(Icons.STAR, "Saved") { label.text = "Saved"; navBar.hideBadge(1) }
        .item(Icons.SETTINGS, "Settings") { label.text = "Settings" }
    navBar.showBadge(1, 5)
    add(navBar)

    add(Text("Navigation rail", TextStyle.TITLE_MEDIUM, Role.ON_SURFACE))
    add(
        Text(
            "The same role on a wide screen: it takes width, which there is plenty of, " +
                "instead of height, of which there is not.",
            TextStyle.BODY_SMALL,
            Role.ON_SURFACE_VARIANT,
        )
    )
    val railLabel = Text("Home", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
    lateinit var rail: NavigationRail
    rail = NavigationRail(header = Fab("+", FabSize.SMALL) { host.snack("New") })
        .item(Icons.HOME, "Home") { railLabel.text = "Home" }
        .item(Icons.STAR, "Saved") { railLabel.text = "Saved"; rail.hideBadge(1) }
        .item(Icons.SETTINGS, "Settings") { railLabel.text = "Settings" }
    rail.showBadge(1, 3)
    // Панель живёт во всю высоту, поэтому в прокручиваемой колонке ей нужна
    // своя коробка — иначе она вытянется на весь список разделов.
    add(
        Row(spacingDp = 16f)
            .add(Surface(rail, Role.SURFACE, Shape.MEDIUM, paddingDp = 0f))
            .add(railLabel, align = Alignment.CENTER)
    )

    add(Text("Bottom app bar", TextStyle.TITLE_MEDIUM, Role.ON_SURFACE))
    add(
        Text(
            "Actions over what is already open — not sections. It changes with the screen.",
            TextStyle.BODY_SMALL,
            Role.ON_SURFACE_VARIANT,
        )
    )
    add(
        BottomAppBar(fab = Fab("+", FabSize.STANDARD) { host.snack("New") })
            .action(Icons.EDIT, "Edit") { host.snack("Edit") }
            .action(Icons.SHARE, "Share") { host.snack("Share") }
            .action(Icons.DELETE, "Delete") { host.snack("Delete") }
    )
}

// ------------------------------------------------------------- поверх экрана

fun overlaysScreen(host: DemoHost): Node = sectionScreen(host, "Overlays") {
    add(card("Show above the screen", spacingDp = 0f) {
        add(ListItem("Dialog", "Modal, with a scrim") { host.showDialog() })
        add(Divider())
        add(ListItem("Bottom sheet", "Drags down") { host.showSheet() })
        add(Divider())
        add(
            ListItem("Snackbar", "With an action") {
                host.snack("Message sent", "Undo") { host.snack("Undone") }
            }
        )
        add(Divider())
        val menuRow = ListItem("Menu", "Anchored to this row")
        menuRow.onClick = {
            Menu(host.popups)
                .item("Refresh", Icons.REFRESH) { host.snack("Refresh") }
                .item("Share", Icons.SHARE) { host.snack("Shared") }
                .divider()
                .item("Delete", Icons.DELETE) { host.snack("Deleted") }
                .showAt(menuRow)
        }
        add(menuRow)
    })
}

// -------------------------------------------------------------------- прогресс

fun progressScreen(host: DemoHost): Node = sectionScreen(host, "Progress") {
    add(card("Indicators") {
        add(Text("Determinate and indeterminate", TextStyle.BODY_SMALL, Role.ON_SURFACE_VARIANT))
        add(Progress(ProgressStyle.LINEAR, progress = 0.6f))
        add(Progress(ProgressStyle.LINEAR, indeterminate = true))
        add(
            Row(spacingDp = 16f)
                .add(Progress(ProgressStyle.CIRCULAR, progress = 0.35f))
                .add(Progress(ProgressStyle.CIRCULAR, indeterminate = true))
        )
    })
}

// ---------------------------------------------------------------------- скины

fun themingScreen(host: DemoHost): Node = sectionScreen(host, "Theming") {
    add(card("Skins") {
        add(
            Text(
                "The whole look is a palette of 78 numbers — 312 bytes. Swapping it morphs the " +
                    "app frame by frame; neither the View system nor Compose does that.",
                TextStyle.BODY_SMALL,
                Role.ON_SURFACE_VARIANT,
            )
        )
        add(
            Row(spacingDp = 8f)
                .add(Button("Material You", ButtonStyle.TONAL) { host.applyDynamic() })
                .add(Button("M3 baseline", ButtonStyle.TONAL) { host.applySkin(Palette.BASELINE) })
        )
        add(
            Row(spacingDp = 8f)
                .add(Button("Retro TCUILite", ButtonStyle.TONAL) { host.applySkin(Palette.fromSeed(RETRO_SEED)) })
                .add(Button("Toggle dark", ButtonStyle.OUTLINED) { host.toggleDark() })
        )
    })
}

/** Затравка ретро-скина — цвет софт-панели из темы TCUILite по умолчанию. */
const val RETRO_SEED: Int = 0xFFA575BD.toInt()
