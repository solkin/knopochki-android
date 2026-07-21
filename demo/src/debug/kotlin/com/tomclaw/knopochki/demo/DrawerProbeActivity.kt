package com.tomclaw.knopochki.demo

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toolbar
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Row
import com.tomclaw.knopochki.core.KnopochkiView
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.Chip
import com.tomclaw.knopochki.widget.Text
import com.tomclaw.knopochki.widget.TextStyle
import com.tomclaw.knopochki.widget.TopAppBar

/**
 * Замерочный стенд: штатные виджеты платформы против наших.
 *
 * Сверяются две вещи.
 *
 * Первая — подпись, которой не хватило ширины. Штатный [TextView] с
 * `maxWidth` и `ellipsize=END` показывает правило платформы: коробка
 * держит текст, а не наоборот, и лишнее уходит в многоточие внутри неё.
 * Ниже тот же случай у наших [Chip]: ряд зажат в обойму уже своей
 * естественной ширины, и последнему чипу места не хватает.
 *
 * Вторая — заголовок шапки. Штатный [Toolbar] с `title` против нашего
 * [TopAppBar]: размер кегля, метрики шрифта, высота чернил и высота
 * строки. По ним видно, расходимся ли мы с платформой по стилю или это
 * ожидаемая разница M3 (22sp) со старым ActionBar (20sp).
 *
 * Числа не снимаются с картинки на глаз. После укладки стенд выкладывает
 * геометрию обеих сторон в лог под тегом `TOMUI_PROBE` и дублирует её на
 * экран. Вылезшая подпись считается не прикидкой по ширине текста, а
 * пересчётом пикселей: стенд рисуется в битмап, и всё, что оказалось
 * правее коробки чипа, попадает в отчёт числом.
 *
 * Экран временный, нужен только для сверки.
 */
class DrawerProbeActivity : Activity() {

    private lateinit var rowView: KnopochkiView
    private val ourRowChips = ArrayList<Chip>()

    private lateinit var pairView: KnopochkiView
    private lateinit var ourPairChip: Chip
    private lateinit var nativePairChip: TextView

    private lateinit var checkedView: KnopochkiView
    private lateinit var ourCheckedChip: Chip

    private val nativeRowChips = ArrayList<TextView>()

    private lateinit var toolbar: Toolbar
    private lateinit var appBarView: KnopochkiView
    private lateinit var appBar: TopAppBar

    private lateinit var report: TextView

    /** Переиспользуемая коробка под чернила: замеры идут пачкой. */
    private val ink = Rect()

    /** Светлая тема для штатных виджетов: наш скин тоже светлый. */
    private val nativeContext: Context by lazy {
        ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_Light)
    }

    private val density: Float get() = resources.displayMetrics.density

    /**
     * Шрифт «медиума» ровно тот же, что берёт [UiContext] под `labelLarge`:
     * иначе штатный чип и наш меряли бы разные буквы.
     */
    private val medium: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, 500, false)
        } else {
            Typeface.DEFAULT
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        // Фон стенда — тот же, что рисует под собой KnopochkiView, иначе
        // полупрозрачные состояния лягут на разные подложки и сравнивать
        // их цвета будет нечем.
        val probe = KnopochkiView(this)
        val ui = probe.ui
        root.setBackgroundColor(ui[Role.BACKGROUND])

        root.addView(caption("ЧИП, ПЛАТФОРМА: TextView + maxWidth + ellipsize=END"))
        root.addView(buildNativeRow(ui), rowParams())

        root.addView(caption("ЧИП, НАШ: Chip в Row, обойма ${SLOT_DP.toInt()}dp"))
        root.addView(buildOurRow(probe), rowParams())

        root.addView(caption("ЧИП ОДИН В ОДИН, коробка ${PAIR_DP.toInt()}dp: платформа | наш"))
        root.addView(buildNativePair(ui), rowParams())
        root.addView(buildOurPair(), rowParams())

        root.addView(caption("ЧИП ВЫБРАННЫЙ, коробка ${CHECKED_DP.toInt()}dp: галочка + подпись"))
        root.addView(buildOurChecked(), rowParams())

        root.addView(caption("ШАПКА, ПЛАТФОРМА: android.widget.Toolbar"))
        root.addView(buildNativeBar(), barParams())

        root.addView(caption("ШАПКА, НАШ: TopAppBar"))
        root.addView(buildOurBar(), barParams())

        report = TextView(this)
        report.setTextColor(ui[Role.ON_SURFACE])
        report.textSize = REPORT_SP
        report.typeface = Typeface.MONOSPACE
        report.setPadding(dp(8f), dp(4f), dp(8f), dp(8f))
        root.addView(report)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(ui[Role.BACKGROUND])
        scroll.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        applyInsets(scroll)
        setContentView(scroll)

        // Геометрия известна только после укладки, а битмап под пересчёт
        // чернил можно снять и вовсе лишь с отрисованной иерархии.
        root.postDelayed({ dump() }, DUMP_DELAY_MS)
    }

    // ---------------------------------------------------------------- сборка

    private fun buildNativeRow(ui: UiContext): LinearLayout {
        val row = LinearLayout(nativeContext)
        row.orientation = LinearLayout.HORIZONTAL
        for (label in LABELS) {
            val chip = nativeChip(label, ui)
            nativeRowChips.add(chip)
            row.addView(chip, chipParams())
        }
        // Последнему нарочно не хватает: столько же оставляет ему обойма
        // в нашем ряду, и правило платформы проверяется на том же зазоре.
        nativeRowChips.last().maxWidth = dp(TIGHT_DP)
        return row
    }

    private fun buildOurRow(view: KnopochkiView): KnopochkiView {
        val row = Row(spacingDp = SPACING_DP)
        for (label in LABELS) {
            val chip = Chip(label)
            ourRowChips.add(chip)
            row.add(chip)
        }
        rowView = view
        rowView.root = Slot(row, dp(SLOT_DP), exact = false)
        return rowView
    }

    private fun buildNativePair(ui: UiContext): LinearLayout {
        val row = LinearLayout(nativeContext)
        row.orientation = LinearLayout.HORIZONTAL
        nativePairChip = nativeChip(LABELS.last(), ui)
        nativePairChip.maxWidth = dp(PAIR_DP)
        row.addView(nativePairChip, chipParams())
        return row
    }

    private fun buildOurPair(): KnopochkiView {
        pairView = KnopochkiView(this)
        ourPairChip = Chip(LABELS.last())
        pairView.root = Slot(ourPairChip, dp(PAIR_DP), exact = true)
        return pairView
    }

    /**
     * Выбранный чип в тесной коробке: галочка про состояние, и уступать
     * место подписи ей нельзя — проверяем, что подрезается именно подпись.
     */
    private fun buildOurChecked(): KnopochkiView {
        checkedView = KnopochkiView(this)
        ourCheckedChip = Chip(LABELS.last(), checked = true)
        checkedView.root = Slot(ourCheckedChip, dp(CHECKED_DP), exact = true)
        return checkedView
    }

    /**
     * Штатный чип: [TextView] в форме нашего — тот же кегль, тот же вес,
     * та же высота, тот же отступ и то же скругление. Разойтись стороны
     * могут только в одном — что делать с подписью, которая не влезла.
     */
    private fun nativeChip(text: String, ui: UiContext): TextView {
        val chip = TextView(nativeContext)
        chip.text = text
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, TextStyle.LABEL_LARGE.sizeSp)
        chip.typeface = medium
        chip.setTextColor(ui[Role.ON_SURFACE_VARIANT])
        chip.isSingleLine = true
        chip.ellipsize = TextUtils.TruncateAt.END
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.setPadding(dp(CHIP_PADDING_DP), 0, dp(CHIP_PADDING_DP), 0)
        chip.height = dp(CHIP_HEIGHT_DP)
        chip.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(CHIP_CORNER_DP).toFloat()
            setStroke(dp(CHIP_STROKE_DP), ui[Role.OUTLINE])
        }
        return chip
    }

    private fun buildNativeBar(): Toolbar {
        toolbar = Toolbar(nativeContext)
        toolbar.title = TITLE
        return toolbar
    }

    private fun buildOurBar(): KnopochkiView {
        appBarView = KnopochkiView(this)
        appBar = TopAppBar(title = TITLE)
        appBarView.root = appBar
        return appBarView
    }

    private fun caption(text: String): TextView {
        val label = TextView(this)
        label.text = text
        label.setTextColor(CAPTION_COLOR)
        label.textSize = CAPTION_SP
        label.setPadding(dp(8f), dp(6f), dp(8f), dp(2f))
        return label
    }

    private fun chipParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { marginEnd = dp(SPACING_DP) }

    private fun rowParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(CHIP_ROW_DP),
    )

    private fun barParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(BAR_HEIGHT_DP),
    )

    /**
     * Вставки съедаются корнем и до содержимого не доходят: наша шапка
     * стоит не у края экрана, и уходить под статус-бар ей тут незачем.
     */
    @Suppress("DEPRECATION")
    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(0, bars.top, 0, bars.bottom)
                WindowInsets.CONSUMED
            } else {
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets.consumeSystemWindowInsets()
            }
        }
    }

    // ------------------------------------------------------------- замеры

    private fun dump() {
        val lines = ArrayList<String>()
        lines.add("density=$density fontScale=${resources.configuration.fontScale}")
        measureChips(lines)
        measureNativeBar(lines)
        measureOurBar(lines)
        for (line in lines) Log.i(TAG, line)
        report.text = lines.joinToString("\n")
    }

    private fun measureChips(lines: MutableList<String>) {
        lines.add("=== ЧИПЫ ===")
        lines.add("-- платформа")
        for (chip in nativeRowChips) {
            lines.add("  ${describeNativeChip(chip)}")
        }
        lines.add("  пара: ${describeNativeChip(nativePairChip)}")

        lines.add("-- наши")
        for (chip in ourRowChips) {
            lines.add("  ${describeOurChip(chip)}")
        }
        lines.add("  пара: ${describeOurChip(ourPairChip)}")
        lines.add("  выбранный: ${describeOurChip(ourCheckedChip)}")

        // Чернила правее коробки — это и есть вылезшая подпись. Отступ в
        // пару точек пропускает метку края обоймы, её рисует сам стенд.
        val skip = dp(MARKER_SKIP_DP)
        val last = ourRowChips.last()
        lines.add("-- чернила за коробкой (пикселей)")
        lines.add("  ряд: ${inkBeyond(rowView, last.right + skip)}")
        lines.add("  пара: ${inkBeyond(pairView, ourPairChip.right + skip)}")
        lines.add("  выбранный: ${inkBeyond(checkedView, ourCheckedChip.right + skip)}")
    }

    /**
     * У штатного [TextView] ширина строки после подрезки лежит в его
     * [android.text.Layout], поэтому вылезла подпись или нет, видно прямо
     * из него — без пересчёта по пикселям.
     */
    private fun describeNativeChip(chip: TextView): String {
        val layout = chip.layout
        val line = layout?.getLineWidth(0) ?: 0f
        val room = chip.width - chip.paddingLeft - chip.paddingRight
        val shown = layout?.text?.toString() ?: ""
        return "'${chip.text}' коробка=${chip.width}px (${fmt(chip.width)}) " +
            "место=${room}px строка=${line}px за край=${line - room}px показано='$shown'"
    }

    /**
     * У нас в узле лежит только коробка, поэтому и естественная ширина, и
     * подрезка считаются заново — тем же кеглем и тем же весом, каким их
     * считает сам [Chip]. Числа сходятся с его внутренними, а вылезла
     * подпись на самом деле или нет, показывает пересчёт чернил.
     */
    private fun describeOurChip(chip: Chip): String {
        val ui = rowView.ui
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = ui.sp(TextStyle.LABEL_LARGE.sizeSp)
        paint.typeface = ui.medium
        val natural = paint.measureText(chip.label, 0, chip.label.length)
        // Галочка выбранного чипа отъедает место у подписи, и отступ с её
        // стороны вдвое меньше — ровно как в самом Chip.
        val leading = if (chip.checked) {
            ui.dp(CHECK_LEADING_DP) + ui.dp(CHECK_DP) + ui.dp(SPACING_DP)
        } else {
            ui.dp(CHIP_PADDING_DP)
        }
        val room = maxOf(0f, chip.width - leading - ui.dp(CHIP_PADDING_DP))
        val shown = TextUtils.ellipsize(chip.label, paint, room, TextUtils.TruncateAt.END)
        val line = paint.measureText(shown, 0, shown.length)
        return "'${chip.label}'${if (chip.checked) " (выбран)" else ""} " +
            "коробка=${chip.width}px (${fmt(chip.width)}) место=${room}px " +
            "своя=${natural}px строка=${line}px за край=${line - room}px показано='$shown'"
    }

    /**
     * Пересчёт чернил правее [fromX]: стенд рисуется в битмап, и всё, что
     * отличается от фона, считается подписью, вылезшей за коробку.
     */
    private fun inkBeyond(view: KnopochkiView, fromX: Int): Int {
        if (view.width <= 0 || view.height <= 0) return -1
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val background = view.ui[Role.BACKGROUND]
        var count = 0
        for (y in 0 until bitmap.height) {
            for (x in fromX.coerceAtLeast(0) until bitmap.width) {
                if (bitmap.getPixel(x, y) != background) count++
            }
        }
        bitmap.recycle()
        return count
    }

    private fun measureNativeBar(lines: MutableList<String>) {
        lines.add("=== ШАПКА, ПЛАТФОРМА ===")
        val title = findTitle(toolbar)
        if (title == null) {
            lines.add("  заголовок не найден")
            return
        }
        describeTitle(lines, title.paint, title.height, title.top, toolbar.height, title.baseline)
        lines.add("  view: h=${title.height}px top=${title.top}px includeFontPadding=" +
            "${title.includeFontPadding}")
    }

    private fun measureOurBar(lines: MutableList<String>) {
        lines.add("=== ШАПКА, НАШ ===")
        var found: Text? = null
        appBar.forEachChild { child -> if (child is Text) found = child }
        val title = found
        if (title == null) {
            lines.add("  заголовок не найден")
            return
        }
        val ui = appBarView.ui
        val style = title.style
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = ui.sp(style.sizeSp)
        paint.typeface = if (style.isMedium) ui.medium else ui.regular
        // includePad=false, поэтому верх строки совпадает с ascent, и
        // базовая линия отсчитывается прямо от верхней кромки узла.
        val baseline = (-paint.fontMetrics.ascent).toInt()
        describeTitle(
            lines, paint, title.measuredHeight, title.top, appBar.height, baseline,
        )
        lines.add(
            "  стиль=$style lineHeight=${style.lineHeightSp}sp = ${ui.sp(style.lineHeightSp)}px " +
                "надбавка=${ui.sp(style.lineHeightSp) - paint.fontSpacing}px"
        )
    }

    /**
     * Общая часть отчёта по заголовку: кегль, метрики шрифта, высота
     * чернил и то, где после всего этого оказался центр букв.
     */
    private fun describeTitle(
        lines: MutableList<String>,
        paint: Paint,
        boxHeight: Int,
        boxTop: Int,
        barHeight: Int,
        baseline: Int,
    ) {
        paint.getTextBounds(TITLE, 0, TITLE.length, ink)
        val fm = paint.fontMetrics
        lines.add("  кегль=${paint.textSize}px = ${paint.textSize / density}sp")
        lines.add(
            "  метрики: top=${fm.top} ascent=${fm.ascent} descent=${fm.descent} " +
                "bottom=${fm.bottom} spacing=${paint.fontSpacing}"
        )
        lines.add(
            "  чернила '$TITLE': h=${ink.height()}px = ${fmt(ink.height())} " +
                "w=${ink.width()}px верх=${ink.top} низ=${ink.bottom}"
        )
        // Центр букв против центра шапки: перекос виден только так —
        // высота строки может быть какой угодно, лишь бы буквы стояли ровно.
        val glyphTop = boxTop + baseline + ink.top
        val glyphCenter = glyphTop + ink.height() / 2f
        lines.add(
            "  строка: h=${boxHeight}px = ${fmt(boxHeight)} верх=${boxTop}px базовая=$baseline"
        )
        lines.add(
            "  центр букв=${glyphCenter}px центр шапки=${barHeight / 2f}px " +
                "перекос=${glyphCenter - barHeight / 2f}px"
        )
    }

    private fun findTitle(group: ViewGroup): TextView? {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child is TextView) return child
        }
        return null
    }

    private fun fmt(px: Int): String = "%.1fdp".format(px / density)

    private fun dp(value: Float): Int = (value * density).toInt()

    // ------------------------------------------------------------ внутреннее

    /**
     * Обойма: ребёнку выдаётся ровно [slotPx] ширины, а сама она занимает
     * всё, что дали.
     *
     * Без неё вылезшую подпись не увидеть: зажать до ширины обоймы саму
     * `View` — значит срезать лишнее её краем, и вместо ошибки на снимке
     * будет ровная обрезка. Правая кромка обоймы отмечается чертой, и
     * всё, что нарисовано правее неё, за коробку и вылезло.
     */
    private class Slot(
        private val child: Node,
        private val slotPx: Int,
        private val exact: Boolean,
    ) : Node() {

        private val marker = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            val mode = if (exact) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
            child.measure(
                ui,
                View.MeasureSpec.makeMeasureSpec(slotPx, mode),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            setMeasured(View.MeasureSpec.getSize(widthSpec), child.measuredHeight)
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            child.layout(l, t, l + child.measuredWidth, t + child.measuredHeight)
        }

        override fun draw(canvas: Canvas, ui: UiContext) {
            child.draw(canvas, ui)
            marker.color = MARKER_COLOR
            marker.strokeWidth = ui.dp(1f)
            val x = left + slotPx.toFloat()
            canvas.drawLine(x, top.toFloat(), x, bottom.toFloat(), marker)
        }

        override fun forEachChild(action: (Node) -> Unit) = action(child)
    }

    private companion object {
        const val TAG = "TOMUI_PROBE"
        const val TITLE = "Наш заголовок"

        val LABELS = arrayOf("Все", "Избранные", "Важные")

        /** Ширина обоймы под ряд: уже, чем ряд просит, — последнему не хватит. */
        const val SLOT_DP = 230f

        /** Коробка для сверки один в один: подписи «Важные» в ней тесно. */
        const val PAIR_DP = 56f

        /** Коробка под выбранный чип: галочка влезает, подпись — уже нет. */
        const val CHECKED_DP = 72f

        /** Галочка и отступ с её стороны — те же числа, что в Chip. */
        const val CHECK_DP = 18f
        const val CHECK_LEADING_DP = 8f

        /** Ровно столько оставляет последнему чипу обойма нашего ряда. */
        const val TIGHT_DP = 50.5f

        const val SPACING_DP = 8f
        const val CHIP_HEIGHT_DP = 32f
        const val CHIP_PADDING_DP = 16f
        const val CHIP_CORNER_DP = 8f
        const val CHIP_STROKE_DP = 1f
        const val CHIP_ROW_DP = 40f
        const val BAR_HEIGHT_DP = 64f

        /** Метка кромки обоймы шириной в 1dp, плюс запас на сглаживание. */
        const val MARKER_SKIP_DP = 3f

        const val CAPTION_SP = 10f
        const val REPORT_SP = 8f
        const val CAPTION_COLOR = 0xFF7A5AA0.toInt()
        const val MARKER_COLOR = 0xFFD03030.toInt()

        const val DUMP_DELAY_MS = 700L
    }
}
