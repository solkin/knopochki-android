package com.tomclaw.knopochki.demo

import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.FlowRow
import com.tomclaw.knopochki.core.Insets
import com.tomclaw.knopochki.core.LazyColumn
import com.tomclaw.knopochki.core.LazyGrid
import com.tomclaw.knopochki.core.LazyList
import com.tomclaw.knopochki.core.ListAdapter
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Row
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.Button
import com.tomclaw.knopochki.widget.ButtonStyle
import com.tomclaw.knopochki.widget.ListItem
import com.tomclaw.knopochki.widget.Surface
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextStyle
import com.tomclaw.knopochki.widget.TopAppBar
import com.tomclaw.knopochki.widget.TopAppBarSize

/** Изменяемая строка списка — на ней показываются granular-правки. */
private data class ListRow(val id: Long, val title: String, val detail: String?)

/**
 * Раздел списков. Заново создаётся при каждом заходе, поэтому состояние
 * данных живёт прямо здесь, в замыканиях, — повторный вход начинает с чистого.
 *
 * Сверху панель granular-правок, под ней виртуализованный список: вставка и
 * удаление выше видимой области не сдвигают прокрутку, а «перезагрузка» по
 * стабильным id удерживает ту же строку. Ниже — переходы к спискам на
 * 10 000 строк и к сетке на том же движке.
 */
fun listsScreen(host: DemoHost): Node {
    val data = ArrayList<ListRow>()
    var idSeq = 0L
    for (i in 1..200) {
        data.add(ListRow(idSeq++, "Row #$i", if (i % 4 == 0) "with detail" else null))
    }
    var seq = 0

    val list: LazyList = LazyColumn(object : ListAdapter {
        override val count get() = data.size
        override fun createRow(type: Int): Node = ListItem("")
        override fun itemId(index: Int): Long = data[index].id
        override fun bindRow(row: Node, index: Int) {
            val item = row as ListItem
            item.headline = data[index].title
            item.supporting = data[index].detail
            item.onClick = { host.snack("Tapped: ${data[index].title}") }
        }
    })
    // Долгое нажатие поднимает строку, перетаскивание переставляет.
    list.onMove = { from, to -> data.add(to, data.removeAt(from)) }

    val controls = FlowRow(spacingDp = 8f, lineSpacingDp = 8f)
        .add(Button("+ top", ButtonStyle.TONAL) {
            data.add(0, ListRow(idSeq++, "Inserted ${++seq}", null))
            list.notifyItemInserted(0)
            host.snack("Inserted at top — the position did not jump")
        })
        .add(Button("– first", ButtonStyle.TONAL) {
            if (data.isNotEmpty()) {
                data.removeAt(0)
                list.notifyItemRemoved(0)
            }
        })
        .add(Button("0 → 8", ButtonStyle.TONAL) {
            if (data.size >= 9) {
                data.add(8, data.removeAt(0))
                list.notifyItemMoved(0, 8)
            }
        })
        .add(Button("edit", ButtonStyle.TONAL) {
            if (data.isNotEmpty()) {
                data[0] = data[0].copy(title = "Changed ${++seq}", detail = null)
                list.notifyItemChanged(0)
            }
        })
        .add(Button("reload", ButtonStyle.TONAL) {
            data.reverse()
            list.notifyDataChanged()
            host.snack("Reversed — stayed on the same row by id")
        })

    val links = Row(spacingDp = 8f)
        .add(Button("10 000 rows", ButtonStyle.FILLED) { host.push(bigListScreen(host)) }, weight = 1f)
        .add(Button("Grid", ButtonStyle.FILLED) { host.push(gridScreen(host)) }, weight = 1f)

    val appBar = TopAppBar(
        title = "Lists & grids",
        navigationIcon = Icons.ARROW_BACK,
        navigationLabel = "Back",
        onNavigationClick = { host.pop() },
    )
    return Column()
        .add(appBar)
        .add(Column(paddingDp = 12f, spacingDp = 12f).add(controls).add(links))
        .addFilling(Insets(list))
}

/** Список на 10 000 строк, живущий на горстке узлов через пул. */
private fun bigListScreen(host: DemoHost): Node {
    val appBar = TopAppBar(
        title = "10 000 rows",
        size = TopAppBarSize.LARGE,
        navigationIcon = Icons.ARROW_BACK,
        navigationLabel = "Back",
        onNavigationClick = { host.pop() },
    )
    val list = LazyColumn(object : ListAdapter {
        override val count = 10_000
        override fun createRow(type: Int): Node = ListItem("")
        override fun bindRow(row: Node, index: Int) {
            val item = row as ListItem
            item.headline = "Row ${index + 1}"
            item.supporting = if ((index + 1) % 4 == 0) "with detail" else null
            item.onClick = { host.snack("Row ${index + 1}") }
        }
    })
    list.nested = appBar
    list.onScroll = appBar::onContentScrolled
    return Column()
        .add(appBar)
        .addFilling(Insets(list))
}

/** Сетка на том же движке: линия сетки — это строка списка. */
private fun gridScreen(host: DemoHost): Node {
    val appBar = TopAppBar(
        title = "Grid",
        navigationIcon = Icons.ARROW_BACK,
        navigationLabel = "Back",
        onNavigationClick = { host.pop() },
    )
    val grid = LazyGrid(
        adapter = object : ListAdapter {
            override val count = 10_000
            override fun createRow(type: Int): Node = Surface(
                Column(spacingDp = 4f, paddingDp = 12f)
                    .add(Text("", TextStyle.TITLE_MEDIUM, Role.ON_SECONDARY_CONTAINER))
                    .add(Text("", TextStyle.BODY_SMALL, Role.ON_SECONDARY_CONTAINER)),
                Role.SECONDARY_CONTAINER,
                Shape.MEDIUM,
                0f,
            )

            override fun bindRow(row: Node, index: Int) {
                val body = (row as Surface).content as Column
                (body.childAt(0) as Text).text = "#${index + 1}"
                (body.childAt(1) as Text).text = "cell"
            }
        },
        spanCount = 3,
        spacingDp = 8f,
        lineSpacingDp = 8f,
    )
    grid.nested = appBar
    grid.onScroll = appBar::onContentScrolled
    return Column()
        .add(appBar)
        .addFilling(Insets(Column(paddingDp = 12f).addFilling(grid)))
}
