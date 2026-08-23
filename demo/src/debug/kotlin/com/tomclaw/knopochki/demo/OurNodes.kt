package com.tomclaw.knopochki.demo

import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.tomclaw.knopochki.core.Alignment
import com.tomclaw.knopochki.core.Column
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Icons
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.widget.Chip
import com.tomclaw.knopochki.widget.ChipStyle
import com.tomclaw.knopochki.widget.ExtendedFab
import com.tomclaw.knopochki.widget.TextField
import com.tomclaw.knopochki.widget.BottomAppBar
import com.tomclaw.knopochki.widget.NavigationRail
import com.tomclaw.knopochki.widget.SegmentedButton
import com.tomclaw.knopochki.widget.TextFieldStyle

/**
 * Хозяин одного узла для замерочного стенда.
 *
 * От `KnopochkiView` отличается тем, чего в нём нет: ни вставок, ни дерева
 * доступности, ни ввода. Сверяется рисунок, и всё лишнее только добавило бы
 * поводов для расхождения.
 *
 * Размер берётся у узла, а не у спецификации. Иначе `wrap_content` у чипа и
 * расширенной кнопки не работал бы вовсе — а собственная ширина у них и есть
 * то, что сверяется.
 */
class NodeProbeView(context: Context, private val node: Node) : View(context) {

    val ui = UiContext(context)

    init {
        // Та же палитра, что и у эталонной темы: baseline с затравкой #6750A4.
        // Сверять два разных Material You бессмысленно.
        ui.setPalette(Palette.BASELINE, dark = false)
        ui.onInvalidate = { invalidate() }
        ui.onRequestLayout = { requestLayout() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        node.measure(ui, widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(node.measuredWidth, node.measuredHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        node.layout(0, 0, r - l, b - t)
    }

    override fun onDraw(canvas: Canvas) {
        ui.needsFrame = false
        node.draw(canvas, ui)
        if (ui.needsFrame) postInvalidateOnAnimation()
    }
}

/**
 * Наша сторона стенда: те же компоненты, собранные на узлах Knopochki.
 *
 * Список идёт парами к [References] — под каждым `ref_*` есть `our_*` с тем
 * же именем и в той же коробке. Так снимки сравниваются напрямую, без
 * подгонки масштаба и смещения.
 */
object OurNodes {

    private const val WIDE_DP = 320f

    fun build(context: Context): List<Probe> {
        val probes = ArrayList<Probe>()

        // ------------------------------------------------------------ чипы

        // Столбец повторяет порядок `probe_chips.xml`: сверять удобно, когда
        // снимки ложатся строка в строку.
        // START, а не растягивание по умолчанию: у чипа сверяется его
        // собственная ширина, и растянутый на всю колонку показал бы не её.
        val chips = Column(spacingDp = 16f)
        listOf(
            Chip("Assist", style = ChipStyle.ASSIST, icon = Icons.FAVORITE),
            Chip("Filter", style = ChipStyle.FILTER),
            Chip("Filter", checked = true, style = ChipStyle.FILTER),
            Chip("Input", style = ChipStyle.INPUT),
            Chip("Input", style = ChipStyle.INPUT, icon = Icons.PERSON),
            Chip("Suggestion", style = ChipStyle.SUGGESTION),
        ).forEach { chips.add(it, align = Alignment.START) }
        probes += Probe("our_chips", NodeProbeView(context, chips), WIDE_DP)

        // ------------------------------------------------------- поля ввода

        listOf(
            "our_filled_field_empty" to TextField("Label", style = TextFieldStyle.FILLED),
            "our_filled_field_value" to
                TextField("Label", text = "Value", style = TextFieldStyle.FILLED),
            "our_outlined_field_empty" to TextField("Label"),
            "our_outlined_field_value" to TextField("Label", text = "Value"),
        ).forEach { (name, field) ->
            probes += Probe(name, NodeProbeView(context, field), WIDE_DP)
        }

        // ------------------------------------------------- расширенный FAB

        probes += Probe(
            "our_extended_fab",
            NodeProbeView(context, ExtendedFab("Compose", icon = Icons.EDIT)),
        )
        probes += Probe(
            "our_extended_fab_plain",
            NodeProbeView(context, ExtendedFab("Compose")),
        )

        // ------------------------------------------- сегментированная кнопка

        probes += Probe(
            "our_segmented",
            NodeProbeView(
                context,
                SegmentedButton()
                    .segment("Day")
                    .segment("Week", checked = true)
                    .segment("Month"),
            ),
            WIDE_DP,
        )

        // ------------------------------------------------ боковая навигация

        val rail = NavigationRail()
            .item(Icons.HOME, "Home")
            .item(Icons.FAVORITE, "Favorites")
            .item(Icons.SETTINGS, "Settings")
        probes += Probe("our_nav_rail", NodeProbeView(context, rail), 80f, 320f)

        // --------------------------------------------- нижняя панель действий

        val bar = BottomAppBar()
            .action(Icons.EDIT, "Edit") {}
            .action(Icons.SHARE, "Share") {}
            .action(Icons.DELETE, "Delete") {}
        probes += Probe("our_bottom_app_bar", NodeProbeView(context, bar), WIDE_DP)

        return probes
    }
}
