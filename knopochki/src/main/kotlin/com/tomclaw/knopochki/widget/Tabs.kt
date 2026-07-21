package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import android.widget.OverScroller
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.GlyphCache
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Ripple
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.draw.StateLayer
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Вкладки M3, вариант primary.
 *
 * Ряд живёт в двух режимах, и выбирает между ними сам. Пока вкладки
 * помещаются в ширину — они равной ширины, как и положено fixed tabs.
 * Как только самой широкой стало тесно, ряд превращается в ленту: каждая
 * вкладка занимает своё, а лишнее уезжает за край и прокручивается.
 * Резать подписи в равных долях до последнего нельзя — «Уведомления»
 * и «Уве…» рядом выглядят как ошибка вёрстки, а не как выбор.
 *
 * Прокрутка — на штатных [OverScroller] и [VelocityTracker], как и
 * вертикальная в `Scroll`: у платформы свои коэффициенты трения, и
 * любое самодельное затухание читается как чужое на первом же броске.
 * Краевого свечения ([android.widget.EdgeEffect]) здесь нет намеренно:
 * лента высотой в 48dp, и растянуть в ней нечего — свечение на такой
 * полосе читается как засветка, а не как упор в край.
 *
 * Полоса-индикатор принадлежит ряду, а не вкладке: при переключении она
 * едет между двумя вкладками и в момент перелёта не принадлежит ни одной.
 * Ширину она берёт по подписи, поэтому вместе с местом переезжает и
 * размер — по нему видно, куда именно приехал выбор.
 */
class Tabs : Node() {

    private val tabs = ArrayList<Tab>()

    private val bounds = RectF()
    private val indicator = RectF()
    private val indicatorPath = Path()

    /**
     * Радиусы углов индикатора: верхние скруглены, нижние остаются нулями
     * на всю жизнь узла, поэтому и трогаются только первые четыре.
     */
    private val indicatorRadii = FloatArray(8)

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var heightPx = 0
    private var indicatorHeightPx = 0f
    private var indicatorCornerPx = 0f

    /** Вкладки не поместились и ряд стал лентой. */
    private var scrollable = false
    private var equalWidthPx = 0f
    private var contentWidth = 0

    private var scrollX = 0
    private var scroller: OverScroller? = null
    private var velocity: VelocityTracker? = null
    private var touchSlop = 0
    private var minFlingVelocity = 0
    private var maxFlingVelocity = 0

    private var dragging = false
    private var lastTouchX = 0f
    private var downTouchX = 0f
    private var touchTarget: Tab? = null

    /** Начальное положение ленты выставлено. */
    private var scrollAligned = false

    /**
     * Откуда полоса поехала и когда. Место хранится в координатах ленты, а
     * не экрана: прокрутка посреди перелёта иначе оставила бы точку старта
     * стоять на месте, пока всё остальное едет.
     */
    private var animFromCenter = 0f
    private var animFromWidth = 0f
    private var animStart = 0L

    /** Вкладка, с которой уходит выбор, — она гаснет, пока новая разгорается. */
    private var previousIndex = 0

    private val maxScroll: Int get() = maxOf(0, contentWidth - width)

    /**
     * Выбранная вкладка. Присваивание из кода и нажатие пальцем идут одной
     * дорогой, поэтому колбэк из [tab] срабатывает в обоих случаях, а полоса
     * в обоих случаях едет, а не перескакивает.
     */
    var selectedIndex: Int = 0
        set(value) {
            val target = if (tabs.isEmpty()) {
                value.coerceAtLeast(0)
            } else {
                value.coerceIn(0, tabs.size - 1)
            }
            if (field == target) return

            // До первой укладки ехать неоткуда: границы вкладок ещё нулевые,
            // и полоса вылетела бы из левого края экрана.
            if (width > 0) {
                val now = AnimationUtils.currentAnimationTimeMillis()
                animFromCenter = indicatorCenterAt(now)
                animFromWidth = indicatorWidthAt(now)
                animStart = now
            } else {
                animStart = 0L
            }

            previousIndex = field
            field = target
            syncSelection()

            tabs.getOrNull(previousIndex)?.let { host?.notifyStateChanged(it) }
            tabs.getOrNull(target)?.let { tab ->
                tab.onSelected?.invoke()
                host?.notifyStateChanged(tab)
            }
            host?.invalidate()
        }

    /**
     * Добавляет вкладку. Индекс запоминается на месте, а не ищется по списку
     * при нажатии: вкладки только добавляются, и порядок им не меняют.
     */
    /**
     * Порядок аргументов обратный тому, что у `NavigationBar.item` и
     * `NavigationDrawer.item`, и это не недосмотр. У вкладки обязательна
     * подпись, а иконки может не быть вовсе; у пункта навигации наоборот —
     * иконка обязательна. Первым идёт то, без чего элемента не существует.
     */
    fun tab(label: String, icon: Glyph? = null, onSelected: (() -> Unit)? = null): Tabs {
        val index = tabs.size
        val node = Tab(label, icon, onSelected)
        node.onClick = { selectedIndex = index }
        tabs.add(node)
        syncSelection()
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        ensureHelpers(ui)

        indicatorHeightPx = ui.dp(INDICATOR_HEIGHT_DP)
        indicatorCornerPx = Shape.resolve(Shape.EXTRA_SMALL, indicatorHeightPx, ui.density)

        // Узкого ряда не бывает: вкладки делят экран, а не украшают его.
        val width = View.MeasureSpec.getSize(widthSpec)

        var withIcons = false
        for (index in tabs.indices) {
            if (tabs[index].hasIcon) {
                withIcons = true
                break
            }
        }
        // Ряд с иконками выше целиком, даже если иконка есть не у всех:
        // вкладки разной высоты в одном ряду не бывают.
        heightPx = ui.dp(if (withIcons) HEIGHT_WITH_ICON_DP else HEIGHT_DP).toInt()

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val heightExactly = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)

        var widest = 0
        var total = 0
        for (index in tabs.indices) {
            val tab = tabs[index]
            tab.iconSizePx = ui.dp(ICON_DP)
            tab.iconGapPx = ui.dp(ICON_GAP_DP)
            tab.paddingPx = ui.dp(PADDING_DP)
            tab.minWidthPx = ui.dp(MIN_WIDTH_DP)
            tab.minIndicatorWidthPx = ui.dp(MIN_INDICATOR_WIDTH_DP)
            tab.measure(ui, free, heightExactly)
            widest = maxOf(widest, tab.measuredWidth)
            total += tab.measuredWidth
        }

        // Равные доли годятся, только если в свою долю влезает самая широкая
        // вкладка: иначе равенство достигается обрезанием одной подписи.
        scrollable = tabs.isNotEmpty() && widest * tabs.size > width
        if (scrollable) {
            equalWidthPx = 0f
            contentWidth = total
        } else {
            equalWidthPx = if (tabs.isEmpty()) 0f else width.toFloat() / tabs.size
            contentWidth = width
            // Второй проход: в равных долях подпись мерится под новую ширину.
            val exact = View.MeasureSpec.makeMeasureSpec(
                equalWidthPx.toInt(),
                View.MeasureSpec.EXACTLY,
            )
            for (index in tabs.indices) {
                tabs[index].measure(ui, exact, heightExactly)
            }
        }

        setMeasured(width, heightPx)
    }

    private fun ensureHelpers(ui: UiContext) {
        if (scroller != null) return
        val configuration = ViewConfiguration.get(ui.context)
        touchSlop = configuration.scaledTouchSlop
        minFlingVelocity = configuration.scaledMinimumFlingVelocity
        maxFlingVelocity = configuration.scaledMaximumFlingVelocity
        scroller = OverScroller(ui.context)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        // Лента, не поместившаяся в ширину, в RTL начинается от правого края:
        // первая вкладка обязана быть видна, а в зеркальной вёрстке она справа.
        if (!scrollAligned && maxScroll > 0) {
            if (rtl) scrollX = maxScroll
            scrollAligned = true
        }
        clampScroll()
        layoutTabs()
    }

    private fun clampScroll() {
        scrollX = scrollX.coerceIn(0, maxScroll)
    }

    /**
     * Лента едет вместе с укладкой, а не только с холстом: иначе попадания
     * пальцем и виртуальное дерево доступности разъедутся с картинкой.
     */
    private fun layoutTabs() {
        var x = (left - scrollX).toFloat()
        for (slot in tabs.indices) {
            // Порядок вкладок логический, а не экранный: в RTL первая встаёт
            // у правого края, и зеркалит его ряд.
            val tab = tabs[if (rtl) tabs.size - 1 - slot else slot]
            val tabWidth = if (scrollable) tab.measuredWidth.toFloat() else equalWidthPx
            tab.layout(x.roundToInt(), top, (x + tabWidth).roundToInt(), bottom)
            x += tabWidth
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        canvas.drawRect(bounds, ui.fillRole(Role.SURFACE))
        if (tabs.isEmpty()) return

        advanceFling(ui)

        val now = AnimationUtils.currentAnimationTimeMillis()
        if (animStart != 0L && now - animStart < Motion.DURATION_MEDIUM_2) {
            ui.requestFrame()
        }
        val progress = progressAt(now)

        // Лента шире ряда — режем по своим границам, иначе уехавшие вкладки
        // разрисуют содержимое под собой.
        val save = canvas.save()
        canvas.clipRect(bounds)
        for (index in tabs.indices) {
            val tab = tabs[index]
            // Гаснет только та вкладка, с которой ушёл выбор. Считать долю по
            // расстоянию до полосы было бы короче, но тогда при перелёте через
            // весь ряд промежуточные вкладки подмигивали бы ей вслед.
            tab.fraction = when (index) {
                selectedIndex -> progress
                previousIndex -> 1f - progress
                else -> 0f
            }
            tab.draw(canvas, ui)
        }
        drawIndicator(canvas, ui, now)
        canvas.restoreToCount(save)
    }

    private fun drawIndicator(canvas: Canvas, ui: UiContext, now: Long) {
        if (selectedIndex !in tabs.indices) return
        val indicatorWidth = indicatorWidthAt(now)
        if (indicatorWidth <= 0f) return

        val center = indicatorCenterAt(now) - scrollX
        indicator.set(
            center - indicatorWidth / 2f,
            bounds.bottom - indicatorHeightPx,
            center + indicatorWidth / 2f,
            bounds.bottom,
        )
        // Скругление только сверху: снизу полоса лежит на кромке ряда, и
        // круглые углы там читались бы как щель под ней.
        val corner = minOf(indicatorCornerPx, indicator.width() / 2f)
        indicatorRadii[0] = corner
        indicatorRadii[1] = corner
        indicatorRadii[2] = corner
        indicatorRadii[3] = corner
        indicatorPath.reset()
        indicatorPath.addRoundRect(indicator, indicatorRadii, Path.Direction.CW)
        canvas.drawPath(indicatorPath, ui.fillRole(Role.PRIMARY))
    }

    private fun advanceFling(ui: UiContext) {
        val scroller = scroller ?: return
        if (!scroller.computeScrollOffset()) return
        val previous = scrollX
        scrollX = scroller.currX.coerceIn(0, maxScroll)
        if (scrollX != previous) layoutTabs()
        ui.requestFrame()
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (index in tabs.indices) action(tabs[index])
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (tabs.isEmpty()) return false
        // Лента помещается целиком — тащить нечего, и жест сразу уходит вкладке.
        if (!scrollable) return dispatchToTab(event, ui)

        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller?.forceFinished(true)
                dragging = false
                downTouchX = event.x
                lastTouchX = event.x
                // Сначала отдаём нажатие вкладке: она должна успеть показать
                // волну, даже если жест окажется прокруткой.
                touchTarget = tabs.lastOrNull { it.contains(event.x, event.y) }
                touchTarget?.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.x - downTouchX) > touchSlop) {
                    dragging = true
                    // Отсчёт ведём от текущей точки, иначе лента дёрнется на
                    // всю величину slop в первый же кадр.
                    lastTouchX = event.x
                    cancelTabTouch(event, ui)
                }
                if (dragging) {
                    applyScroll(lastTouchX - event.x, ui)
                    lastTouchX = event.x
                } else {
                    touchTarget?.onTouch(event, ui)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    tracker.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    val velocityX = -tracker.xVelocity.toInt()
                    if (abs(velocityX) > minFlingVelocity && maxScroll > 0) {
                        scroller?.fling(scrollX, 0, velocityX, 0, 0, maxScroll, 0, 0)
                    }
                } else {
                    touchTarget?.onTouch(event, ui)
                }
                releaseTracker()
                dragging = false
                touchTarget = null
                ui.requestFrame()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!dragging) touchTarget?.onTouch(event, ui)
                releaseTracker()
                dragging = false
                touchTarget = null
                return true
            }
        }
        return false
    }

    private fun dispatchToTab(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = tabs.lastOrNull { it.contains(event.x, event.y) }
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

    private fun applyScroll(delta: Float, ui: UiContext) {
        val previous = scrollX
        scrollX = (scrollX + delta.toInt()).coerceIn(0, maxScroll)
        if (scrollX != previous) layoutTabs()
        ui.invalidate()
    }

    private fun cancelTabTouch(event: MotionEvent, ui: UiContext) {
        val target = touchTarget ?: return
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        target.onTouch(cancel, ui)
        cancel.recycle()
    }

    private fun releaseTracker() {
        velocity?.recycle()
        velocity = null
    }

    override fun onDetached() {
        releaseTracker()
        super.onDetached()
    }

    // ------------------------------------------------------------ внутреннее

    private fun syncSelection() {
        for (index in tabs.indices) {
            tabs[index].selected = index == selectedIndex
        }
    }

    /** Доля перелёта: 0 — полоса у прежней вкладки, 1 — доехала. */
    private fun progressAt(now: Long): Float {
        if (animStart == 0L) return 1f
        val fraction = ((now - animStart).toFloat() / Motion.DURATION_MEDIUM_2).coerceIn(0f, 1f)
        return Motion.emphasized.getInterpolation(fraction)
    }

    /**
     * Центр полосы в координатах ленты: живая укладка вкладки плюс текущая
     * прокрутка. Считать в экранных координатах нельзя — при броске лента
     * уезжает, и запомненная точка старта осталась бы висеть на месте.
     */
    private fun indicatorCenterAt(now: Long): Float {
        val target = (tabs.getOrNull(selectedIndex)?.centerX ?: 0f) + scrollX
        if (animStart == 0L) return target
        return animFromCenter + (target - animFromCenter) * progressAt(now)
    }

    private fun indicatorWidthAt(now: Long): Float {
        val target = tabs.getOrNull(selectedIndex)?.indicatorWidthPx ?: 0f
        if (animStart == 0L) return target
        return animFromWidth + (target - animFromWidth) * progressAt(now)
    }

    /**
     * Вкладка.
     *
     * Отдельный узел нужен ради доступности: сервисам положено видеть
     * самостоятельные кнопки, а не один безымянный ряд на всю ширину.
     */
    private class Tab(
        val label: String,
        private val icon: Glyph?,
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

        /** Расставляет ряд — только он знает высоту и наличие иконок у соседей. */
        var iconSizePx = 0f
        var iconGapPx = 0f
        var paddingPx = 0f
        var minWidthPx = 0f
        var minIndicatorWidthPx = 0f

        /** Доля выбранности: 0 — вкладка в покое, 1 — под ней стоит полоса. */
        var fraction = 0f

        var selected = false

        var onClick: (() -> Unit)? = null

        val hasIcon: Boolean get() = icon != null

        /** Ширина полосы под этой вкладкой — считается по подписи. */
        var indicatorWidthPx = 0f
            private set

        private var iconPath: Path? = null
        private var iconLeft = 0f
        private var iconTop = 0f
        private var labelBaseline = 0f

        /** Подпись, укороченная под ширину вкладки. */
        private var visibleLabel: CharSequence = label
        private var labelLimitPx = -1f
        /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
        private var measuredTextScale = 0f
        private var pressed = false

        val centerX: Float get() = (left + right) / 2f

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            if (measuredTextScale != ui.textScale) {
                paint.textSize = ui.sp(LABEL_STYLE.sizeSp)
                paint.typeface = if (LABEL_STYLE.isMedium) ui.medium else ui.regular
                measuredTextScale = ui.textScale
                labelLimitPx = -1f
            }

            val intrinsic = maxOf(
                ceil(paint.measureText(label) + paddingPx * 2f).toInt(),
                ceil(minWidthPx).toInt(),
            )
            val size = View.MeasureSpec.getSize(widthSpec)
            val width = when (View.MeasureSpec.getMode(widthSpec)) {
                View.MeasureSpec.EXACTLY -> size
                View.MeasureSpec.AT_MOST -> minOf(size, intrinsic)
                else -> intrinsic
            }

            // Подпись режется здесь, а не в кадре: ellipsize выделяет строку,
            // и звать его на каждой отрисовке — мусор по кадру на вкладку.
            val limit = maxOf(0f, width - paddingPx * 2f)
            if (limit != labelLimitPx) {
                visibleLabel = TextUtils.ellipsize(label, paint, limit, TextUtils.TruncateAt.END)
                labelLimitPx = limit
            }
            // Совсем короткая подпись не должна оставлять от полосы точку:
            // индикатор шириной в букву читается как соринка на экране.
            indicatorWidthPx = maxOf(
                paint.measureText(visibleLabel, 0, visibleLabel.length),
                minIndicatorWidthPx,
            )
            setMeasured(width, View.MeasureSpec.getSize(heightSpec))
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            // Базовая линия считается здесь: paint.fontMetrics выделяет объект,
            // а ascent/descent отдают то же самое числами.
            val ascent = paint.ascent()
            val descent = paint.descent()
            if (icon != null && iconSizePx > 0f) {
                // Иконка с подписью — единый блок, и центрируется он целиком:
                // выравнивать их по отдельности значит развалить ряд, где
                // иконка есть не у всех вкладок.
                val block = iconSizePx + iconGapPx + (descent - ascent)
                val blockTop = t + (height - block) / 2f
                iconLeft = centerX - iconSizePx / 2f
                iconTop = blockTop
                labelBaseline = blockTop + iconSizePx + iconGapPx - ascent
                iconPath = GlyphCache.path(icon, iconSizePx)
            } else {
                labelBaseline = t + height / 2f - (ascent + descent) / 2f
            }
        }

        override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

        override fun draw(canvas: Canvas, ui: UiContext) {
            val content = ColorMath.lerp(ui[Role.ON_SURFACE_VARIANT], ui[Role.PRIMARY], fraction)
            // Клавиатурный фокус — подложка по всей вкладке, той же формы, что
            // и волна, и по той же причине без скругления. Слой лежит под
            // волной: нажатая и одновременно сфокусированная вкладка в M3
            // показывает оба состояния, и нажатие должно читаться поверх.
            if (isFocused) {
                StateLayer.draw(canvas, bounds, Shape.NONE, content, StateLayer.FOCUS, ui.paint)
            }
            // Отклик занимает вкладку целиком и обрезается ровно по её
            // прямоугольнику: скругления здесь нет и быть не может — вкладки
            // идут вплотную, и скруглённый отклик на стыке читался бы как
            // дырка в ряду. Накрыть всю вкладку — работа [Ripple]: одним
            // растущим кругом прямоугольник не закрывается, пока круг не
            // дорос до углов, и по бокам торчали бы его «уши».
            if (ripple.draw(canvas, bounds, Shape.NONE, content, ui.paint)) {
                ui.requestFrame()
            }
            iconPath?.let { path ->
                GlyphCache.draw(canvas, path, iconLeft, iconTop, content, ui.paint)
            }
            paint.color = content
            canvas.drawText(visibleLabel, 0, visibleLabel.length, centerX, labelBaseline, paint)
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!bounds.contains(event.x, event.y)) return false
                    ripple.press(event.x, event.y, bounds)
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

        override val accessibilityLabel: CharSequence get() = label

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        /**
         * Отмеченной объявляется только выбранная вкладка. Объявить
         * отмечаемыми все — значит заставить TalkBack прочитать «не отмечено»
         * подряд у всего ряда, хотя сказать нужно ровно одно: где мы сейчас.
         */
        override val isAccessibilityCheckable: Boolean get() = selected

        override val isAccessibilityChecked: Boolean get() = selected

        override fun performAccessibilityClick(ui: UiContext): Boolean {
            val action = onClick ?: return false
            action()
            return true
        }

        private companion object {
            val LABEL_STYLE = TextStyle.LABEL_LARGE
        }
    }

    private companion object {
        const val HEIGHT_DP = 48f
        const val HEIGHT_WITH_ICON_DP = 64f

        const val ICON_DP = 24f
        const val ICON_GAP_DP = 2f

        const val PADDING_DP = 16f
        const val MIN_WIDTH_DP = 90f

        const val INDICATOR_HEIGHT_DP = 3f
        const val MIN_INDICATOR_WIDTH_DP = 24f
    }
}
