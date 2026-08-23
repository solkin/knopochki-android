package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.EdgeEffect
import android.widget.OverScroller
import kotlin.math.abs

/**
 * Содержимое, которое двигает [ScrollEngine].
 *
 * Всё, чем прокручиваемые узлы отличаются друг от друга, собрано в этих
 * двух методах. [Scroll] возит одного ребёнка и всегда отдаёт его же;
 * [LazyList] возит окно виртуализации и каждый раз ищет строку под
 * пальцем. Остальное — трение, бросок, свечение у края, распознавание
 * жеста — у них общее до последней строки.
 */
interface ScrollContent {

    /** Узел под точкой, которому уходит нажатие. null — там ничего нет. */
    fun contentAt(x: Float, y: Float): Node?

    /** Смещение изменилось: пора переложить содержимое. */
    fun onScrolled()
}

/**
 * Родитель, забирающий часть прокрутки себе.
 *
 * То, ради чего в Android заводят `CoordinatorLayout`: шапка сворачивается
 * раньше, чем поедет содержимое, и разворачивается только после того, как
 * содержимое вернулось в начало. Порядок здесь и есть весь смысл — без
 * него шапка либо не успевает свернуться, либо разворачивается посреди
 * ленты.
 */
interface NestedScroll {

    /**
     * Забрать часть сдвига до содержимого. Возвращает потраченное.
     *
     * Положительный [delta] — содержимое уезжает вверх (или к началу
     * строки): в этот момент шапка и сворачивается.
     */
    fun onNestedPreScroll(delta: Int): Int

    /** Остаток, который содержимое не смогло использовать. Возвращает взятое. */
    fun onNestedPostScroll(delta: Int): Int

    /**
     * Палец отпущен (или жест отменён).
     *
     * Сворачивающейся шапке это безразлично — она замирает там, где её
     * оставили. А вот жест «потянуть и отпустить» без этого не собрать:
     * решение, сработать или отыграть назад, принимается именно в момент
     * отпускания.
     */
    fun onNestedScrollReleased() = Unit
}

/**
 * Прокручиваемый узел, к которому родитель подключается как [NestedScroll].
 *
 * Нужен нижнему листу: тот ищет в своём содержимом вертикальный скроллер и
 * подключается к нему, чтобы жест вниз сперва домотал содержимое до верха и
 * лишь затем потянул лист. И [Scroll], и [LazyList] уже возят прокрутку через
 * [ScrollEngine] — интерфейс только даёт до неё дотянуться, не разбираясь,
 * который из них перед нами.
 */
interface NestedScrollHost {

    var nested: NestedScroll?

    /** Ось совпадает с вертикальным жестом? Горизонтальные листу не годятся. */
    val nestedScrollVertical: Boolean
}

/**
 * Физика прокрутки: трение, бросок, край, распознавание жеста.
 *
 * Заведён потому, что до него это было написано дважды — в [Scroll] и в
 * [LazyList], — и обе копии делили тридцать одноимённых полей и пять
 * одноимённых методов. Любая правка требовала внести её в оба места, а
 * забытая половина проявлялась не сразу: расхождение видно только руками
 * на устройстве.
 *
 * Трение и край — штатные [OverScroller] и [EdgeEffect], а не свой
 * интегратор. Это не лень: у платформы конкретные коэффициенты и своя
 * реакция на границу (с Android 12 — растягивание содержимого), и любое
 * самодельное приближение читается как чужое ровно на первом же броске.
 *
 * Ось задаёт [orientation] и дальше почти не видна: движок оперирует
 * смещением вдоль главной оси, а куда она смотрит, знают [mainTouch],
 * [mainVelocity] и [orientEdge]. В RTL горизонтальная ось разворачивается
 * вместе с направлением письма.
 */
class ScrollEngine(private val orientation: Orientation) {

    private var scroller: OverScroller? = null
    private var velocity: VelocityTracker? = null

    /** Свечение у начала содержимого и у его конца, а не «верх» и «низ». */
    private var edgeStart: EdgeEffect? = null
    private var edgeEnd: EdgeEffect? = null

    private var touchSlop = 0
    private var minFlingVelocity = 0
    private var maxFlingVelocity = 0

    private var dragging = false

    /**
     * Жест начался во время инерции. Такое касание в нативе только
     * останавливает прокрутку: палец, поймавший летящий список, не должен
     * заодно нажать строку, которая под него подвернулась.
     */
    private var swallowGesture = false

    /** Жест начался на узле, который сам его тянет (например, ползунок). */
    private var childOwnsGesture = false

    private var lastTouch = 0f
    private var downTouch = 0f
    private var downCross = 0f

    /**
     * Недобранная доля пикселя с прошлого события.
     *
     * Сдвиг уходит в смещение целым числом, а событий на медленном
     * перетаскивании приходит много и каждое даёт меньше пикселя. Без
     * накопления остатка палец едет, а содержимое стоит.
     */
    private var dragRemainder = 0f

    /** Узел, которому отдано текущее нажатие. */
    private var target: Node? = null

    /** Удар о край на текущем броске уже отдан краевому эффекту. */
    private var absorbed = false

    /**
     * Свой слой под содержимое — чтобы платформенное растяжение досталось
     * прокрутке, а не всему экрану. Заводится при первой надобности.
     */
    private var renderNode: RenderNode? = null

    /**
     * Где траектория была на прошлом кадре.
     *
     * Отдельно от [offset] потому, что они расходятся: то, что забрал
     * родитель, смещения не меняет. Считать ход как `currY - offset`
     * значило бы предлагать содержимому взятое родителем ещё раз — и
     * лента, дождавшись, пока шапка свернётся, прыгала бы рывком.
     */
    private var flingFrom = 0

    private val horizontal: Boolean get() = orientation == Orientation.HORIZONTAL

    /** Направление вёрстки. Ставит узел на измерении. */
    var rtl = false

    /** Размер окна вдоль оси. Ставит узел. */
    var viewport = 0

    /** Полный размер содержимого вдоль оси. Ставит узел. */
    var content = 0

    /** Поперечный размер: нужен только свечению, чтобы знать свою ширину. */
    var crossExtent = 0

    /** Начало узла поперёк оси — от него отсчитывается точка вспышки. */
    var crossOrigin = 0f

    /**
     * Текущее смещение вдоль оси.
     *
     * Открыто на запись: узлу нужно уметь встать к нужному месту сам —
     * например, списку по [LazyList.scrollToIndex] или после смены данных.
     * Движок его двигает во время жеста и броска.
     */
    var offset = 0

    /**
     * Шаг притягивания: 0 — свободная прокрутка.
     *
     * Отличает страницы от ленты. Отпущенная лента доезжает по инерции
     * куда придётся, а страница обязана встать ровно — на полстранице
     * пальцу неясно, какая из двух сейчас открыта.
     */
    var snapExtent = 0

    /**
     * Родитель, которому предлагается прокрутка до и после содержимого.
     *
     * Работает и на жесте, и на инерции: свернуть шапку броском — обычное
     * движение, и шапка, которая на бросок не отзывается, читается как
     * приклеенная.
     */
    var nested: NestedScroll? = null

    val maxScroll: Int get() = maxOf(0, content - viewport)

    val isFlinging: Boolean get() = scroller?.isFinished == false

    fun attach(ui: UiContext) {
        if (scroller != null) return
        val configuration = ViewConfiguration.get(ui.context)
        touchSlop = configuration.scaledTouchSlop
        minFlingVelocity = configuration.scaledMinimumFlingVelocity
        maxFlingVelocity = configuration.scaledMaximumFlingVelocity
        scroller = OverScroller(ui.context)
        edgeStart = EdgeEffect(ui.context)
        edgeEnd = EdgeEffect(ui.context)
    }

    fun setEdgeSize(width: Int, height: Int) {
        // Свечение растекается вдоль кромки, а кромка у горизонтальной оси
        // вертикальная: ширину и высоту ему надо подавать развёрнутыми.
        val along = if (horizontal) height else width
        val depth = if (horizontal) width else height
        edgeStart?.setSize(along, depth)
        edgeEnd?.setSize(along, depth)
    }

    fun clampOffset() {
        offset = offset.coerceIn(0, maxScroll)
    }

    fun stopFling() {
        scroller?.forceFinished(true)
    }

    /** Подвинуть инерцию на кадр. Возвращает true, если смещение изменилось. */
    fun advanceFling(ui: UiContext, content: ScrollContent) {
        val scroller = scroller ?: return
        if (!scroller.computeScrollOffset()) return
        val previous = offset
        // Траектория своя у скроллера, а сколько из неё достанется
        // содержимому — решает родитель, как и на жесте.
        //
        // Ход берётся от ЗАЖАТОЙ позиции, а не от сырой. Броску разрешено
        // выйти за край — иначе краю не достаётся импульса, — но там он
        // разворачивается и пружинит обратно. От сырой траектории это
        // приращение выходит отрицательным, и содержимое отматывается
        // назад: список, долетевший до конца, уезжает от него сам собой.
        // За краем зажатая позиция стоит на месте, и приращение нулевое.
        val target = scroller.currY.coerceIn(0, maxScroll)
        val wanted = target - flingFrom
        flingFrom = target
        val rest = wanted - (nested?.onNestedPreScroll(wanted) ?: 0)
        offset = (offset + rest).coerceIn(0, maxScroll)
        val taken = offset - previous
        nested?.onNestedPostScroll(rest - taken)
        if (offset != previous) content.onScrolled()

        // Долетели до края на скорости — отдаём импульс краевому эффекту.
        // Ровно один раз за бросок: [absorbed] держит признак, иначе каждый
        // следующий кадр у прижатого к краю смещения бил бы заново.
        if (!absorbed && !scroller.isFinished) {
            val speed = scroller.currVelocity.toInt()
            if (offset == 0 && wanted < 0 && abs(speed) > minFlingVelocity) {
                edgeStart?.onAbsorb(speed)
                absorbed = true
            } else if (offset == maxScroll && wanted > 0 && abs(speed) > minFlingVelocity) {
                edgeEnd?.onAbsorb(speed)
                absorbed = true
            }
        }
        ui.requestFrame()
    }

    /**
     * Нарисовать прокручиваемое содержимое вместе с краевым эффектом.
     *
     * С Android 12 краевой эффект — не свечение, а растяжение, и применяет
     * он его к `RenderNode` того холста, в который его рисуют. Холст у
     * движка один на всё приложение: отдай ему наш — и растянется весь
     * экран разом, вместе с нижней панелью и всем, что прокрутке не
     * принадлежит.
     *
     * Поэтому содержимое пишется в собственный [RenderNode] прокрутки, и
     * платформа растягивает ровно его — как и задумано. Подбирать величину
     * растяжения руками при этом не приходится: она остаётся платформенной.
     *
     * До Android 12 эффект рисует свечение обычными командами холста — там
     * достаточно отсечения.
     */
    fun drawContent(
        canvas: Canvas,
        ui: UiContext,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        content: (Canvas) -> Unit,
    ) {
        val start = edgeStart
        val end = edgeEnd
        val pulling = start?.isFinished == false || end?.isFinished == false

        // Слой заводится ТОЛЬКО на время перетяга: без растяжения он лишний.
        val node = if (pulling && STRETCHES && canvas.isHardwareAccelerated) {
            obtainNode()
        } else {
            releaseNode()
            null
        }

        if (node == null) {
            val save = canvas.save()
            canvas.clipRect(left, top, right, bottom)
            content(canvas)
            canvas.restoreToCount(save)
            if (!STRETCHES && start != null && end != null) {
                drawEdge(canvas, ui, start, left, top, right, bottom, atStart = true)
                drawEdge(canvas, ui, end, left, top, right, bottom, atStart = false)
            }
            return
        }

        node.setPosition(left, top, right, bottom)
        val recording = node.beginRecording()
        try {
            // Внутри узла координаты свои, от его левого верхнего угла.
            recording.translate(-left.toFloat(), -top.toFloat())
            content(recording)
            if (start != null && end != null) {
                drawEdge(recording, ui, start, left, top, right, bottom, atStart = true)
                drawEdge(recording, ui, end, left, top, right, bottom, atStart = false)
            }
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
        ui.requestFrame()
    }

    /**
     * Чистый слой на кадр перетяга.
     *
     * Растяжение — не обычное свойство слоя, которое переприсваивается: оно
     * **накапливается**. `EdgeEffect.draw` подмешивает своё значение к
     * тому, что на слое уже лежит, поэтому за секунду удержания на краю
     * набегает шесть десятков сложений, и содержимое разносит тем сильнее,
     * чем дольше держат. Платформа обходит это, сбрасывая растяжение перед
     * каждой записью, — `View.updateDisplayListIfDirty` зовёт
     * `RenderNode.clearStretch` с извинительным комментарием «hacky hack».
     *
     * Нам этот метод закрыт, поэтому чистым слоем становится новый: узел
     * дешевле рефлексии к скрытому API и не зависит от того, доживёт ли тот
     * до следующей версии Android. Живёт узел только пока тянут — жест
     * короткий, и объект на кадр здесь дешевле постоянного слоя.
     */
    private fun obtainNode(): RenderNode {
        releaseNode()
        return RenderNode("knopochki-scroll").also { renderNode = it }
    }

    private fun releaseNode() {
        val node = renderNode ?: return
        node.discardDisplayList()
        renderNode = null
    }

    fun onTouch(event: MotionEvent, ui: UiContext, content: ScrollContent): Boolean {
        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swallowGesture = isFlinging
                stopFling()
                dragging = false
                dragRemainder = 0f
                absorbed = false
                // Новый жест — новый спор за него.
                ui.gestureOwner = null
                downTouch = mainTouch(event)
                lastTouch = downTouch
                downCross = crossTouch(event)
                target = content.contentAt(event.x, event.y)
                childOwnsGesture = target?.wantsDragGesture(event.x, event.y) ?: false
                // Нажатие отдаём содержимому, чтобы кнопка успела показать
                // ripple, даже если жест окажется прокруткой. Но не тогда,
                // когда этим касанием поймали летящий список.
                if (!swallowGesture) target?.onTouch(event, ui)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val touch = mainTouch(event)
                // Своя ось, свой slop, и только пока жест ничей: горизонталь
                // внутри вертикали иначе отбиралась бы на первом же косом
                // движении пальца, а прямых движений у руки не бывает.
                if (!childOwnsGesture && !dragging && ui.gestureOwner == null &&
                    abs(touch - downTouch) > touchSlop && axisWins(event)
                ) {
                    dragging = true
                    ui.gestureOwner = this
                    // Отсчёт ведём от текущей точки, иначе содержимое
                    // дёрнется на всю величину slop в первый же кадр.
                    lastTouch = touch
                    // Жест оказался прокруткой — снимаем нажатие. Тем более
                    // что строка при прокрутке уедет в пул и достанется
                    // совсем другому индексу.
                    cancelTarget(event, ui)
                }
                if (dragging) {
                    drag(lastTouch - touch, event, ui, content)
                    lastTouch = touch
                } else if (!swallowGesture) {
                    target?.onTouch(event, ui)
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // Ушёл один из пальцев: оставшийся станет другим по счёту, и
                // отсчёт надо перевести на него. Иначе следующий MOVE даст
                // разом всё расстояние между пальцами, и лента прыгнет.
                lastTouch = mainTouch(event)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    tracker.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    val speed = -mainVelocity(tracker).toInt()
                    if (snapExtent > 0) {
                        settle(speed)
                    } else if (abs(speed) > minFlingVelocity && maxScroll > 0) {
                        flingFrom = offset
                        absorbed = false
                        // Без запаса за краем: с ним OverScroller перелетает
                        // границу и пружинит обратно, каждый отскок заново
                        // бьёт по краевому эффекту, и выходит серия рывков.
                        // Удар о край мы замечаем сами — см. [advanceFling].
                        scroller?.fling(0, offset, 0, speed, 0, 0, 0, maxScroll)
                    }
                    releaseEdges()
                } else if (!swallowGesture) {
                    target?.onTouch(event, ui)
                }
                endGesture()
                if (ui.gestureOwner === this) ui.gestureOwner = null
                ui.requestFrame()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!dragging && !swallowGesture) target?.onTouch(event, ui)
                // Отмена жеста — не повод замереть между страницами.
                // Пейджер, у которого жест отняли, обязан доехать до
                // ближайшей, как `ViewPager` при ACTION_CANCEL.
                if (dragging && snapExtent > 0) settle(0)
                releaseEdges()
                endGesture()
                if (ui.gestureOwner === this) ui.gestureOwner = null
                ui.requestFrame()
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------ внутреннее

    /**
     * Довести до ближайшей границы страницы.
     *
     * Бросок уводит ровно на одну страницу, а не на столько, на сколько
     * хватит инерции: так ведёт себя `ViewPager2`, и это то, чего ждёт
     * рука — один жест, один шаг. Без броска притягиваем к той странице,
     * которой сейчас занято больше половины окна.
     */
    private fun settle(speed: Int) {
        val page = offset / snapExtent
        val rest = offset - page * snapExtent
        val target = when {
            speed > minFlingVelocity -> page + 1
            speed < -minFlingVelocity -> if (rest > 0) page else page - 1
            rest * 2 >= snapExtent -> page + 1
            else -> page
        }
        val destination = (target * snapExtent).coerceIn(0, maxScroll)
        if (destination == offset) return
        flingFrom = offset
        scroller?.startScroll(0, offset, 0, destination - offset, SNAP_MS)
    }

    private fun drag(delta: Float, event: MotionEvent, ui: UiContext, content: ScrollContent) {
        val exact = delta + dragRemainder
        val whole = exact.toInt()
        dragRemainder = exact - whole
        // Сначала предлагаем родителю: шапка обязана свернуться раньше, чем
        // тронется лента, иначе она сворачивается «вдогонку».
        val wanted = whole - (nested?.onNestedPreScroll(whole) ?: 0)
        val previous = offset
        offset = (offset + wanted).coerceIn(0, maxScroll)
        val consumed = offset - previous
        // Остаток отдаём родителю обратно: так шапка разворачивается только
        // после того, как содержимое упёрлось в начало.
        val overscroll = wanted - consumed - (nested?.onNestedPostScroll(wanted - consumed) ?: 0)
        if (overscroll != 0 && viewport > 0) {
            val pull = overscroll.toFloat() / viewport
            // Доля от своего края, а не от начала экрана: координаты
            // приходят в системе корня, и два списка бок о бок дали бы у
            // правого долю больше единицы — вспышка всегда прижималась бы
            // к краю вместо места под пальцем.
            val displacement =
                ((crossTouch(event) - crossOrigin) / maxOf(1, crossExtent)).coerceIn(0f, 1f)
            if (overscroll < 0) {
                edgeStart?.onPull(-pull, displacement)
            } else {
                edgeEnd?.onPull(pull, 1f - displacement)
            }
        }
        if (offset != previous) content.onScrolled()
        ui.invalidate()
    }

    private fun endGesture() {
        nested?.onNestedScrollReleased()
        target = null
        swallowGesture = false
        dragging = false
        velocity?.recycle()
        velocity = null
    }

    /**
     * View ушла из окна посреди жеста — вернуть трекер в пул. Завершающего
     * ACTION_UP/CANCEL, а с ним и обычной уборки в [endGesture], уже не будет.
     */
    fun release() {
        velocity?.recycle()
        velocity = null
    }

    private fun releaseEdges() {
        edgeStart?.onRelease()
        edgeEnd?.onRelease()
    }

    private fun cancelTarget(event: MotionEvent, ui: UiContext) {
        val node = target ?: return
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        node.onTouch(cancel, ui)
        cancel.recycle()
    }

    private fun mainTouch(event: MotionEvent): Float = when {
        !horizontal -> event.y
        rtl -> -event.x
        else -> event.x
    }

    private fun mainVelocity(tracker: VelocityTracker): Float = when {
        !horizontal -> tracker.yVelocity
        rtl -> -tracker.xVelocity
        else -> tracker.xVelocity
    }

    private fun crossTouch(event: MotionEvent): Float =
        if (horizontal) event.y else event.x

    /**
     * Пускать ли жест на свою ось при косом движении.
     *
     * Пейджер перенимает поведение `ViewPager`: горизонталь берётся себе,
     * только если она вдвое обошла вертикаль (`xDiff·0.5 > yDiff`, то есть
     * в пределах ~26° от горизонтали). Палец редко идёт ровно вбок, и без
     * этого запаса лёгкий уклон вниз тут же отдавал бы ход родителю, а лист
     * замирал бы посреди страницы. За порогом уклона верх берёт вертикаль —
     * ровно как в оригинале, где `ViewPager` уступает прокрутке.
     *
     * Прочая прокрутка (обычные списки, `Scroll`) остаётся без перекоса:
     * так же поступает и платформенный `HorizontalScrollView` — у него
     * захват по чистому `xDiff > touchSlop`.
     */
    private fun axisWins(event: MotionEvent): Boolean {
        if (snapExtent <= 0) return true
        val mainDiff = abs(mainTouch(event) - downTouch)
        val crossDiff = abs(crossTouch(event) - downCross)
        return mainDiff * 0.5f > crossDiff
    }

    private companion object {
        /** Доводка страницы: столько же, сколько платформа отводит переходу. */
        const val SNAP_MS = 300

        /**
         * С Android 12 краевой эффект растягивает, а не светится. До неё он
         * рисует свечение обычными командами холста — то отсекается нашим
         * прямоугольником и никуда не расползается.
         */
        val STRETCHES = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    }

    private fun drawEdge(
        canvas: Canvas,
        ui: UiContext,
        edge: EdgeEffect,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        atStart: Boolean,
    ) {
        if (edge.isFinished) return
        val save = canvas.save()
        orientEdge(canvas, left, top, right, bottom, atStart)
        if (edge.draw(canvas)) ui.requestFrame()
        canvas.restoreToCount(save)
    }

    private fun orientEdge(
        canvas: Canvas,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        atStart: Boolean,
    ) {
        if (!horizontal) {
            if (atStart) {
                canvas.translate(left.toFloat(), top.toFloat())
            } else {
                // Нижнее свечение — то же самое, развёрнутое на 180°.
                canvas.translate(right.toFloat(), bottom.toFloat())
                canvas.rotate(180f)
            }
            return
        }
        // По горизонтали содержимое в RTL начинается у правого края, поэтому
        // начало и конец меняются сторонами вместе с направлением вёрстки.
        if (atStart != rtl) {
            // Левый край: кромка идёт снизу вверх, свечение уходит вправо.
            canvas.translate(left.toFloat(), bottom.toFloat())
            canvas.rotate(-90f)
        } else {
            // Правый край: кромка идёт сверху вниз, свечение уходит влево.
            canvas.translate(right.toFloat(), top.toFloat())
            canvas.rotate(90f)
        }
    }
}
