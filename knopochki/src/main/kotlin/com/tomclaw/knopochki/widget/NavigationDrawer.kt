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
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role
import kotlin.math.ceil

/**
 * Модальная боковая панель навигации M3.
 *
 * Занимает всю выданную площадь: затемнение обязано накрыть экран целиком,
 * а панель — прижаться к стороне начала вёрстки (в RTL это правый край).
 * Значит, площадь ей должен кто-то выдать — корень `KnopochkiView`, `Box`
 * или `Column.addFilling`; от родителя, который меряет детей с UNSPECIFIED,
 * панели достанется ноль.
 *
 * Скруглены только углы, обращённые внутрь экрана. Со стороны кромки, из-за
 * которой панель выезжает, углы прямые: скруглить их значило бы показать,
 * что панель на экране просто лежит, а не приехала из-за края. Поэтому
 * форма собирается через [Path] — `drawRoundRect` умеет либо все четыре
 * угла, либо ни одного.
 *
 * Тянуть можно за любое место панели, а не только за её кромку: движение
 * пальцем в сторону закрытия — первое, что пробует рука, и панель, которая
 * на него не отвечает, ощущается заклинившей. Пункт под пальцем нажатие
 * получает и, если жест окажется перетаскиванием, отменяется — та же схема,
 * что в [BottomSheet] и `Scroll`.
 *
 * До конца экрана панель не растягивается: полоска исходного содержимого у
 * дальнего края — единственное, чем модальная панель отличается от нового
 * экрана, и по ней же видно, куда ткнуть, чтобы её закрыть.
 */
class NavigationDrawer(
    var onClose: (() -> Unit)? = null,
) : Node() {

    /** Строки в порядке вёрстки: заголовки разделов вперемешку с пунктами. */
    private val rows = ArrayList<Entry>()

    /** Только пункты — по их порядку считается [selectedIndex]. */
    private val items = ArrayList<Item>()

    private val scrim = RectF()
    private val panel = RectF()
    private val content = RectF()
    private val shape = Path()
    private val corners = FloatArray(8)

    /** Контекст с последнего measure — строителю нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var animStart = 0L
    private var animFrom = 0f

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var panelWidthPx = 0
    private var itemMarginPx = 0
    private var listPaddingPx = 0
    private var insetTopPx = 0
    private var insetBottomPx = 0
    private var cornerPx = 0f

    /** Пункты не поместились между вставками — рисуем с обрезкой. */
    private var clipped = false

    private var touchSlop = 0
    private var minFlingVelocity = 0
    private var velocity: VelocityTracker? = null

    private var grabbed = false
    private var dragging = false
    private var downX = 0f
    private var dragOffset = 0f
    private var touchTarget: Entry? = null

    private var opened = false

    val isOpen: Boolean get() = opened

    /**
     * Выбранный пункт. Присваивание из кода и нажатие пальцем идут одной
     * дорогой, поэтому обработчик [item] срабатывает в обоих случаях.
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

    /** Заголовок раздела. Сам по себе не нажимается — это подпись над группой. */
    fun section(title: String): NavigationDrawer {
        rows.add(Section(title))
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    /**
     * Добавляет пункт. Индекс запоминается на месте, а не ищется по списку
     * при нажатии: пункты только добавляются, и порядок им не меняют.
     */
    fun item(icon: Glyph, label: String, onSelected: (() -> Unit)? = null): NavigationDrawer {
        val index = items.size
        val node = Item(icon, label, onSelected)
        node.onClick = {
            // Панель закрывается до выбора: выбор пункта — это переход, и
            // держать её раскрытой поверх нового экрана незачем. Обработчик,
            // который откроет панель заново, своё открытие так не потеряет.
            close()
            selectedIndex = index
        }
        items.add(node)
        rows.add(node)
        syncSelection()
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    fun open() {
        if (opened) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        // Отсчёт ведём от того, что сейчас на экране: панель, открытая на
        // середине ухода, обязана поехать оттуда, где её застали.
        animFrom = progressAt(now)
        animStart = now
        opened = true
        dragOffset = 0f
        // Видимость меняет занимаемую высоту с нуля на весь экран, поэтому
        // одной перерисовкой не обойтись.
        host?.requestLayout()
        host?.invalidate()
    }

    fun close() {
        if (!opened) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        animFrom = progressAt(now)
        animStart = now
        opened = false
        host?.invalidate()
        onClose?.invoke()
    }

    // ------------------------------------------------------ measure / layout

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val width = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        val height = maxOf(0, View.MeasureSpec.getSize(heightSpec))
        if (!isOnScreen) {
            // Закрытая панель не имеет права занимать экран: в колонке она
            // иначе навсегда отжимает содержимое вниз.
            setMeasured(width, 0)
            return
        }
        if (touchSlop == 0) {
            val configuration = ViewConfiguration.get(ui.context)
            touchSlop = configuration.scaledTouchSlop
            minFlingVelocity = configuration.scaledMinimumFlingVelocity
        }

        rtl = ui.isRtl
        insetTopPx = ui.insetTop
        insetBottomPx = ui.insetBottom
        itemMarginPx = ui.dp(ITEM_MARGIN_DP).toInt()
        listPaddingPx = ui.dp(LIST_PADDING_DP).toInt()
        cornerPx = Shape.resolve(Shape.EXTRA_LARGE, height.toFloat(), ui.density)
        panelWidthPx = minOf(ui.dp(WIDTH_DP), width - ui.dp(EDGE_GAP_DP)).toInt().coerceAtLeast(0)

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        // Пункт живёт в своей пилюле, отступив от кромок панели, а заголовок
        // раздела — во всю её ширину: отступ он отмеряет себе сам.
        val itemSpec = View.MeasureSpec.makeMeasureSpec(
            maxOf(0, panelWidthPx - itemMarginPx * 2),
            View.MeasureSpec.EXACTLY,
        )
        val sectionSpec =
            View.MeasureSpec.makeMeasureSpec(panelWidthPx, View.MeasureSpec.EXACTLY)
        for (index in rows.indices) {
            val row = rows[index]
            row.rtl = rtl
            row.measure(ui, if (row is Item) itemSpec else sectionSpec, free)
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        scrim.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        if (!isOnScreen) return

        val panelLeft = if (rtl) (r - panelWidthPx).toFloat() else l.toFloat()
        panel.set(panelLeft, t.toFloat(), panelLeft + panelWidthPx, b.toFloat())

        // Прямые углы — со стороны кромки, из-за которой панель выезжает.
        // Порядок в массиве: левый верхний, правый верхний, правый нижний,
        // левый нижний — по паре на угол.
        val start = if (rtl) cornerPx else 0f
        val end = if (rtl) 0f else cornerPx
        corners[0] = start; corners[1] = start
        corners[2] = end; corners[3] = end
        corners[4] = end; corners[5] = end
        corners[6] = start; corners[7] = start
        // Контур собирается на разметке: в кадре ему делать нечего, а меняют
        // его только ширина панели и направление вёрстки.
        shape.reset()
        shape.addRoundRect(panel, corners, Path.Direction.CW)

        // Панель уходит фоном под системные панели, а список — нет: заголовок
        // иначе оказывается под часами, а последний пункт — под навигацией.
        val top = t + insetTopPx + listPaddingPx
        val bottom = b - insetBottomPx - listPaddingPx
        content.set(panel.left, top.toFloat(), panel.right, maxOf(top, bottom).toFloat())

        var y = top
        for (index in rows.indices) {
            val row = rows[index]
            val margin = if (row is Item) itemMarginPx else 0
            row.layout(
                (panel.left + margin).toInt(),
                y,
                (panel.right - margin).toInt(),
                y + row.measuredHeight,
            )
            y += row.measuredHeight
        }
        // Прокрутки у панели нет: список из полусотни пунктов — это уже
        // экран. Но и вылезать из-под навигационной полосы он не должен.
        clipped = y > bottom
    }

    // ------------------------------------------------------------------ кадр

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (!opened && progress <= 0f) {
            // Панель доиграла уход, но разметка всё ещё держит под неё весь
            // экран — узнать о нуле она может только следующим проходом.
            if (measuredHeight > 0) ui.requestLayout()
            return
        }
        if (!dragging && now - animStart < Motion.DURATION_MEDIUM_4) ui.requestFrame()

        canvas.drawRect(
            scrim,
            ui.fill(ColorMath.withAlpha(ui[Role.SCRIM], SCRIM_ALPHA * progress)),
        )

        // Уезжает панель вместе с содержимым, поэтому сдвигается холст, а не
        // каждая строка: у строк своя укладка, и трогать её ради анимации
        // значило бы пересчитывать вёрстку по шестьдесят раз в секунду.
        val shift = panelWidthPx * (1f - progress)
        val save = canvas.save()
        canvas.translate(if (rtl) shift else -shift, 0f)

        Elevation.draw(
            canvas = canvas,
            bounds = panel,
            cornerPx = cornerPx,
            level = Elevation.LEVEL_1,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawPath(shape, ui.fillRole(Role.SURFACE_CONTAINER_LOW))

        val rowsSave = canvas.save()
        // Обрезка взводится на разметке: тень рисуется заведомо снаружи
        // панели, поэтому clip ставится строго после неё.
        if (clipped) canvas.clipRect(content)
        // Обход по индексу, а не for-in: итератор списка — это объект,
        // а здесь кадр, который рисуется по шестьдесят раз в секунду.
        for (index in rows.indices) rows[index].draw(canvas, ui)
        canvas.restoreToCount(rowsSave)

        canvas.restoreToCount(save)
    }

    // ----------------------------------------------------------------- ввод

    /**
     * Пока панель на экране, горизонтальный жест принадлежит ей целиком:
     * иначе свайп от края закрывал бы не панель, а экран под ней.
     */
    override fun wantsDragGesture(x: Float, y: Float): Boolean = isOnScreen

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!isOnScreen) return false
        // Уходящая панель уже ни на что не отвечает, но касания сквозь себя
        // не пропускает: за четыре сотни миллисекунд палец успел бы нажать
        // на то, что она только что закрывала.
        if (!opened) return true

        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!panel.contains(event.x, event.y)) {
                    // Остаток жеста панели уже не интересен: она уходит, и
                    // до ACTION_UP дело не дойдёт — его съест проверка выше.
                    releaseTracker()
                    close()
                    return true
                }
                grabbed = true
                dragging = false
                downX = event.x
                touchTarget = rows.lastOrNull { it.contains(event.x, event.y) }
                touchTarget?.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!grabbed) return true
                if (!dragging && closingDistance(event.x) > touchSlop) {
                    dragging = true
                    cancelRowTouch(event, ui)
                }
                if (dragging) {
                    dragOffset = closingDistance(event.x).coerceAtLeast(0f)
                    ui.invalidate()
                } else {
                    touchTarget?.onTouch(event, ui)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!grabbed) return true
                grabbed = false
                if (dragging) {
                    tracker.computeCurrentVelocity(1000)
                    // Брошенная панель уезжает по скорости, а не по тому, где
                    // палец отпустили: короткий резкий смах закрывает её, даже
                    // если сдвинуть удалось всего на палец.
                    val flung = closingVelocity(tracker.xVelocity) > minFlingVelocity
                    val pastHalf = dragOffset > panelWidthPx / 2f
                    val now = AnimationUtils.currentAnimationTimeMillis()
                    animFrom = progressAt(now)
                    animStart = now
                    dragging = false
                    dragOffset = 0f
                    if (flung || pastHalf) {
                        opened = false
                        onClose?.invoke()
                    }
                    ui.invalidate()
                } else {
                    touchTarget?.onTouch(event, ui)
                }
                touchTarget = null
                releaseTracker()
                return true
            }
        }
        return false
    }

    /**
     * Насколько палец ушёл в сторону закрытия. В RTL панель прижата к
     * правому краю, и закрывает её движение вправо, а не влево.
     */
    private fun closingDistance(x: Float): Float = if (rtl) x - downX else downX - x

    private fun closingVelocity(velocityX: Float): Float = if (rtl) velocityX else -velocityX

    private fun cancelRowTouch(event: MotionEvent, ui: UiContext) {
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

    // ---------------------------------------------------------- доступность

    /**
     * Строки отдаются по одной: у самой панели подписи для содержимого нет,
     * а прочитанная целиком она превратилась бы в простыню, в которой нечего
     * нажать.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        if (!isOnScreen) return
        for (index in rows.indices) action(rows[index])
    }

    /** Пока панель на экране, подложку читать нельзя. */
    override val isAccessibilityModal: Boolean get() = isOnScreen

    /** Закрытой панели для сервисов доступности не существует. */
    override val accessibilityLabel: CharSequence?
        get() = if (isOnScreen) Strings.current.navigationDrawer else null

    // ------------------------------------------------------------ внутреннее

    private fun syncSelection() {
        for (index in items.indices) {
            items[index].selected = index == selectedIndex
        }
    }

    /** Панель занимает место, пока открыта или пока не доиграла уход. */
    private val isOnScreen: Boolean
        get() = opened || progressAt(AnimationUtils.currentAnimationTimeMillis()) > 0f

    /** Доля выезда: 0 — панель за кромкой экрана, 1 — раскрыта. */
    private fun progressAt(now: Long): Float {
        if (dragging && panelWidthPx > 0) {
            return (1f - dragOffset / panelWidthPx).coerceIn(0f, 1f)
        }
        val target = if (opened) 1f else 0f
        if (animStart == 0L) return target
        val fraction =
            ((now - animStart).toFloat() / Motion.DURATION_MEDIUM_4).coerceIn(0f, 1f)
        return animFrom + (target - animFrom) * Motion.emphasized.getInterpolation(fraction)
    }

    /** Строка панели: заголовок раздела или пункт. */
    private abstract class Entry : Node() {
        /** Направление вёрстки с последнего measure панели. */
        var rtl = false
    }

    /**
     * Пункт панели.
     *
     * Отдельный узел нужен ради доступности: сервисам положено видеть
     * несколько самостоятельных кнопок, а не одну безымянную панель во весь
     * экран. Готовый [ListItem] не подошёл: ему нужен `bodyLarge` во всю
     * ширину без собственного контейнера, а здесь — `labelLarge` в пилюле,
     * которая у выбранного пункта закрашена.
     */
    private class Item(
        private val icon: Glyph,
        private val label: String,
        val onSelected: (() -> Unit)?,
    ) : Entry() {

        /** Иконка, подпись, волна и нажатие — общее с пунктом меню. */
        private val row = IconLabelRow()

        /** Строка уходит в пул: волна и нажатие принадлежали прежнему индексу. */
        override fun onRecycled() {
            super.onRecycled()
            row.reset()
        }

        private val bounds = RectF()

        var selected = false
        var onClick: (() -> Unit)? = null

        private var paddingPx = 0f
        private var iconSizePx = 0f
        private var gapPx = 0f
        private var iconLeft = 0f
        private var iconTop = 0f
        private var textX = 0f
        private var baseline = 0f

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            paddingPx = ui.dp(ITEM_PADDING_DP)
            iconSizePx = ui.dp(ICON_DP)
            gapPx = ui.dp(ICON_GAP_DP)
            row.configure(ui, LABEL_STYLE)

            val width = maxOf(0, View.MeasureSpec.getSize(widthSpec))
            val available = maxOf(0f, width - paddingPx * 2f - iconSizePx - gapPx)
            row.ellipsize(label, available)
            // Высота пункта фиксированная: 56dp — это и минимум под палец, и
            // высота, в которую однострочный `labelLarge` укладывается с
            // запасом даже при системном шрифте, увеличенном вдвое.
            setMeasured(width, ceil(ui.dp(ITEM_HEIGHT_DP)).toInt())
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            // Иконка и подпись идут от начала строки, а начало в RTL — правый
            // край: отступ тот же, край другой. Выравнивание задаётся кисти,
            // а не пересчётом координаты: ширину подписи иначе пришлось бы
            // мерить на каждом кадре.
            if (rtl) {
                iconLeft = r - paddingPx - iconSizePx
                textX = iconLeft - gapPx
            } else {
                iconLeft = l + paddingPx
                textX = iconLeft + iconSizePx + gapPx
            }
            row.align(rtl)
            iconTop = bounds.centerY() - iconSizePx / 2f
            baseline = row.baseline(bounds.centerY())
            row.setIcon(icon, iconSizePx)
        }

        override fun contains(x: Float, y: Float): Boolean = bounds.contains(x, y)

        override fun draw(canvas: Canvas, ui: UiContext) {
            // FULL на пилюле даёт радиус в половину высоты — по нему же
            // обрезается и волна нажатия.
            val corner = Shape.resolve(Shape.FULL, bounds.height(), ui.density)
            val content = if (selected) {
                ui[Role.ON_SECONDARY_CONTAINER]
            } else {
                ui[Role.ON_SURFACE_VARIANT]
            }

            // У невыбранного пункта контейнера нет вовсе: панель под ним и
            // так своей роли, а лишняя заливка съела бы разницу с выбранным.
            if (selected) {
                canvas.drawRoundRect(bounds, corner, corner, ui.fillRole(Role.SECONDARY_CONTAINER))
            }

            // Клавиатурный фокус — плёнка по форме пилюли, той же, что у
            // волны. Ложится под волну: нажатый и одновременно сфокусированный
            // пункт показывает оба слоя, и верхним обязано быть нажатие.
            if (isFocused) {
                row.drawFocus(canvas, bounds, corner, content, ui)
            }

            if (row.drawRipple(canvas, bounds, corner, content, ui)) {
                ui.requestFrame()
            }

            row.drawIcon(canvas, iconLeft, iconTop, content, ui)
            row.drawText(canvas, textX, baseline, content)
        }

        override fun onTouch(event: MotionEvent, ui: UiContext): Boolean =
            row.onTouch(event, bounds, ui) { onClick?.invoke() }

        // -------------------------------------------------------- доступность

        override val accessibilityLabel: CharSequence get() = label

        override val accessibilityClassName: String get() = ClassNames.BUTTON

        override val isAccessibilityClickable: Boolean get() = true

        /**
         * Отмечаемым объявляется только выбранный пункт. Объявить такими все —
         * значит заставить TalkBack прочитать «не отмечено» подряд у четырёх
         * пунктов из пяти, хотя сказать нужно ровно одно: где мы находимся.
         */
        override val isAccessibilityCheckable: Boolean get() = selected

        override val isAccessibilityChecked: Boolean get() = selected

        override fun performAccessibilityClick(ui: UiContext): Boolean {
            val action = onClick ?: return false
            action()
            return true
        }
    }

    /**
     * Заголовок раздела.
     *
     * Для сервисов доступности он видим, но не нажимаем: это подпись над
     * группой, и обход по ней проходит, ничего не предлагая сделать.
     */
    private class Section(private val title: String) : Entry() {

        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val metrics = Paint.FontMetrics()

        private var paddingPx = 0f
        private var textX = 0f
        private var baseline = 0f

        private var display: CharSequence = title
        private var ellipsizedFor = -1f

        /** Ключ кэша — масштаб текста, а не плотность: см. UiContext.textScale. */
        private var measuredTextScale = 0f

        override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
            paddingPx = ui.dp(SECTION_PADDING_DP)
            if (measuredTextScale != ui.textScale) {
                paint.textSize = ui.sp(SECTION_STYLE.sizeSp)
                paint.typeface = if (SECTION_STYLE.isMedium) ui.medium else ui.regular
                paint.getFontMetrics(metrics)
                measuredTextScale = ui.textScale
                ellipsizedFor = -1f
            }

            val width = maxOf(0, View.MeasureSpec.getSize(widthSpec))
            val available = maxOf(0f, width - paddingPx * 2f)
            if (ellipsizedFor != available) {
                display = TextUtils.ellipsize(title, paint, available, TextUtils.TruncateAt.END)
                ellipsizedFor = available
            }
            // Межстрочное расстояние берётся из типографики M3, но не меньше
            // того, что реально занимает шрифт: при крупной системной
            // настройке метрики перерастают табличное значение, и заголовок
            // слипся бы с первым пунктом.
            val line = maxOf(ui.sp(SECTION_STYLE.lineHeightSp), metrics.descent - metrics.ascent)
            setMeasured(width, ceil(line + paddingPx * 2f).toInt())
        }

        override fun layout(l: Int, t: Int, r: Int, b: Int) {
            super.layout(l, t, r, b)
            textX = if (rtl) r - paddingPx else l + paddingPx
            paint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            baseline = (t + b) / 2f - (metrics.ascent + metrics.descent) / 2f
        }

        override fun draw(canvas: Canvas, ui: UiContext) {
            paint.color = ui[Role.ON_SURFACE_VARIANT]
            canvas.drawText(display, 0, display.length, textX, baseline, paint)
        }

        override val accessibilityLabel: CharSequence get() = title

        override val accessibilityClassName: String get() = ClassNames.HEADER
    }

    private companion object {
        /** Ширина по спецификации; на узком экране её ужимает [EDGE_GAP_DP]. */
        const val WIDTH_DP = 360f

        /** Полоска исходного экрана, которая обязана остаться видимой. */
        const val EDGE_GAP_DP = 56f

        const val ITEM_HEIGHT_DP = 56f

        /** Отступ пилюли пункта от кромок панели. */
        const val ITEM_MARGIN_DP = 12f

        /** Отступ содержимого внутри пилюли. */
        const val ITEM_PADDING_DP = 16f

        const val ICON_DP = 24f
        const val ICON_GAP_DP = 12f
        /**
         * Заголовок раздела встаёт по иконкам пунктов, а не по кромке
         * панели: 12dp отступа списка плюс 16dp внутри пилюли. Иначе
         * подпись раздела висит левее того, что под ней перечислено.
         */
        const val SECTION_PADDING_DP = 28f

        /** Воздух над первой строкой списка и под последней. */
        const val LIST_PADDING_DP = 12f

        const val SCRIM_ALPHA = 0.32f

        val LABEL_STYLE = TextStyle.LABEL_LARGE
        val SECTION_STYLE = TextStyle.TITLE_SMALL
    }
}
