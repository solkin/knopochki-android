package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Popup
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Выпадающее меню M3.
 *
 * Это только содержимое всплывающего окна. Встать у якоря, перевернуться
 * вверх у нижней кромки экрана, раскрыться от нужного угла и закрыться по
 * тапу мимо — всё это умеет [Popup], и повторять его здесь значило бы
 * завести вторую, расходящуюся с ним реализацию позиционирования.
 *
 * Ширина считается по самому широкому пункту и зажимается в вилку
 * 112…280dp из спецификации: узкое меню из одного слова выглядит обрывком,
 * а широкое превращает выбор в чтение строки через весь экран. Подпись,
 * которая не влезла в верхнюю границу, подрезается многоточием.
 *
 * Пункты строятся цепочкой — меню почти всегда собирается на месте, прямо
 * в обработчике нажатия, и промежуточная переменная под него лишняя.
 */
class Menu(private val popups: Popup) : Node() {

    private val rows = ArrayList<Node>()
    private val bounds = RectF()

    /** Контекст с последнего measure — строителю нужно чем-то просить разметку. */
    private var host: UiContext? = null

    private var touchTarget: Node? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var verticalPaddingPx = 0

    /** Пункты не поместились в выданную высоту — рисуем с обрезкой. */
    private var clipped = false

    /**
     * Пункт меню. Пункт без обработчика — заглушка: он нажимается и закрывает
     * меню, но ничего не делает; выключенный не делает и этого.
     */
    fun item(
        text: String,
        icon: Glyph? = null,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): Menu {
        rows.add(Item(text, icon, enabled, onClick))
        host?.requestLayout()
        return this
    }

    /** Черта между группами пунктов. */
    fun divider(): Menu {
        rows.add(Separator())
        host?.requestLayout()
        return this
    }

    /** Раскрыть меню у [anchor]. Позицию и анимацию берёт на себя [Popup]. */
    fun showAt(anchor: Node) {
        popups.show(this, anchor)
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        verticalPaddingPx = ui.dp(VERTICAL_PADDING_DP).toInt()

        // Если иконка есть хоть у одного пункта, место под неё отводится всем:
        // иначе подписи идут лесенкой и колонка рассыпается на глаз.
        var withIcon = false
        for (index in rows.indices) {
            val row = rows[index]
            if (row is Item && row.icon != null) {
                withIcon = true
                break
            }
        }

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        var intrinsic = 0
        for (index in rows.indices) {
            val row = rows[index]
            if (row is Item) {
                row.rtl = rtl
                row.reserveIcon = withIcon
            }
            row.measure(ui, free, free)
            intrinsic = maxOf(intrinsic, row.measuredWidth)
        }

        val desired = intrinsic.coerceIn(
            ui.dp(MIN_WIDTH_DP).toInt(),
            ui.dp(MAX_WIDTH_DP).toInt(),
        )
        val widthSize = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val width = when (View.MeasureSpec.getMode(widthSpec)) {
            View.MeasureSpec.EXACTLY -> widthSize
            View.MeasureSpec.AT_MOST -> minOf(widthSize, desired)
            else -> desired
        }

        // Второй проход: ширина колонки известна, и только теперь пункт знает,
        // сколько места осталось подписи и надо ли её подрезать.
        val exact = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        var content = verticalPaddingPx * 2
        for (index in rows.indices) {
            val row = rows[index]
            row.measure(ui, exact, free)
            content += row.measuredHeight
        }

        val heightSize = maxOf(0, View.MeasureSpec.getSize(heightSpec))
        val height = when (View.MeasureSpec.getMode(heightSpec)) {
            View.MeasureSpec.EXACTLY -> heightSize
            View.MeasureSpec.AT_MOST -> minOf(heightSize, content)
            else -> content
        }
        // Прокрутки у меню нет: список из полусотни пунктов — это уже экран,
        // а не меню. Но и вываливаться за собственный контейнер он не должен.
        clipped = height < content
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        var y = t + verticalPaddingPx
        for (index in rows.indices) {
            val row = rows[index]
            row.layout(l, y, r, y + row.measuredHeight)
            y += row.measuredHeight
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val corner = Shape.resolve(Shape.EXTRA_SMALL, bounds.height(), ui.density)
        Elevation.draw(
            canvas = canvas,
            bounds = bounds,
            cornerPx = corner,
            level = Elevation.LEVEL_2,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.SURFACE_CONTAINER))

        // Обрезка взводится на измерении: тень рисуется заведомо снаружи
        // контейнера, поэтому clip ставится строго после неё.
        val save = canvas.save()
        if (clipped) canvas.clipRect(bounds)
        // Обход по индексу, а не for-in: итератор списка — это объект,
        // а здесь кадр, который рисуется по шестьдесят раз в секунду.
        for (index in rows.indices) rows[index].draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                for (index in rows.indices) {
                    val row = rows[index]
                    if (row.onTouch(event, ui)) {
                        touchTarget = row
                        return true
                    }
                }
                touchTarget = null
                // Промах по пунктам меню не глушим: попасть можно было в
                // отступ, и решать, закрываться ли, положено окну.
                return false
            }
            else -> {
                val target = touchTarget ?: return false
                val handled = target.onTouch(event, ui)
                if (event.actionMasked != MotionEvent.ACTION_MOVE) touchTarget = null
                return handled
            }
        }
    }

    /**
     * Пункты отдаются по одному: у самого меню подписи нет, и правильно —
     * прочитанное целиком, оно превратилось бы в простыню текста, в которой
     * нечего нажать.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        for (index in rows.indices) action(rows[index])
    }

    /**
     * Пункт меню: ведущая иконка, подпись и волна нажатия во всю строку.
     *
     * Готовый [ListItem] не подошёл дважды. Ему нужен `bodyLarge` во всю
     * ширину, а пункту меню — `labelLarge` с иконкой у начала строки и
     * подрезкой у конца; и он ничего не знает про закрытие окна, которое
     * здесь обязательная часть нажатия.
     */
    private inner class Item(
        private val text: String,
        val icon: Glyph?,
        private val enabled: Boolean,
        private val onClick: (() -> Unit)?,
    ) : Node() {

        /** Иконка, подпись, волна и нажатие — общее с пунктом панели. */
        private val row = IconLabelRow()

        /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
        override fun onRecycled() {
            super.onRecycled()
            row.reset()
        }

        private val bounds = RectF()

        /** Ставится меню на измерении — колонка иконок общая на все пункты. */
        var reserveIcon = false

        /** Направление вёрстки с последнего measure меню. */
        var rtl = false

        private var paddingPx = 0f
        private var iconSizePx = 0f

        /** Ширина иконочной колонки вместе с зазором до подписи. */
        private var leadPx = 0f

        private var iconLeft = 0f
        private var iconTop = 0f
        private var textX = 0f
        private var baseline = 0f

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            paddingPx = ui.dp(PADDING_DP)
            iconSizePx = ui.dp(ICON_DP)
            leadPx = if (reserveIcon) iconSizePx + ui.dp(GAP_DP) else 0f
            row.configure(ui, TextStyle.LABEL_LARGE)

            val intrinsic = ceil(paddingPx * 2f + leadPx + row.measureText(text)).toInt()
            val widthSize = maxOf(0, View.MeasureSpec.getSize(widthSpec))
            val width = when (View.MeasureSpec.getMode(widthSpec)) {
                View.MeasureSpec.EXACTLY -> widthSize
                View.MeasureSpec.AT_MOST -> minOf(widthSize, intrinsic)
                else -> intrinsic
            }

            val available = maxOf(0f, width - paddingPx * 2f - leadPx)
            row.ellipsize(text, available)

            // Высота пункта фиксированная: 48dp — минимум под палец, а
            // однострочная подпись `labelLarge` укладывается в него с запасом
            // даже при системном шрифте, увеличенном вдвое.
            val intrinsicHeight = ceil(ui.dp(HEIGHT_DP)).toInt()
            val heightSize = maxOf(0, View.MeasureSpec.getSize(heightSpec))
            val height = when (View.MeasureSpec.getMode(heightSpec)) {
                View.MeasureSpec.EXACTLY -> heightSize
                View.MeasureSpec.AT_MOST -> minOf(heightSize, intrinsicHeight)
                else -> intrinsicHeight
            }
            setMeasured(width, height)
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            row.align(rtl)
            // Иконка и подпись идут от начала строки, а начало в RTL — правый
            // край: отступ тот же, край другой. Подпись выравнивается кистью,
            // поэтому textX — её начальная кромка, без пересчёта ширины.
            if (rtl) {
                iconLeft = r - paddingPx - iconSizePx
                textX = r - paddingPx - leadPx
            } else {
                iconLeft = l + paddingPx
                textX = l + paddingPx + leadPx
            }
            iconTop = bounds.centerY() - iconSizePx / 2f
            baseline = row.baseline(bounds.centerY())
            row.setIcon(icon, iconSizePx)
        }

        override fun draw(canvas: Canvas, ui: UiContext) {
            // Волна не скруглена: пункты идут вплотную, и круглый угол на
            // стыке читается как дырка в меню.
            val corner = Shape.resolve(Shape.NONE, bounds.height(), ui.density)
            // Клавиатурный фокус — подложка по всему пункту, той же формы, что
            // и волна. Слой лежит под волной: нажатый и одновременно
            // сфокусированный пункт в M3 показывает оба состояния, и нажатие
            // должно читаться поверх ровной плёнки фокуса.
            if (isFocused) {
                row.drawFocus(canvas, bounds, corner, ui[Role.ON_SURFACE], ui)
            }
            if (row.drawRipple(canvas, bounds, corner, ui[Role.ON_SURFACE], ui)) {
                ui.requestFrame()
            }
            // Иконка — приглушённой ролью, подпись — основной; в выключенном
            // пункте обе гаснут до 38% через [tint].
            row.drawIcon(canvas, iconLeft, iconTop, tint(ui[Role.ON_SURFACE_VARIANT]), ui)
            row.drawText(canvas, textX, baseline, tint(ui[Role.ON_SURFACE]))
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
            if (!enabled) return false
            return row.onTouch(event, bounds, ui) { select() }
        }

        // -------------------------------------------------------- доступность

        override val accessibilityLabel: CharSequence get() = text

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        override val isAccessibilityEnabled: Boolean get() = enabled

        override fun performAccessibilityClick(ui: UiContext): Boolean {
            if (!enabled) return false
            select()
            return true
        }

        // ---------------------------------------------------------- внутреннее

        /**
         * Меню закрывается до обработчика: почти всегда именно этого от пункта
         * и ждут, а обработчик, который откроет меню заново, своё открытие так
         * не потеряет.
         */
        private fun select() {
            popups.dismiss()
            onClick?.invoke()
        }

        /** Выключенный компонент M3 — та же палитра, но в 38% непрозрачности. */
        private fun tint(color: Int): Int =
            if (enabled) color else ColorMath.withAlpha(color, DISABLED_ALPHA)
    }

    /**
     * Черта между группами пунктов.
     *
     * Готовый [Divider] не подошёл: он занимает ровно свою толщину, а
     * здесь линии нужен воздух с обеих сторон — иначе она слипается с
     * подписями соседних пунктов и читается как подчёркивание.
     *
     * Для сервисов доступности узел намеренно невидим: озвучивать здесь
     * нечего, а лишний элемент удлиняет обход и ничего не добавляет.
     */
    private class Separator : Node() {

        private val line = RectF()
        private var thicknessPx = 1
        private var marginPx = 0

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            // Округление вниз на плотности ниже единицы съело бы линию целиком.
            thicknessPx = maxOf(1, ui.dp(THICKNESS_DP).toInt())
            marginPx = ui.dp(SEPARATOR_MARGIN_DP).toInt()

            val widthSize = maxOf(0, View.MeasureSpec.getSize(widthSpec))
            val width = when (View.MeasureSpec.getMode(widthSpec)) {
                // Своей ширины у линии нет: сколько предложили, столько и займёт.
                View.MeasureSpec.EXACTLY, View.MeasureSpec.AT_MOST -> widthSize
                else -> 0
            }
            val intrinsicHeight = thicknessPx + marginPx * 2
            val heightSize = maxOf(0, View.MeasureSpec.getSize(heightSpec))
            val height = when (View.MeasureSpec.getMode(heightSpec)) {
                View.MeasureSpec.EXACTLY -> heightSize
                View.MeasureSpec.AT_MOST -> minOf(heightSize, intrinsicHeight)
                else -> intrinsicHeight
            }
            setMeasured(width, height)
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            // Линия по центру выданной полосы: отступ сверху и снизу одинаков,
            // и черта не липнет ни к одной из групп.
            val top = t + (height - thicknessPx) / 2
            line.set(
                l.toFloat(),
                top.toFloat(),
                r.toFloat(),
                (top + thicknessPx).toFloat(),
            )
        }

        override fun draw(canvas: Canvas, ui: UiContext) {
            canvas.drawRect(line, ui.fillRole(Role.OUTLINE_VARIANT))
        }
    }

    private companion object {
        const val VERTICAL_PADDING_DP = 8f
        const val MIN_WIDTH_DP = 112f
        const val MAX_WIDTH_DP = 280f

        const val HEIGHT_DP = 48f
        const val PADDING_DP = 12f
        const val GAP_DP = 12f
        const val ICON_DP = 24f
        const val DISABLED_ALPHA = 0.38f

        const val THICKNESS_DP = 1f
        const val SEPARATOR_MARGIN_DP = 8f
    }
}
