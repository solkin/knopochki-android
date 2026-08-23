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
import kotlin.math.roundToInt

/**
 * Нижняя навигация M3.
 *
 * Панель уходит фоном под системную навигацию, а пункты — нет: вставка
 * прибавляется к высоте, но пунктам не отдаётся. Иначе одно из двух —
 * либо под жестовой полосой видна подложка окна, либо подписи лезут
 * прямо под неё.
 *
 * Пилюля-индикатор принадлежит пункту и за его границы не выходит.
 * Возить её от пункта к пункту — соблазн понятный, но неверный: в M3
 * индикатор через панель не летает. Своей анимации у неё тоже нет: она
 * не самостоятельный объект, а подсветка места под иконкой, и её
 * собственное движение спорило бы с волной отклика, идущей по той же
 * форме.
 *
 * Волна нажатия ограничена не ячейкой, а местом под пилюлю: своим,
 * неподвижным, всегда на одном месте. Место это есть у каждого пункта,
 * занято оно пилюлей или нет, поэтому волна одинакова у выбранного и
 * невыбранного и не дёргается вслед за раскрытием.
 *
 * Пунктов по спецификации от трёх до пяти. Меньше — панель не нужна,
 * больше — подписи перестают читаться; проверок на это нет, но и делить
 * ширину на восемь никто не запрещает.
 */
class NavigationBar : Node() {

    private val items = ArrayList<Item>()

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var touchTarget: Item? = null

    private var contentHeightPx = 0
    private var insetBottomPx = 0
    private var insetLeftPx = 0
    private var insetRightPx = 0
    private var itemWidthPx = 0f

    private var indicatorWidthPx = 0f
    private var indicatorHeightPx = 0f
    private var indicatorTopPx = 0f

    /**
     * Выбранный пункт. Присваивание из кода и нажатие пальцем идут одной
     * дорогой, поэтому [item] с колбэком срабатывает в обоих случаях, а
     * пилюля в обоих случаях раскрывается, а не возникает готовой.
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
    fun item(icon: Glyph, label: String, onSelected: (() -> Unit)? = null): NavigationBar {
        val index = items.size
        val node = Item(icon, label, onSelected)
        node.onClick = { selectedIndex = index }
        items.add(node)
        syncSelection()
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    /**
     * Точка без числа: «здесь что-то новое», а сколько — неважно.
     *
     * Отдельный вид, а не число ноль: у платформы это разные размеры (6dp
     * против 16dp) и разные смещения от иконки.
     */
    fun showBadge(index: Int): NavigationBar = setBadge(index, Badge.DOT)

    /**
     * Число на бейдже. Больше [Badge.MAX_NUMBER] показывается как «999+» —
     * дальше цифры перестают помещаться и перестают что-либо значить.
     */
    fun showBadge(index: Int, number: Int): NavigationBar =
        setBadge(index, maxOf(0, number))

    fun hideBadge(index: Int): NavigationBar = setBadge(index, Badge.NONE)

    private fun setBadge(index: Int, number: Int): NavigationBar {
        val item = items.getOrNull(index) ?: return this
        if (item.badge.number == number) return this
        item.badge.number = number
        // Ширина бейджа зависит от числа, поэтому одной перерисовкой не
        // обойтись: «9» и «999+» занимают разное место.
        host?.requestLayout()
        host?.invalidate()
        host?.notifyStateChanged(item)
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl

        insetBottomPx = ui.insetBottom
        insetLeftPx = ui.insetLeft
        insetRightPx = ui.insetRight

        contentHeightPx = ui.dp(HEIGHT_DP).toInt()
        indicatorWidthPx = ui.dp(INDICATOR_WIDTH_DP)
        indicatorHeightPx = ui.dp(INDICATOR_HEIGHT_DP)
        indicatorTopPx = ui.dp(INDICATOR_TOP_DP)

        // Узкой панели не бывает: она разделяет экран, а не украшает его.
        val width = View.MeasureSpec.getSize(widthSpec)
        // Вырез и жестовая полоса сбоку отнимают ширину у пунктов, но не у
        // фона: в альбомной ориентации крайний пункт иначе уезжает под них.
        val contentWidth = maxOf(0, width - insetLeftPx - insetRightPx)
        itemWidthPx = if (items.isEmpty()) 0f else contentWidth.toFloat() / items.size

        val iconSizePx = ui.dp(ICON_DP)
        val itemWidthSpec =
            View.MeasureSpec.makeMeasureSpec(itemWidthPx.toInt(), View.MeasureSpec.EXACTLY)
        val itemHeightSpec =
            View.MeasureSpec.makeMeasureSpec(contentHeightPx, View.MeasureSpec.EXACTLY)
        for (index in items.indices) {
            val item = items[index]
            // Метрики пилюли знает панель, поэтому она же их и раздаёт: пункт
            // ставит по ним иконку и — главное — ограничивает ими волну.
            item.iconSizePx = iconSizePx
            item.indicatorWidthPx = indicatorWidthPx
            item.indicatorHeightPx = indicatorHeightPx
            item.indicatorTopPx = indicatorTopPx
            item.labelCenterOffsetPx = ui.dp(LABEL_CENTER_DP)
            item.labelPaddingPx = ui.dp(LABEL_PADDING_DP)
            item.rtl = rtl
            item.measure(ui, itemWidthSpec, itemHeightSpec)
        }

        setMeasured(width, contentHeightPx + insetBottomPx)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())

        val contentLeft = l + insetLeftPx
        val contentBottom = b - insetBottomPx
        for (index in items.indices) {
            // Порядок пунктов логический, а не экранный: в RTL первый пункт
            // встаёт у правого края, и зеркалит его панель.
            val slot = if (rtl) items.size - 1 - index else index
            val left = contentLeft + (slot * itemWidthPx).roundToInt()
            val right = contentLeft + ((slot + 1) * itemWidthPx).roundToInt()
            items[index].layout(left, t, right, contentBottom)
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        canvas.drawRect(bounds, ui.fillRole(Role.SURFACE_CONTAINER))
        for (index in items.indices) items[index].draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (index in items.indices) action(items[index])
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = items.lastOrNull { it.contains(event.x, event.y) }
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
     * Отдельный узел нужен ради доступности: сервисам положено видеть пять
     * самостоятельных кнопок, а не одну безымянную панель на всю ширину.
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

        /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
        override fun onRecycled() {
            super.onRecycled()
            ripple.reset()
            pressed = false
        }

        private val bounds = RectF()

        /**
         * Бейдж пункта. Своего места в дереве у него нет — он висит на
         * иконке и озвучивается вместе с подписью, поэтому живёт полем.
         */
        val badge = Badge()

        /** Сторону бейджа задаёт направление вёрстки — раздаёт панель. */
        var rtl = false

        /**
         * Место пилюли под этим пунктом. Своё и неподвижное — даже когда
         * самой пилюли под пунктом нет: в оригинале волна ограничена
         * активным индикатором и у невыбранного пункта тоже.
         */
        private val pill = RectF()

            /** Расставляет панель — метрики пилюли известны только ей. */
        var iconSizePx = 0f
        var indicatorWidthPx = 0f
        var indicatorHeightPx = 0f
        var indicatorTopPx = 0f
        var labelCenterOffsetPx = 0f
        var labelPaddingPx = 0f

        /**
         * Выбранность пункта.
         *
         * Пилюля появляется и исчезает без анимации, и это не упрощение.
         * Она — не самостоятельный объект, а подсветка места под иконкой,
         * и её собственное движение спорит с волной отклика: та идёт ровно
         * по этой же форме, и раскрывающаяся под ней пилюля читается как
         * второй, рассинхронизированный отклик на то же нажатие.
         */
        var selected = false

        var onClick: (() -> Unit)? = null

        private var iconPath: Path? = null
        private var iconLeft = 0f
        private var iconTop = 0f
        private var labelBaseline = 0f

        /** Подпись, укороченная под ширину пункта. */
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
            // Отклик ограничен пилюлей, а не ячейкой. Нажимается вся ячейка —
            // это правильная цель для пальца, — но растекаться на всю её
            // ширину волне нельзя: пункты идут вплотную, и прямоугольник
            // отклика упирается в прямоугольник соседа. В оригинале волна
            // ровно в пилюле, и у невыбранного пункта тоже: место у пилюли
            // есть всегда, занято оно или нет.
            val corner = Shape.resolve(Shape.FULL, pill.height(), ui.density)

            // Пилюля рисуется первой — до фокуса, волны и иконки. Поэтому
            // волна, начатая до переключения, продолжает идти поверх уже
            // раскрывшейся пилюли, а не прячется под неё.
            drawIndicator(canvas, ui)

            // Клавиатурный фокус — подложка той же формы и на том же месте,
            // что и волна. Слой лежит под волной: нажатый и одновременно
            // сфокусированный пункт в M3 показывает оба состояния, и
            // нажатие должно читаться поверх.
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

            // Бейдж последним: он перекрывает иконку, а не наоборот, а до
            // подписи не достаёт вовсе.
            badge.draw(canvas, ui)
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!bounds.contains(event.x, event.y)) return false
                    // Цель для пальца — ячейка, область волны — пилюля.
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

        // ---------------------------------------------------------- внутреннее

        /** Пилюля под иконкой выбранного пункта. */
        private fun drawIndicator(canvas: Canvas, ui: UiContext) {
            if (!selected) return
            val corner = Shape.resolve(Shape.FULL, pill.height(), ui.density)
            canvas.drawRoundRect(pill, corner, corner, ui.fillRole(Role.SECONDARY_CONTAINER))
        }

        // -------------------------------------------------------- доступность

        /** Бейдж входит в подпись пункта — см. [Badge.describe]. */
        override val accessibilityLabel: CharSequence get() = badge.describe(label)

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        /**
         * Отмеченным объявляется только выбранный пункт. Объявить отмечаемыми
         * все — значит заставить TalkBack прочитать «не отмечено» подряд у
         * четырёх пунктов из пяти, хотя сказать нужно ровно одно: где мы
         * сейчас находимся.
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
        const val HEIGHT_DP = 80f
        const val ICON_DP = 24f

        const val INDICATOR_WIDTH_DP = 64f
        const val INDICATOR_HEIGHT_DP = 32f
        const val INDICATOR_TOP_DP = 12f

        /**
         * Середина строки подписи: 12dp сверху, 32dp пилюли, 4dp зазора и
         * половина 16dp строки. Снизу остаётся ровно 16dp — те самые 80dp.
         */
        const val LABEL_CENTER_DP = 56f

        /** Чтобы соседние подписи не сходились вплотную на узком экране. */
        const val LABEL_PADDING_DP = 4f
    }
}
