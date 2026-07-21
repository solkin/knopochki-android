package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.NestedScroll
import com.tomclaw.knopochki.core.NestedScrollHost
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role

/**
 * Модальный нижний лист M3.
 *
 * Занимает всю выданную площадь: затемнение обязано накрыть экран целиком,
 * а сам лист — прижаться к нижней кромке. Значит, площадь ему должен
 * кто-то выдать — корень `KnopochkiView`, `Box` или `Column.addFilling`.
 *
 * Скруглены только верхние углы, поэтому форма собирается через [Path]:
 * `drawRoundRect` умеет либо все четыре, либо ни одного.
 *
 * Тянуть можно за любое место листа, а не только за «ручку»: жест вниз
 * по содержимому — первое, что пробует рука, и лист, который на него не
 * реагирует, ощущается заклинившим. Содержимое при этом нажатие получает
 * и, если жест окажется перетаскиванием, отменяется — та же схема, что в
 * `Scroll`.
 *
 * Если внутри есть вертикальный скроллер ([Scroll], [LazyColumn]), лист
 * подключается к нему вложенной прокруткой: жест вниз сперва домотает
 * содержимое до его верха и лишь затем потянет лист вниз, а жест вверх
 * сперва вернёт приспущенный лист и лишь потом продолжит листать. На
 * инерции лист не дёргается — долетевшее до верха содержимое светит
 * краем, как в оригинале. За «ручку» же лист тянется всегда напрямую,
 * что бы под ней ни было прокручено.
 */
class BottomSheet(
    private val content: Node,
    var onDismiss: (() -> Unit)? = null,
    private val paddingHorizontalDp: Float = 0f,
) : Node(), NestedScroll {

    private val scrim = RectF()
    private val sheet = RectF()
    private val handle = RectF()
    private val shape = Path()
    private val corners = FloatArray(8)

    private var host: UiContext? = null

    private var animStart = 0L
    private var animFrom = 0f

    private var sheetHeightPx = 0
    private var handleAreaPx = 0
    private var cornerPx = 0f
    private var paddingPx = 0

    /**
     * Горизонтальный отступ содержимого, по умолчанию нулевой.
     *
     * Ноль здесь неспроста: строки списка в нижнем листе идут во всю
     * ширину — у них свои отступы, и внешние к ним прибавляются, из-за
     * чего подписи повисают в стороне от края, а нажимаемая область не
     * доходит до него вовсе. Кому отступ нужен, тот просит его явно.
     */
    private var paddingHorizontalPx = 0

    private var touchSlop = 0
    private var minFlingVelocity = 0
    private var velocity: VelocityTracker? = null

    /**
     * Вертикальный скроллер внутри содержимого, если он там есть (всегда
     * [NestedScrollHost]). Лист подключается к нему как [NestedScroll] и
     * принимает от него остаток хода. Ищется один раз — дерево содержимого
     * у листа постоянно.
     */
    private var scroller: Node? = null
    private var scrollerResolved = false

    private val finishDismiss = Runnable { host?.invalidate() }

    /** Палец на листе. */
    private var pointerDown = false

    /**
     * Текущий жест водит лист напрямую, а не через содержимое.
     *
     * Так за «ручку» и по нескролящемуся содержимому: вложенной прокрутки
     * там нет, и лист водит себя сам. По прокручиваемому содержимому ход
     * отдаётся его движку, а лист лишь принимает остаток колбэками.
     */
    private var directDrag = false

    /** Порог перетаскивания пройден (только на прямом пути). */
    private var dragging = false
    private var downY = 0f

    /** Насколько лист утянут вниз от раскрытого положения, в пикселях. */
    private var dragOffset = 0f

    var visible: Boolean = false
        private set

    fun show() {
        if (visible) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        animFrom = progressAt(now)
        animStart = now
        visible = true
        dragOffset = 0f
        host?.requestLayout()
        host?.invalidate()
    }

    fun dismiss() {
        if (!visible) return
        val now = AnimationUtils.currentAnimationTimeMillis()
        animFrom = progressAt(now)
        animStart = now
        visible = false
        host?.invalidate()
        onDismiss?.invoke()
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val width = View.MeasureSpec.getSize(widthSpec)
        val height = View.MeasureSpec.getSize(heightSpec)
        if (!isOnScreen) {
            setMeasured(width, 0)
            return
        }
        if (touchSlop == 0) {
            val configuration = ViewConfiguration.get(ui.context)
            touchSlop = configuration.scaledTouchSlop
            minFlingVelocity = configuration.scaledMinimumFlingVelocity
        }

        handleAreaPx = ui.dp(HANDLE_AREA_DP).toInt()
        cornerPx = ui.dp(CORNER_DP)
        paddingPx = ui.dp(PADDING_DP).toInt()
        paddingHorizontalPx = ui.dp(paddingHorizontalDp).toInt()

        val contentWidthSpec = View.MeasureSpec.makeMeasureSpec(
            maxOf(0, width - paddingHorizontalPx * 2),
            View.MeasureSpec.EXACTLY,
        )
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        content.measure(ui, contentWidthSpec, free)
        if (!scrollerResolved) {
            scroller = findScroller(content)
            (scroller as? NestedScrollHost)?.nested = this
            scrollerResolved = true
        }
        // Выше девяти десятых экрана лист не поднимается: под ним должно
        // остаться видно, что он именно лист, а не новый экран.
        val chrome = handleAreaPx + paddingPx + ui.insetBottom
        val cap = (height * MAX_HEIGHT_FRACTION).toInt()
        if (chrome + content.measuredHeight > cap) {
            // Содержимое выше потолка: домеряем его ровно на оставшуюся высоту.
            // Вложенный скроллер получает при этом ограниченное окно и начинает
            // прокручиваться, а не обрезаться (вес отдаёт ему остаток колонки);
            // невесомому содержимому это просто задаёт высоту.
            val avail = maxOf(0, cap - chrome)
            content.measure(
                ui,
                contentWidthSpec,
                View.MeasureSpec.makeMeasureSpec(avail, View.MeasureSpec.EXACTLY),
            )
            sheetHeightPx = cap
        } else {
            sheetHeightPx = chrome + content.measuredHeight
        }
        setMeasured(width, height)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        scrim.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        if (!isOnScreen) return

        val sheetTop = b - sheetHeightPx
        sheet.set(l.toFloat(), sheetTop.toFloat(), r.toFloat(), b.toFloat())

        val handleWidth = (host?.dp(HANDLE_WIDTH_DP) ?: 0f)
        val handleHeight = (host?.dp(HANDLE_HEIGHT_DP) ?: 0f)
        val handleTop = sheetTop + (handleAreaPx - handleHeight) / 2f
        handle.set(
            (l + r) / 2f - handleWidth / 2f,
            handleTop,
            (l + r) / 2f + handleWidth / 2f,
            handleTop + handleHeight,
        )

        content.layout(
            l + paddingHorizontalPx,
            sheetTop + handleAreaPx,
            r - paddingHorizontalPx,
            sheetTop + handleAreaPx + content.measuredHeight,
        )
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (!visible && progress <= 0f) {
            if (measuredHeight > 0) {
                ui.requestLayout()
                ui.postDelayed(CLEANUP_FRAME_MS, finishDismiss)
            }
            return
        }
        // Пока лист под пальцем (dragOffset держится), кадры даёт сам жест;
        // периодические нужны только доводке после отпускания.
        if (dragOffset == 0f && now - animStart < Motion.DURATION_MEDIUM_2) ui.requestFrame()

        canvas.drawRect(
            scrim,
            ui.fill(ColorMath.withAlpha(ui[Role.SCRIM], SCRIM_ALPHA * progress)),
        )

        val shift = sheetHeightPx * (1f - progress)
        val save = canvas.save()
        canvas.translate(0f, shift)

        Elevation.draw(
            canvas = canvas,
            bounds = sheet,
            cornerPx = cornerPx,
            level = Elevation.LEVEL_1,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )

        // Скруглены только верхние углы — снизу лист упирается в кромку экрана.
        corners[0] = cornerPx; corners[1] = cornerPx
        corners[2] = cornerPx; corners[3] = cornerPx
        corners[4] = 0f; corners[5] = 0f
        corners[6] = 0f; corners[7] = 0f
        shape.reset()
        shape.addRoundRect(sheet, corners, Path.Direction.CW)
        canvas.drawPath(shape, ui.fillRole(Role.SURFACE_CONTAINER_LOW))

        val handleCorner = handle.height() / 2f
        canvas.drawRoundRect(
            handle, handleCorner, handleCorner,
            ui.fill(ColorMath.withAlpha(ui[Role.ON_SURFACE_VARIANT], HANDLE_ALPHA)),
        )

        content.draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!isOnScreen) return false
        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!sheet.contains(event.x, event.y)) {
                    dismiss()
                    return true
                }
                pointerDown = true
                dragging = false
                downY = event.y
                // По прокручиваемому содержимому ход идёт через его движок и
                // возвращается листу колбэками; всюду ещё (ручка, отступы,
                // нескролящееся содержимое) лист водит себя сам.
                directDrag = scroller?.contains(event.x, event.y) != true
                content.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pointerDown) return true
                if (directDrag) {
                    if (!dragging && event.y - downY > touchSlop) {
                        dragging = true
                        cancelContentTouch(event, ui)
                    }
                    if (dragging) {
                        dragOffset = (event.y - downY).coerceAtLeast(0f)
                        ui.invalidate()
                    } else if (scroller == null) {
                        // Нескролящееся содержимое: ход до порога отдаём ему —
                        // вдруг там ползунок, который водят вбок. Со своей
                        // прокруткой так нельзя: жест за ручку прокрутил бы её.
                        content.onTouch(event, ui)
                    }
                } else {
                    // Движок содержимого сам распознаёт жест и растит dragOffset
                    // через onNestedPostScroll, домотав до своего верха.
                    content.onTouch(event, ui)
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!pointerDown) return true
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (directDrag) {
                    if (dragging) settleSheet(tracker, cancelled) else content.onTouch(event, ui)
                } else {
                    content.onTouch(event, ui)
                    if (dragOffset > 0f) settleSheet(tracker, cancelled)
                }
                pointerDown = false
                dragging = false
                releaseTracker()
                return true
            }
        }
        return false
    }

    /**
     * Отпустили лист — закрыться или доехать обратно раскрытым.
     *
     * Бросок вниз или уход больше чем на половину закрывает; иначе лист
     * возвращается. Отмену жеста (перехват предком) броском не считаем.
     */
    private fun settleSheet(tracker: VelocityTracker, cancelled: Boolean) {
        tracker.computeCurrentVelocity(1000)
        val flungDown = tracker.yVelocity > minFlingVelocity
        val pastHalf = dragOffset > sheetHeightPx / 2f
        val now = AnimationUtils.currentAnimationTimeMillis()
        animFrom = progressAt(now)
        animStart = now
        dragOffset = 0f
        if (!cancelled && (flungDown || pastHalf)) {
            visible = false
            onDismiss?.invoke()
        }
        host?.invalidate()
    }

    /** Первый вертикальный скроллер в содержимом — обходом вширь. */
    private fun findScroller(root: Node): Node? {
        val queue = ArrayDeque<Node>()
        queue.addLast(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node is NestedScrollHost && node.nestedScrollVertical) return node
            node.forEachChild { queue.addLast(it) }
        }
        return null
    }

    // --------------------------------------------------- вложенная прокрутка

    override fun onNestedPreScroll(delta: Int): Int {
        // delta>0 — палец ведёт содержимое к концу (вверх по экрану). Пока
        // лист приспущен, сперва возвращаем его на место и лишь потом крутим.
        if (!pointerDown || delta <= 0 || dragOffset <= 0f) return 0
        val take = minOf(delta.toFloat(), dragOffset)
        dragOffset -= take
        host?.invalidate()
        return take.toInt()
    }

    override fun onNestedPostScroll(delta: Int): Int {
        // delta<0 — палец тянет вниз, а содержимое уже у верха: тянем лист.
        // Только под пальцем: на инерции (палец отпущен) лист не дёргается —
        // долетевшее до верха содержимое светит краем.
        if (!pointerDown || delta >= 0) return 0
        dragOffset += -delta
        host?.invalidate()
        return delta
    }

    private fun cancelContentTouch(event: MotionEvent, ui: UiContext) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        content.onTouch(cancel, ui)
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

    override fun forEachChild(action: (Node) -> Unit) {
        if (isOnScreen) action(content)
    }

    /** Пока лист на экране, подложку читать нельзя. */
    override val isAccessibilityModal: Boolean get() = isOnScreen

    override val accessibilityLabel: CharSequence?
        get() = if (isOnScreen) Strings.current.bottomSheet else null

    // ------------------------------------------------------------ внутреннее

    private val isOnScreen: Boolean
        get() = visible ||
            progressAt(AnimationUtils.currentAnimationTimeMillis()) > 0f

    /** Доля выезда: 0 — лист под кромкой, 1 — раскрыт. */
    private fun progressAt(now: Long): Float {
        // Приспущен рукой — прогресс задаёт само смещение, каким бы путём
        // (прямым или вложенным) оно ни набралось.
        if (dragOffset > 0f && sheetHeightPx > 0) {
            return (1f - dragOffset / sheetHeightPx).coerceIn(0f, 1f)
        }
        val target = if (visible) 1f else 0f
        if (animStart == 0L) return target
        val fraction =
            ((now - animStart).toFloat() / Motion.DURATION_MEDIUM_2).coerceIn(0f, 1f)
        val curve =
            if (visible) Motion.emphasizedDecelerate else Motion.emphasizedAccelerate
        return animFrom + (target - animFrom) * curve.getInterpolation(fraction)
    }

    private companion object {
        const val CORNER_DP = 28f
        const val PADDING_DP = 16f
        const val HANDLE_AREA_DP = 22f
        const val HANDLE_WIDTH_DP = 32f
        const val HANDLE_HEIGHT_DP = 4f
        const val HANDLE_ALPHA = 0.4f
        const val SCRIM_ALPHA = 0.32f
        const val MAX_HEIGHT_FRACTION = 0.9f
        const val CLEANUP_FRAME_MS = 16L
    }
}
