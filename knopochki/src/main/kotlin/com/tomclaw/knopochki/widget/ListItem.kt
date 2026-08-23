package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role

/**
 * Строка списка M3: заголовок и необязательное пояснение, прижатые к началу
 * строки (в RTL — к правому краю).
 *
 * Своей заливки у строки нет — она лежит прямо на поверхности хозяина, и
 * единственное, что рисуется поверх, это ripple. Скругления у него нет
 * намеренно: строки идут вплотную, и скруглённая волна на стыке читается
 * как дырка в списке.
 *
 * 56dp и 72dp — минимумы, а не размеры: длинный заголовок переносится, и
 * строка растёт под него. Фиксированная высота обрезала бы текст ровно у
 * тех пользователей, которые увеличили системный шрифт.
 *
 * [leading] и [trailing] — необязательные слоты по краям строки (иконка,
 * аватар, галочка), выровненные по её середине. Без них была ригидной, и
 * [Menu] с [NavigationDrawer] городили строку заново; с ними хватает одной.
 * Слоты декоративны: строка озвучивается одной кнопкой, отдельными пунктами
 * они не выходят. Интерактивный слот (свитч в строке) — отдельный паттерн.
 */
class ListItem(
    headline: CharSequence,
    supporting: CharSequence? = null,
    private val leading: Node? = null,
    private val trailing: Node? = null,
    var onLongClick: (() -> Unit)? = null,
    /**
     * Обычное нажатие — и последним параметром не случайно.
     *
     * `ListItem("Заголовок", "Пояснение") { ... }` — то, как строку пишут
     * в девяти случаях из десяти, и замыкающая лямбда обязана попадать
     * именно сюда. Стоило поставить после него ещё один обработчик, как
     * все такие вызовы молча начали вешать своё действие на долгое
     * нажатие: строка перестала отзываться на тап, продолжая
     * компилироваться.
     */
    var onClick: (() -> Unit)? = null,
) : Node() {

    private val headlineNode = Text(headline, TextStyle.BODY_LARGE, Role.ON_SURFACE)
    private val supportingNode =
        Text(supporting ?: "", TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)

    private val ripple = Ripple()

    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    /** Отложенное срабатывание долгого нажатия; снимается на любом исходе жеста. */
    private val longPressRunnable = Runnable { fireLongPress() }

    /** Долгое нажатие уже сработало — отпускание не должно дать ещё и обычный клик. */
    private var longPressFired = false

    /** Строка уходит в пул: волна, нажатие и слоты — от прежнего индекса. */
    override fun onRecycled() {
        isFocused = false
        ripple.reset()
        pressed = false
        // Строка уезжает в пул вместе с назначенным таймером: не сняв его,
        // долгое нажатие сработало бы уже на чужих данных.
        cancelLongPress()
        leading?.onRecycled()
        trailing?.onRecycled()
    }

    override fun onDetached() {
        cancelLongPress()
        super.onDetached()
    }

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var paddingPx = 0
    private var verticalPaddingPx = 0
    private var gapPx = 0
    private var pressed = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    var headline: CharSequence
        get() = headlineNode.text
        set(value) {
            if (headlineNode.text == value) return
            headlineNode.text = value
            contentChanged()
        }

    var supporting: CharSequence? = supporting
        set(value) {
            if (field == value) return
            field = value
            supportingNode.text = value ?: ""
            contentChanged()
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        paddingPx = ui.dp(PADDING_DP).toInt()
        verticalPaddingPx = ui.dp(VERTICAL_PADDING_DP).toInt()
        gapPx = ui.dp(GAP_DP).toInt()

        // Абзац прижимается к началу строки, и в RTL это правый край:
        // перенесённый заголовок иначе разъедется с однострочным.
        val align = if (rtl) TextAlign.END else TextAlign.START
        headlineNode.align = align
        supportingNode.align = align

        // Слоты меряются свободно — их размер их и есть. Каждый забирает у
        // текста свою ширину плюс зазор до него; без слота зазора нет, и вся
        // математика сводится ровно к строке без слотов.
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        leading?.measure(ui, free, free)
        trailing?.measure(ui, free, free)
        val leadingSpace = if (leading != null) leading.measuredWidth + gapPx else 0
        val trailingSpace = if (trailing != null) trailing.measuredWidth + gapPx else 0
        val sideSpace = paddingPx * 2 + leadingSpace + trailingSpace

        val size = View.MeasureSpec.getSize(widthSpec)
        val mode = View.MeasureSpec.getMode(widthSpec)
        val textSpec = if (mode == View.MeasureSpec.UNSPECIFIED) {
            free
        } else {
            View.MeasureSpec.makeMeasureSpec(maxOf(0, size - sideSpace), View.MeasureSpec.AT_MOST)
        }

        headlineNode.measure(ui, textSpec, free)
        var textWidth = headlineNode.measuredWidth
        var textHeight = headlineNode.measuredHeight
        if (supporting != null) {
            supportingNode.measure(ui, textSpec, free)
            textWidth = maxOf(textWidth, supportingNode.measuredWidth)
            textHeight += supportingNode.measuredHeight
        }

        val width = when (mode) {
            View.MeasureSpec.EXACTLY -> size
            // Строка списка тянется во всю ширину: обрезанная справа полоса
            // ripple выдала бы, что это не список, а набор кнопок.
            View.MeasureSpec.AT_MOST -> size
            else -> textWidth + sideSpace
        }
        val minHeight = ui.dp(
            if (supporting == null) HEIGHT_ONE_LINE_DP else HEIGHT_TWO_LINES_DP
        ).toInt()
        // Высокий слот (аватар 40dp) тянет строку выше минимума, как в M3.
        val contentHeight = maxOf(
            textHeight,
            leading?.measuredHeight ?: 0,
            trailing?.measuredHeight ?: 0,
        )
        setMeasured(width, maxOf(minHeight, contentHeight + verticalPaddingPx * 2))
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())

        // Слоты стоят по краям и выровнены по середине строки. Ведущий у
        // начала, замыкающий у конца; в RTL стороны меняются местами.
        val leadingW = leading?.measuredWidth ?: 0
        val trailingW = trailing?.measuredWidth ?: 0
        leading?.let { slot ->
            val x = if (rtl) r - paddingPx - leadingW else l + paddingPx
            val y = t + (height - slot.measuredHeight) / 2
            slot.layout(x, y, x + leadingW, y + slot.measuredHeight)
        }
        trailing?.let { slot ->
            val x = if (rtl) l + paddingPx else r - paddingPx - trailingW
            val y = t + (height - slot.measuredHeight) / 2
            slot.layout(x, y, x + trailingW, y + slot.measuredHeight)
        }

        // Текст отступает от края на паддинг и на слот с зазором. Слоты выше
        // уже разъехались по сторонам вёрстки, и место под текст обязано
        // разъехаться вместе с ними: в RTL ведущий слот занимает правый край,
        // и вычесть его надо справа, иначе подпись уезжает прямо под иконку.
        val leadingSpace = if (leading != null) leadingW + gapPx else 0
        val trailingSpace = if (trailing != null) trailingW + gapPx else 0
        val textLeft = l + paddingPx + (if (rtl) trailingSpace else leadingSpace)
        val textRight = r - paddingPx - (if (rtl) leadingSpace else trailingSpace)

        // Текст центрируем блоком целиком, а не построчно: иначе строка с
        // пояснением и строка без него не выравниваются друг с другом.
        val block = headlineNode.measuredHeight +
            if (supporting != null) supportingNode.measuredHeight else 0
        var y = t + (height - block) / 2
        // Отступ от края тот же, край другой: в RTL тексты идут от правого.
        val headlineX =
            if (rtl) textRight - headlineNode.measuredWidth else textLeft
        headlineNode.layout(
            headlineX, y,
            headlineX + headlineNode.measuredWidth,
            y + headlineNode.measuredHeight,
        )
        y += headlineNode.measuredHeight
        if (supporting != null) {
            val supportingX =
                if (rtl) textRight - supportingNode.measuredWidth else textLeft
            supportingNode.layout(
                supportingX, y,
                supportingX + supportingNode.measuredWidth,
                y + supportingNode.measuredHeight,
            )
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.NONE, bounds.height(), ui.density)
        // Клавиатурный фокус — подложка по всей строке, той же формы и без
        // скругления, что и волна: скруглённый угол на стыке строк читался бы
        // как дырка в списке. Слой лежит под волной, чтобы нажатие по
        // сфокусированной строке оставалось видно поверх ровной плёнки.
        if (isFocused) {
            StateLayer.draw(canvas, bounds, corner, ui[Role.ON_SURFACE], StateLayer.FOCUS, ui.paint)
        }
        if (ripple.draw(canvas, bounds, corner, ui[Role.ON_SURFACE], ui.paint)) {
            ui.requestFrame()
        }
        leading?.draw(canvas, ui)
        headlineNode.draw(canvas, ui)
        if (supporting != null) supportingNode.draw(canvas, ui)
        trailing?.draw(canvas, ui)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        // Строка без обработчика — просто текст: волна по ней обещала бы
        // действие, которого нет.
        if (onClick == null && onLongClick == null) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return false
                ripple.press(event.x, event.y, bounds)
                pressed = true
                longPressFired = false
                if (onLongClick != null) ui.postDelayed(longPressTimeout, longPressRunnable)
                ui.requestFrame()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressed && !bounds.contains(event.x, event.y)) {
                    ripple.cancel()
                    cancelLongPress()
                    ui.requestFrame()
                    pressed = false
                }
                return pressed
            }
            MotionEvent.ACTION_UP -> {
                if (!pressed) return false
                pressed = false
                cancelLongPress()
                ripple.release()
                ui.requestFrame()
                // Долгое нажатие уже отработало на этом же жесте — отпускание
                // только гасит волну, иначе одно касание сделало бы два дела.
                if (!longPressFired) onClick?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                ripple.cancel()
                cancelLongPress()
                ui.requestFrame()
                pressed = false
                return false
            }
        }
        return false
    }

    /**
     * Тексты в обход не отдаются.
     *
     * Строка озвучивает себя целиком — «заголовок, пояснение», — как её и
     * воспринимает пользователь. [Text] отдаёт свою строку как подпись,
     * так что отданные ребёнком тексты добавили бы к этому ещё два
     * прочтения тех же слов.
     */
    override fun forEachChild(action: (Node) -> Unit) = Unit

    // ------------------------------------------------------------ доступность

    override val accessibilityLabel: CharSequence
        get() = supporting?.let { "$headline, $it" } ?: headline

    override val accessibilityClassName: String
        get() = if (onClick != null) ClassNames.BUTTON else ClassNames.VIEW

    override val isAccessibilityClickable: Boolean get() = onClick != null

    override val isAccessibilityLongClickable: Boolean get() = onLongClick != null

    override fun performAccessibilityClick(ui: UiContext): Boolean {
        val click = onClick ?: return false
        click.invoke()
        ui.invalidate()
        ui.notifyStateChanged(this)
        return true
    }

    override fun performAccessibilityLongClick(ui: UiContext): Boolean {
        val longClick = onLongClick ?: return false
        longClick.invoke()
        ui.invalidate()
        ui.notifyStateChanged(this)
        return true
    }

    // ------------------------------------------------------------ внутреннее

    private fun fireLongPress() {
        if (!pressed) return
        longPressFired = true
        val ui = host ?: return
        onLongClick?.invoke()
        ui.requestFrame()
    }

    private fun cancelLongPress() {
        host?.removeCallback(longPressRunnable)
    }

    /** Текст меняет и высоту строки, и её озвучку — нужен полный круг. */
    private fun contentChanged() {
        host?.requestLayout()
        host?.invalidate()
        host?.notifyStateChanged(this)
    }

    private companion object {
        const val HEIGHT_ONE_LINE_DP = 56f
        const val HEIGHT_TWO_LINES_DP = 72f
        const val PADDING_DP = 16f
        const val VERTICAL_PADDING_DP = 8f

        /** Зазор между слотом и текстом — M3 отводит те же 16dp. */
        const val GAP_DP = 16f
    }
}
