package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.Role

/**
 * Боковая навигация M3 — та же роль, что у [NavigationBar], но для широкого
 * экрана.
 *
 * Планшет, раскладушка и любой альбомный экран: снизу панель отняла бы
 * высоту там, где её и так мало, а сбоку она занимает ширину, которой в
 * избытке. Переключать одно на другое — работа приложения: по ширине окна
 * оно ставит в разметку либо [NavigationBar], либо эту панель.
 *
 * **Пункты прижаты к верху, а не растянуты по высоте.** Панель высотой во
 * весь экран, и пункты в ней не делят его между собой — они идут от
 * верхнего края фиксированным шагом. Растянутые пункты на высоком экране
 * разъехались бы на сотни пикселей, и ряд перестал бы читаться как один
 * список.
 *
 * Сверху остаётся место под [header] — обычно туда ставят [Fab] или кнопку
 * меню. Слот необязателен; без него пункты начинаются от [TOP_PADDING_DP].
 *
 * Своей прокрутки у панели нет: пунктов в навигации от трёх до семи, и
 * если они не помещаются, дело не в прокрутке, а в том, что навигация
 * такого размера не работает.
 */
class NavigationRail(
    /**
     * Что стоит над пунктами: плавающая кнопка, кнопка меню, логотип.
     *
     * Обычный узел, а не свой тип: панели незачем знать, что именно ей
     * дали, — она отводит место и центрирует по ширине.
     */
    private val header: Node? = null,
) : Node() {

    private val items = ArrayList<Item>()

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var touchTarget: Node? = null

    private var widthPx = 0
    private var itemHeightPx = 0
    private var topPaddingPx = 0
    private var headerHeightPx = 0
    private var insetTopPx = 0

    /**
     * Выбранный пункт. Присваивание из кода и нажатие пальцем идут одной
     * дорогой, поэтому обработчик срабатывает в обоих случаях.
     */
    var selectedIndex: Int = 0
        set(value) {
            val target = if (items.isEmpty()) {
                value.coerceAtLeast(0)
            } else {
                value.coerceIn(0, items.size - 1)
            }
            if (field == target) return

            val previous = field
            field = target
            syncSelection()

            items.getOrNull(previous)?.let { host?.notifyStateChanged(it) }
            items.getOrNull(target)?.let { item ->
                item.onSelected?.invoke()
                host?.notifyStateChanged(item)
            }
            host?.invalidate()
        }

    /**
     * Добавляет пункт. Индекс запоминается на месте, а не ищется по списку
     * при нажатии: пункты только добавляются, и порядок им не меняют.
     */
    fun item(icon: Glyph, label: String, onSelected: (() -> Unit)? = null): NavigationRail {
        val index = items.size
        val node = Item(icon, label, onSelected)
        node.onClick = { selectedIndex = index }
        items.add(node)
        syncSelection()
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    /** Точка без числа: «здесь что-то новое», а сколько — неважно. */
    fun showBadge(index: Int): NavigationRail = setBadge(index, Badge.DOT)

    /** Число на бейдже. Больше [Badge.MAX_NUMBER] показывается как «999+». */
    fun showBadge(index: Int, number: Int): NavigationRail =
        setBadge(index, maxOf(0, number))

    fun hideBadge(index: Int): NavigationRail = setBadge(index, Badge.NONE)

    private fun setBadge(index: Int, number: Int): NavigationRail {
        val item = items.getOrNull(index) ?: return this
        if (item.badge.number == number) return this
        item.badge.number = number
        // Ширина бейджа зависит от числа: «9» и «999+» занимают разное место.
        host?.requestLayout()
        host?.invalidate()
        host?.notifyStateChanged(item)
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl

        // Панель уходит фоном под строку состояния, а пункты — нет: иначе
        // верхний уезжает под часы. То же правило, что у нижней панели с
        // жестовой полосой, только по другой кромке.
        insetTopPx = ui.insetTop

        widthPx = ui.dp(WIDTH_DP).toInt()
        topPaddingPx = ui.dp(TOP_PADDING_DP).toInt()
        itemHeightPx = ui.dp(ITEM_HEIGHT_DP).toInt()

        val iconSizePx = ui.dp(ICON_DP)
        val itemWidthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val itemHeightSpec =
            View.MeasureSpec.makeMeasureSpec(itemHeightPx, View.MeasureSpec.EXACTLY)
        for (item in items) {
            // Метрики пилюли знает панель, поэтому она же их и раздаёт: пункт
            // ставит по ним иконку и — главное — ограничивает ими волну.
            item.iconSizePx = iconSizePx
            item.indicatorWidthPx = ui.dp(INDICATOR_WIDTH_DP)
            item.indicatorHeightPx = ui.dp(INDICATOR_HEIGHT_DP)
            item.indicatorTopPx = ui.dp(INDICATOR_TOP_DP)
            item.labelCenterOffsetPx = ui.dp(LABEL_CENTER_DP)
            item.labelPaddingPx = ui.dp(LABEL_PADDING_DP)
            item.rtl = rtl
            item.measure(ui, itemWidthSpec, itemHeightSpec)
        }

        headerHeightPx = header?.let {
            it.measure(
                ui,
                itemWidthSpec,
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            it.measuredHeight + ui.dp(HEADER_GAP_DP).toInt()
        } ?: 0

        // Высоту панель занимает всю выданную: она разделяет экран по
        // вертикали, а не висит куском у верхнего края.
        val height = when (View.MeasureSpec.getMode(heightSpec)) {
            View.MeasureSpec.EXACTLY, View.MeasureSpec.AT_MOST ->
                View.MeasureSpec.getSize(heightSpec)

            else -> insetTopPx + topPaddingPx + headerHeightPx + itemHeightPx * items.size
        }
        setMeasured(widthPx, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())

        var y = t + insetTopPx + topPaddingPx
        header?.let {
            val left = l + (widthPx - it.measuredWidth) / 2
            it.layout(left, y, left + it.measuredWidth, y + it.measuredHeight)
            y += headerHeightPx
        }
        for (item in items) {
            item.layout(l, y, l + widthPx, y + itemHeightPx)
            y += itemHeightPx
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        canvas.drawRect(bounds, ui.fillRole(Role.SURFACE))
        header?.draw(canvas, ui)
        for (index in items.indices) items[index].draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        header?.let(action)
        for (index in items.indices) action(items[index])
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = header?.takeIf { it.contains(event.x, event.y) }
                    ?: items.lastOrNull { it.contains(event.x, event.y) }
                return touchTarget?.onTouch(event, ui) ?: false
            }
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                val target = touchTarget ?: return false
                val handled = target.onTouch(event, ui)
                if (event.actionMasked != MotionEvent.ACTION_MOVE) touchTarget = null
                return handled
            }
        }
        return false
    }

    // ------------------------------------------------------------ внутреннее

    private fun syncSelection() {
        for (index in items.indices) {
            items[index].selected = index == selectedIndex
        }
    }

    /**
     * Пункт панели.
     *
     * Отдельный узел нужен ради доступности: сервисам положено видеть
     * несколько самостоятельных кнопок, а не одну безымянную панель во всю
     * высоту экрана.
     */
    private class Item(
        private val icon: Glyph,
        val label: String,
        val onSelected: (() -> Unit)?,
    ) : Node() {

        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val ripple = Ripple()

        override fun onRecycled() {
            super.onRecycled()
            ripple.reset()
            pressed = false
        }

        private val bounds = RectF()

        /** Бейдж пункта — висит на иконке, см. [Badge]. */
        val badge = Badge()

        /** Сторону бейджа задаёт направление вёрстки — раздаёт панель. */
        var rtl = false

        /**
         * Место пилюли под этим пунктом. Своё и неподвижное — даже когда
         * самой пилюли под пунктом нет: волна ограничена активным
         * индикатором и у невыбранного пункта тоже.
         */
        private val pill = RectF()

        /** Расставляет панель — метрики пилюли известны только ей. */
        var iconSizePx = 0f
        var indicatorWidthPx = 0f
        var indicatorHeightPx = 0f
        var indicatorTopPx = 0f
        var labelCenterOffsetPx = 0f
        var labelPaddingPx = 0f

        var selected = false

        var onClick: (() -> Unit)? = null

        private var iconPath: Path? = null
        private var iconLeft = 0f
        private var iconTop = 0f
        private var labelBaseline = 0f

        /** Подпись, укороченная под ширину панели. */
        private var visibleLabel: CharSequence = label
        private var labelLimitPx = -1f

        /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
        private var measuredTextScale = 0f
        private var pressed = false

        val centerX: Float get() = (left + right) / 2f

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            if (measuredTextScale != ui.textScale) {
                LABEL_STYLE.applyTo(paint, ui)
                measuredTextScale = ui.textScale
                labelLimitPx = -1f
            }
            val width = View.MeasureSpec.getSize(widthSpec)
            // Подпись режется здесь, а не в кадре: ellipsize выделяет строку,
            // и звать его на каждой отрисовке — мусор по кадру на пункт.
            val limit = maxOf(0f, width - labelPaddingPx * 2f)
            if (limit != labelLimitPx) {
                visibleLabel = TextUtils.ellipsize(label, paint, limit, TextUtils.TruncateAt.END)
                labelLimitPx = limit
            }
            badge.measure(ui)
            setMeasured(width, View.MeasureSpec.getSize(heightSpec))
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            val pillTop = t + indicatorTopPx
            pill.set(
                centerX - indicatorWidthPx / 2f,
                pillTop,
                centerX + indicatorWidthPx / 2f,
                pillTop + indicatorHeightPx,
            )
            iconLeft = centerX - iconSizePx / 2f
            iconTop = pillTop + (indicatorHeightPx - iconSizePx) / 2f
            // Базовая линия считается здесь: paint.fontMetrics выделяет объект,
            // а ascent/descent отдают то же самое числами.
            labelBaseline = t + labelCenterOffsetPx - (paint.ascent() + paint.descent()) / 2f
            if (iconSizePx > 0f) iconPath = GlyphCache.path(icon, iconSizePx)
            badge.layout(iconLeft, iconTop, iconSizePx, rtl)
        }

        override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

        override fun draw(canvas: Canvas, ui: UiContext) {
            // Отклик ограничен пилюлей, а не ячейкой. Нажимается весь пункт —
            // это правильная цель для пальца, — но растекаться на всю его
            // площадь волне нельзя: пункты идут вплотную, и прямоугольник
            // отклика упирается в соседа.
            val corner = Shape.resolve(Shape.FULL, pill.height(), ui.density)

            // Пилюля рисуется первой — до фокуса, волны и иконки. Поэтому
            // волна, начатая до переключения, идёт поверх уже раскрывшейся
            // пилюли, а не прячется под неё.
            if (selected) {
                canvas.drawRoundRect(pill, corner, corner, ui.fillRole(Role.SECONDARY_CONTAINER))
            }

            if (isFocused) {
                StateLayer.draw(
                    canvas, pill, corner, ui[Role.ON_SURFACE], StateLayer.FOCUS, ui.paint,
                )
            }
            if (ripple.draw(canvas, pill, corner, ui[Role.ON_SURFACE], ui.paint)) {
                ui.requestFrame()
            }
            iconPath?.let { path ->
                val color = if (selected) {
                    ui[Role.ON_SECONDARY_CONTAINER]
                } else {
                    ui[Role.ON_SURFACE_VARIANT]
                }
                GlyphCache.draw(canvas, path, iconLeft, iconTop, color, ui.paint)
            }
            // Подпись выбранного пункта уходит в onSurface, а не в цвет
            // содержимого пилюли: под ней самой пилюли нет.
            paint.color = if (selected) ui[Role.ON_SURFACE] else ui[Role.ON_SURFACE_VARIANT]
            canvas.drawText(visibleLabel, 0, visibleLabel.length, centerX, labelBaseline, paint)

            // Бейдж последним: он перекрывает иконку, а не наоборот.
            badge.draw(canvas, ui)
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!bounds.contains(event.x, event.y)) return false
                    // Цель для пальца — весь пункт, область волны — пилюля.
                    ripple.press(event.x, event.y, pill)
                    pressed = true
                    ui.requestFrame()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pressed && !bounds.contains(event.x, event.y)) {
                        ripple.cancel()
                        ui.requestFrame()
                        pressed = false
                    }
                    return pressed
                }
                MotionEvent.ACTION_UP -> {
                    if (!pressed) return false
                    pressed = false
                    ripple.release()
                    ui.requestFrame()
                    onClick?.invoke()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    ripple.cancel()
                    ui.requestFrame()
                    pressed = false
                    return false
                }
            }
            return false
        }

        // -------------------------------------------------------- доступность

        override val accessibilityLabel: CharSequence get() = badge.describe(label)

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        /**
         * Отмеченным объявляется только выбранный пункт. Объявить отмечаемыми
         * все — значит заставить TalkBack прочитать «не отмечено» подряд у
         * всех, кроме одного, хотя сказать нужно ровно одно: где мы сейчас.
         */
        override val isAccessibilityCheckable: Boolean get() = selected

        override val isAccessibilityChecked: Boolean get() = selected

        override fun performAccessibilityClick(ui: UiContext): Boolean {
            val action = onClick ?: return false
            action()
            return true
        }

        private companion object {
            val LABEL_STYLE = TextStyle.LABEL_MEDIUM
        }
    }

    private companion object {
        /** `m3_comp_navigation_rail_container_width`. */
        const val WIDTH_DP = 80f
        const val ICON_DP = 24f

        /** `m3_navigation_rail_item_active_indicator_*`. */
        const val INDICATOR_WIDTH_DP = 56f
        const val INDICATOR_HEIGHT_DP = 32f

        /** `m3_navigation_rail_item_padding_top`. */
        const val INDICATOR_TOP_DP = 4f

        /**
         * Высота пункта и середина строки подписи.
         *
         * Числа сняты со снимка настоящего `NavigationRailView`, а не
         * сложены из токенов, и расходятся с суммой на пиксель: 4 + 32 +
         * 16 + 12 даёт 64dp, тогда как пункты в оригинале идут шагом 65dp,
         * а подпись стоит на 1dp ниже расчётной. Причина в том, что
         * платформенный пункт не складывает отступы, а раздаёт остаток
         * высоты по gravity, и остаток этот зависит от метрик шрифта.
         * Сумма токенов накапливает расхождение: к третьему пункту иконка
         * уезжает уже на 2dp.
         */
        const val ITEM_HEIGHT_DP = 65f

        const val LABEL_CENTER_DP = 49f

        /** Отступ панели сверху — `mtrl_navigation_rail_margin`. */
        const val TOP_PADDING_DP = 8f

        /** Зазор между шапкой и первым пунктом. */
        const val HEADER_GAP_DP = 8f

        /** Чтобы подпись не сходилась вплотную с кромкой панели. */
        const val LABEL_PADDING_DP = 2f
    }
}
