package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.graphics.RectF
import android.util.SparseArray
import android.util.SparseIntArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.theme.Role
import kotlin.math.abs

/**
 * Ленивая колонка: строки идут сверху вниз.
 *
 * Функция, а не отдельный класс: ось — это параметр одной реализации, и
 * заводить под каждую по наследнику значит разводить два имени над одним
 * телом. Compose называет их так же и по той же причине.
 */
fun LazyColumn(adapter: ListAdapter, spacingDp: Float = 0f): LazyList =
    LazyList(adapter, Orientation.VERTICAL, spacingDp)

/** Ленивый ряд: строки идут вдоль строки текста и зеркалятся в RTL. */
fun LazyRow(adapter: ListAdapter, spacingDp: Float = 0f): LazyList =
    LazyList(adapter, Orientation.HORIZONTAL, spacingDp)

/**
 * Страницы с перелистыванием.
 *
 * Тот же ленивый список, у которого строка ровно в окно, а отпущенный
 * жест доводится до ближайшей границы. Отсюда и виртуализация: живут
 * только видимая страница и соседние, а не все сразу — то, ради чего
 * `ViewPager2` в своё время переписали на `RecyclerView`.
 *
 * Бросок уводит ровно на одну страницу, а не на столько, на сколько
 * хватит инерции: один жест — один шаг.
 */
fun Pager(adapter: ListAdapter): LazyList =
    LazyList(adapter, Orientation.HORIZONTAL, spacingDp = 0f, paged = true)

/**
 * Поставщик строк для [LazyList].
 *
 * Узел строки создаётся один раз на тип и потом переиспользуется, поэтому
 * [createRow] обязан возвращать пустую заготовку, а всё, что зависит от
 * данных, ставиться в [bindRow]. Иначе строка приедет из пула с чужим
 * содержимым — ровно та ошибка, которой славятся списки на адаптерах.
 */
interface ListAdapter {

    val count: Int

    /** Строки одного типа взаимозаменяемы — по этому признаку и устроен пул. */
    fun rowType(index: Int): Int = 0

    fun createRow(type: Int): Node

    fun bindRow(row: Node, index: Int)

    /**
     * Устойчивый ключ элемента, не зависящий от его позиции.
     *
     * По умолчанию ключей нет ([NO_ID]) — список работает по индексам. Ключи
     * нужны, чтобы узнавать «тот же самый» элемент после перестановок: на них
     * опираются будущие анимации диффа и по ним же удобно находить строку,
     * которую тащат, если данные под ней поменялись извне.
     */
    fun itemId(index: Int): Long = NO_ID

    companion object {
        const val NO_ID = Long.MIN_VALUE
    }
}

/**
 * Список с настоящей виртуализацией.
 *
 * От [Scroll] отличается тем, что дерева детей у него нет: узлы
 * существуют только для строк, попавших в окно, плюс по одной с каждого
 * края про запас. Список из десяти тысяч строк живёт на полутора десятках
 * узлов — меряются, укладываются и рисуются только они.
 *
 * В TCUILite список держал по объекту на каждый элемент и мерил их все на
 * каждый `repaint()`, из-за чего экран с историей открывался тем дольше,
 * чем дольше им пользовались.
 *
 * Физика прокрутки вынесена в [ScrollEngine] и общая со [Scroll]: трение,
 * бросок, свечение у края, распознавание жеста. Раньше она была написана
 * здесь заново, и две копии делили три десятка одноимённых полей.
 * Разошлись они не в физике, а в том, что двигают: [Scroll] возит укладку
 * одного ребёнка, список — окно виртуализации. Ровно это различие и
 * осталось снаружи движка, в [onScrolled] и [contentAt].
 *
 * Полный размер содержимого — оценка: точную сумму можно узнать, только
 * измерив все строки, то есть отказавшись от виртуализации ради одного
 * числа. Поэтому неизмеренные строки считаются по среднему размеру
 * измеренных, а у краёв, где ошибка оценки видна глазом, она правится по
 * факту — см. [reconcileEdges].
 *
 * Ось задаёт [orientation], и дальше внутри её почти не видно: список
 * оперирует не «высотой» и «шириной», а размером вдоль главной оси и
 * поперёк неё. Куда смотрит главная ось, знает горстка помощников —
 * [mainSize], [measureRow], [placeRow], [mainTouch], [orientEdge]; окно,
 * пул, кэш размеров и физика про ориентацию не знают вовсе.
 *
 * @param spacingDp промежуток между строками. Ряду чипов он нужен, ленте —
 *   нет, поэтому по умолчанию его нет: строки идут вплотную.
 */
class LazyList(
    adapter: ListAdapter,
    private val orientation: Orientation = Orientation.VERTICAL,
    private val spacingDp: Float = 0f,
    private val paged: Boolean = false,
) : Node(), ScrollContent, NestedScrollHost {

    /**
     * Смена адаптера — это другие данные целиком: и кэш размеров, и узлы в
     * пуле от прежнего адаптера здесь только навредят.
     */
    var adapter: ListAdapter = adapter
        set(value) {
            if (field === value) return
            field = value
            recycleAll()
            pool.clear()
            notifyDataChanged()
        }

    /** Родитель, забирающий часть прокрутки себе, — например шапка. */
    override var nested: NestedScroll?
        get() = engine.nested
        set(value) {
            engine.nested = value
        }

    override val nestedScrollVertical: Boolean get() = !isHorizontal

    /** Текущее смещение — по нему шапка решает, подкрашиваться ли. */
    var onScroll: ((Int) -> Unit)? = null

    /** Контекст с последнего measure: окно достраивается и вне фазы измерения. */
    private var host: UiContext? = null

    private val isHorizontal: Boolean
        get() = orientation == Orientation.HORIZONTAL

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    // ---------------------------------------------------------------- окно

    /** Строки в окне. Их индексы идут подряд: `[firstIndex, firstIndex + size)`. */
    private val active = ArrayList<ActiveRow>()

    /** Освободившиеся держатели: заводятся один раз и ходят по кругу. */
    private val spare = ArrayList<ActiveRow>()

    /** Свободные узлы по типу строки. */
    private val pool = SparseArray<ArrayList<Node>>()

    private var firstIndex = 0

    /** Индекс, к которому просили встать раньше, чем стали известны размеры. */
    private var pendingIndex = NO_INDEX

    /** Начало первой строки окна в координатах содержимого — якорь укладки. */
    private var firstOffset = 0

    /** Сумма шагов строк окна: конец окна должен считаться за такт. */
    private var activeExtent = 0

    // -------------------------------------------------------------- размеры

    /**
     * Измеренные размеры строк вдоль главной оси, по индексу строки.
     * [SparseIntArray], а не HashMap: ключ и значение — int, и упаковывать
     * их в объекты на каждой строке незачем.
     */
    private val rowExtents = SparseIntArray()

    /**
     * Точный полный размер — когда конец содержимого уже побывал в окне.
     *
     * Запоминается насовсем, а не пересчитывается: размер содержимого не
     * меняется оттого, что окно уехало от конца. Без этого оценка и факт
     * сменяли друг друга при каждом проходе, `maxScroll` гулял, и смещение
     * переклампливалось — у края это и есть дёрганье.
     */
    private var exactExtent = UNKNOWN_EXTENT

    private var knownSum = 0
    private var knownCount = 0

    private val averageExtent: Int
        get() = if (knownCount == 0) 0 else knownSum / knownCount

    // ------------------------------------------------------------ прокрутка

    private var spacingPx = 0

    /** Поперечная спецификация строки: EXACTLY, размер задаёт список. */
    private var rowCrossSpec = 0

    /** Вдоль оси строка меряется свободно — её размер и есть искомое. */
    private val rowFreeSpec =
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    /** Поперечный размер, снятый со свободно измеренной строки, и его ключ. */
    private var probedCross = 0

    /** Поперечный размер, по которому меряны строки в окне. */
    private var measuredCross = -1
    private var probedScale = 0f

    /**
     * Трение, бросок, свечение у края и распознавание жеста — общие со
     * [Scroll]. Список добавляет к ним только окно виртуализации.
     */
    private val engine = ScrollEngine(orientation)

    /**
     * Смещение, окно и полный размер живут в движке, но читаются отсюда
     * на каждом шагу заполнения окна. Делегаты оставляют ту часть кода в
     * покое: она про виртуализацию, а не про то, кто владеет числом.
     */
    private var scrollOffset: Int
        get() = engine.offset
        set(value) {
            engine.offset = value
        }

    private var viewportExtent: Int
        get() = engine.viewport
        set(value) {
            engine.viewport = value
        }

    private var contentExtent: Int
        get() = engine.content
        set(value) {
            engine.content = value
        }

    private val maxScroll: Int get() = engine.maxScroll

    /** Конец последней строки окна в координатах содержимого. */
    private val contentEnd: Int get() = firstOffset + activeExtent

    // --------------------------------------------------------- перетаскивание

    /**
     * Перестановка строк перетаскиванием. Обработчик получает исходную и
     * целевую позиции и обязан переставить данные у себя; окно список обновит
     * сам. `null` — список не переставляется, и долгое нажатие ничего не даёт.
     */
    var onMove: ((from: Int, to: Int) -> Unit)? = null

    private val reorderable: Boolean get() = onMove != null

    /** Индекс перетаскиваемой строки; -1 — не тащат. */
    private var dragIndex = -1

    /** Позиция пальца вдоль оси и его отступ от начала схваченной строки. */
    private var dragMain = 0f
    private var dragGrab = 0f
    private var dragExtent = 0

    /** Прямоугольник поднятой строки — переиспользуем, не аллоцируем на кадр. */
    private val liftRect = RectF()

    /** Кандидат на захват, пока идёт отсчёт долгого нажатия. */
    private var pendingDragIndex = -1
    private var pendingDragMain = 0f
    private var pendingDownX = 0f
    private var pendingDownY = 0f

    private var touchSlopPx = 0
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val longPress = Runnable { host?.let { beginDrag(it) } }

    // ------------------------------------------------------------ главная ось

    /** Размер узла вдоль главной оси. */
    private fun mainSize(node: Node): Int =
        if (isHorizontal) node.measuredWidth else node.measuredHeight

    /** Собственный размер списка вдоль оси и поперёк неё. */
    private val mainExtent: Int get() = if (isHorizontal) width else height
    private val crossExtent: Int get() = if (isHorizontal) height else width

    /**
     * Строка меряется свободно вдоль оси — иначе её размер задавал бы
     * список, а он его как раз и выясняет, — и точно поперёк: строки разной
     * ширины в вертикальном списке читались бы как рваный край.
     */
    private fun measureRow(ui: UiContext, node: Node) {
        // В режиме страниц строка ровно в окно: свободный замер дал бы
        // страницы разной ширины, и притягивать было бы не к чему.
        val mainSpec = if (paged) {
            View.MeasureSpec.makeMeasureSpec(viewportExtent, View.MeasureSpec.EXACTLY)
        } else {
            rowFreeSpec
        }
        if (isHorizontal) {
            node.measure(ui, mainSpec, rowCrossSpec)
        } else {
            node.measure(ui, rowCrossSpec, mainSpec)
        }
    }

    /**
     * Шаг строки: её размер вдоль оси плюс промежуток до следующей.
     *
     * Нулевой шаг остановил бы заполнение окна: конец содержимого не
     * сдвинулся бы ни на пиксель, сколько строк туда ни добавляй.
     */
    private fun rowExtent(node: Node): Int = maxOf(1, mainSize(node)) + spacingPx

    /** Ставит строку в [extent] пикселей на [offset] от начала содержимого. */
    private fun placeRow(node: Node, offset: Int, extent: Int) {
        if (!isHorizontal) {
            node.layout(left, top + offset, right, top + offset + extent)
        } else if (rtl) {
            // В RTL содержимое начинается у правого края и уходит влево.
            node.layout(right - offset - extent, top, right - offset, bottom)
        } else {
            node.layout(left + offset, top, left + offset + extent, bottom)
        }
    }

    // --------------------------------------------------------------- данные

    /**
     * Данные сменились: кэш размеров больше не про эти строки, а узлы в окне
     * показывают то, чего уже нет.
     *
     * Полный сброс — размеры забыты. Но если строки себя именуют
     * ([ListAdapter.itemId]), место удерживается по стабильному ключу: ту же
     * строку, что была сверху окна, ищем в новых данных по её id и встаём на
     * неё. Так перезагрузка списка не отбрасывает пользователя в начало, если
     * элемент, на который он смотрел, никуда не делся. Ключей нет или строка
     * исчезла — встаём в начало, как раньше; на точное место вызывающий и
     * теперь может встать через [scrollToIndex].
     */
    fun notifyDataChanged() {
        val anchorId = if (active.isNotEmpty()) active[0].id else ListAdapter.NO_ID
        recycleAll()
        rowExtents.clear()
        knownSum = 0
        knownCount = 0
        probedCross = 0
        exactExtent = UNKNOWN_EXTENT
        val restored = if (anchorId != ListAdapter.NO_ID) indexOfId(anchorId) else -1
        firstIndex = maxOf(0, restored)
        firstOffset = 0
        scrollOffset = 0
        // Кэш пуст — истинного смещения восстановленной строки ещё нет.
        // Доверяем его первому измерению через [pendingIndex]: как только
        // строка померится, появится средний размер, и [fill] выставит по
        // нему согласованное смещение — тогда над строкой останется место,
        // и вверх можно будет листать. Иначе смещение осталось бы нулевым,
        // список счёл бы себя у начала, и вставки сбрасывали бы его туда же.
        // Для начала откладывать нечего — там смещение и так ноль.
        pendingIndex = if (restored > 0) restored else NO_INDEX
        updateContentExtent()
        engine.stopFling()
        host?.requestLayout()
        host?.invalidate()
    }

    /** Индекс строки со стабильным ключом [id], или -1. Обходом — только на полной смене данных. */
    private fun indexOfId(id: Long): Int {
        val count = adapter.count
        for (i in 0 until count) {
            if (adapter.itemId(i) == id) return i
        }
        return -1
    }

    /**
     * Строки в окне поменяли размер сами: у выбранного чипа появляется
     * галочка, и он становится шире невыбранного.
     *
     * Данные при этом те же самые, поэтому [notifyDataChanged] здесь был бы
     * лишним — он забывает кэш и уводит список в начало. Меряются заново
     * только строки окна, то есть полтора десятка узлов.
     */
    fun notifyRowsChanged() {
        val ui = host ?: return
        // Пробный поперечный размер тоже устарел: строка могла стать выше,
        // а горизонтальный список берёт свою высоту именно с него — иначе
        // новая высота обрежется и не восстановится уже никогда.
        probedCross = 0
        // Строки стали другого размера — прежний точный конец больше не про
        // это содержимое.
        exactExtent = UNKNOWN_EXTENT
        remeasureActive(ui)
        fill()
        layoutRows()
        ui.requestLayout()
        ui.invalidate()
    }

    /**
     * Точечные изменения списка — как `notifyItem*` у `RecyclerView`.
     *
     * В отличие от [notifyDataChanged], который забывает всё и встаёт в
     * начало, эти сохраняют место: якорь окна остаётся на том же элементе, и
     * видимое содержимое не прыгает. Точный конец сбрасывается — структура
     * сменилась; кэш размеров самозаживает по мере перемера окна, а вдали от
     * экрана оценка на один элемент и так неощутима.
     *
     * Анимаций въезда/выезда пока нет — только правильная и дешёвая правка
     * данных; плавность отдельным шагом.
     */

    /** Строка [index] изменилась, не сдвинув остальные. */
    fun notifyItemChanged(index: Int) {
        val ui = host ?: return
        val pos = index - firstIndex
        if (pos !in active.indices) return
        val row = active[pos]
        adapter.bindRow(row.node, index)
        measureRow(ui, row.node)
        val old = row.extent
        row.extent = rowExtent(row.node)
        if (row.extent != old) {
            activeExtent += row.extent - old
            recordExtent(index, row.extent)
            exactExtent = UNKNOWN_EXTENT
            // Высота строки поехала — окно могло у нижнего края недобрать или
            // перебрать строк; приводим его в порядок, как [notifyRowsChanged].
            fill()
        }
        layoutRows()
        ui.requestLayout()
        ui.invalidate()
    }

    /** Вставлен элемент [index]: то, что было ниже, сдвинулось вниз. */
    fun notifyItemInserted(index: Int) {
        val ui = host ?: return
        // Кэш высот двигаем вместе с элементами: он привязан к индексу, а
        // вставка сдвинула индексы ниже [index]. Без этого при переменной
        // высоте оценка смещения берёт чужие высоты и якорь уплывает.
        shiftExtents(index, +1)
        // Вставка выше якоря или в него сдвигает якорный элемент на строку
        // вниз — иначе видимое уехало бы.
        if (index <= firstIndex) firstIndex++
        structuralUpdate(ui)
    }

    /** Удалён элемент [index]: то, что было ниже, поднялось. */
    fun notifyItemRemoved(index: Int) {
        val ui = host ?: return
        dropExtent(index)
        shiftExtents(index + 1, -1)
        if (index < firstIndex) firstIndex--
        structuralUpdate(ui)
    }

    /** Элемент переехал с [from] на [to]. */
    fun notifyItemMoved(from: Int, to: Int) {
        val ui = host ?: return
        // Переезд — это изъять на [from] и вставить на [to]: содержимое
        // окна то же, сместился лишь диапазон между ними. Якорь правим той
        // же композицией, что удаление и вставку, — не гонимся за самим
        // элементом через весь список (иначе переезд строки с верхнего края
        // уволок бы за собой всю прокрутку).
        val extent = rowExtents.get(from, UNKNOWN_EXTENT)
        dropExtent(from)
        shiftExtents(from + 1, -1)
        shiftExtents(to, +1)
        // Высота переехавшей строки едет с ней — иначе на новом месте она
        // считалась бы средней, и при переменной высоте оценка бы дрогнула.
        if (extent != UNKNOWN_EXTENT) recordExtent(to, extent)
        var anchor = firstIndex
        if (from < anchor) anchor--
        if (to <= anchor) anchor++
        firstIndex = anchor
        structuralUpdate(ui)
    }

    /**
     * Перепривязать окно целиком на месте.
     *
     * После структурной правки строки окна привязаны к прежним индексам, а
     * показывать должны сдвинутые. Дешевле всего вернуть их в пул и собрать
     * окно заново от [firstIndex] — это полтора десятка узлов.
     *
     * Отдельно правится якорь. [firstIndex] к этому моменту уже указывает на
     * тот же элемент, что и до правки, но его абсолютное смещение сдвинулось
     * вместе с содержимым выше. Просто оставить [firstOffset] и [scrollOffset]
     * нельзя: индекс окна и его смещение разъедутся, и у краёв это ломается —
     * вставки у самого верха уходят выше нулевого смещения и становятся
     * недостижимы. Поэтому смещение якоря берём заново из оценки, сохраняя его
     * экранное положение, а у самого верха якорим на истинное начало, чтобы
     * добавленное и удалённое показывалось сверху, а не пряталось над окном.
     */
    private fun structuralUpdate(ui: UiContext) {
        exactExtent = UNKNOWN_EXTENT
        val screenOffset = firstOffset - scrollOffset
        val wasAtTop = scrollOffset <= 0
        recycleAll()
        trimExtentCache()
        updateContentExtent()
        firstIndex = firstIndex.coerceIn(0, maxOf(0, adapter.count - 1))
        if (wasAtTop) {
            firstIndex = 0
            firstOffset = 0
            scrollOffset = 0
        } else {
            firstOffset = estimateOffset(firstIndex)
            scrollOffset = (firstOffset - screenOffset).coerceIn(0, maxScroll)
            // Уехали к самому верху — там якорь только истинное начало.
            if (scrollOffset == 0) {
                firstIndex = 0
                firstOffset = 0
            }
        }
        fill()
        layoutRows()
        ui.requestLayout()
        ui.invalidate()
    }

    /** Перемерить строки окна на месте, не сбрасывая ни окно, ни пул. */
    private fun remeasureActive(ui: UiContext) {
        activeExtent = 0
        for (i in active.indices) {
            val row = active[i]
            measureRow(ui, row.node)
            row.extent = rowExtent(row.node)
            recordExtent(firstIndex + i, row.extent)
            activeExtent += row.extent
        }
    }

    /** Ставит строку [index] к началу списка. */
    fun scrollToIndex(index: Int) {
        val count = adapter.count
        if (count == 0) return
        engine.stopFling()
        val target = index.coerceIn(0, count - 1)
        if (knownCount == 0) {
            // Оценивать смещение пока нечем: ни одна строка не измерена, а
            // поставить её к началу с нулевым смещением значило бы объявить
            // её первой в списке — до предыдущих было бы не добраться.
            // Досидим до первого measure, там размер и появится.
            pendingIndex = target
            host?.requestLayout()
            host?.invalidate()
            return
        }
        // Прыжок через тысячи строк: идти к ним по одной значило бы
        // измерить их все, поэтому окно собирается заново от оценки.
        recycleAll()
        firstIndex = target
        firstOffset = estimateOffset(firstIndex)
        scrollOffset = firstOffset
        fill()
        layoutRows()
        host?.invalidate()
    }

    // ------------------------------------------------------ measure / layout

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        engine.attach(ui)
        rtl = ui.isRtl
        engine.rtl = rtl
        spacingPx = ui.dp(spacingDp).toInt()

        val cross = resolveCross(ui, if (isHorizontal) heightSpec else widthSpec)
        rowCrossSpec = View.MeasureSpec.makeMeasureSpec(cross, View.MeasureSpec.EXACTLY)
        // Поперечный размер сменился — поворот экрана, раскладка планшета,
        // другой размер шрифта. Все запомненные размеры строк меряны по
        // старой ширине: и кэш, и строки в окне надо считать заново, иначе
        // видимые останутся с прежней высотой, пока не уедут в пул.
        if (measuredCross != cross) {
            measuredCross = cross
            rowExtents.clear()
            knownSum = 0
            knownCount = 0
            exactExtent = UNKNOWN_EXTENT
            remeasureActive(ui)
        }

        val mainSpec = if (isHorizontal) widthSpec else heightSpec
        val limit = View.MeasureSpec.getSize(mainSpec)
        val main = when (View.MeasureSpec.getMode(mainSpec)) {
            View.MeasureSpec.EXACTLY -> {
                viewportExtent = limit
                fill()
                limit
            }

            View.MeasureSpec.AT_MOST -> {
                // Заполняем по верхней границе: если содержимое окажется
                // короче, лишних строк не появится — их просто нет.
                viewportExtent = limit
                fill()
                minOf(limit, contentExtent)
            }

            else -> {
                // UNSPECIFIED: окна нет вовсе, и размер списка — это размер
                // всего содержимого. Меряем одну строку, чтобы было чем
                // оценить остальные. Виртуализации в таком режиме не будет:
                // родитель попросит уложить содержимое целиком. Списку нужны
                // границы, их даёт Column.addFilling.
                measureFirstRow()
                // По измеренной строке пересчитываем полный размер: в этой
                // ветке fill() не зовётся, и без пересчёта contentExtent остался
                // бы нулевым, а список схлопнулся бы в ноль. Так и рушится
                // LazyColumn на пробном UNSPECIFIED-замере содержимого BottomSheet.
                updateContentExtent()
                contentExtent
            }
        }
        if (isHorizontal) setMeasured(main, cross) else setMeasured(cross, main)
    }

    /**
     * Поперечный размер, который получат строки.
     *
     * По вертикали это ширина, и она задана снаружи в любом режиме
     * спецификации: список занимает всё, что дали. Своей «естественной»
     * ширины у него нет — это ширина самой широкой строки, а узнать её
     * можно, только измерив все десять тысяч.
     *
     * По горизонтали поперёк идёт высота, и в режимах AT_MOST и UNSPECIFIED
     * снаружи её не задали: ряд чипов стоит в колонке, а та меряет детей по
     * содержимому. Тогда высоту называет сама строка, измеренная свободно.
     */
    private fun resolveCross(ui: UiContext, spec: Int): Int {
        val size = View.MeasureSpec.getSize(spec)
        val mode = View.MeasureSpec.getMode(spec)
        if (!isHorizontal || mode == View.MeasureSpec.EXACTLY) return size
        val natural = probeCross(ui)
        return if (mode == View.MeasureSpec.AT_MOST) minOf(size, natural) else natural
    }

    /**
     * Свободно измеренная строка — единственный источник поперечного размера.
     *
     * Результат держим до смены данных или масштаба шрифта: иначе привязка
     * строки шла бы на каждый проход разметки, а она может попросить ещё
     * один такой проход.
     */
    private fun probeCross(ui: UiContext): Int {
        if (probedCross > 0 && probedScale == ui.textScale) return probedCross
        if (adapter.count == 0) return 0
        val type = adapter.rowType(0)
        val node = takeNode(type)
        adapter.bindRow(node, 0)
        node.measure(ui, rowFreeSpec, rowFreeSpec)
        probedCross = node.measuredHeight
        probedScale = ui.textScale
        giveNode(type, node)
        return probedCross
    }


    /** Одна измеренная строка — минимум, при котором средний размер осмыслен. */
    private fun measureFirstRow() {
        val ui = host ?: return
        if (knownCount > 0 || adapter.count == 0) return
        recycle(obtainRow(ui, 0))
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        viewportExtent = mainExtent
        engine.snapExtent = if (paged) mainExtent else 0
        engine.crossExtent = crossExtent
        engine.crossOrigin = (if (isHorizontal) top else left).toFloat()
        engine.setEdgeSize(width, height)
        fill()
        layoutRows()
    }

    private fun layoutRows() {
        var offset = firstOffset - scrollOffset
        for (i in active.indices) {
            val row = active[i]
            placeRow(row.node, offset, row.extent - spacingPx)
            offset += row.extent
        }
        onScroll?.invoke(scrollOffset)
    }

    // ----------------------------------------------------------- окно строк

    /**
     * Приводит окно в соответствие с [scrollOffset]: лишние строки — в пул,
     * недостающие — из пула.
     *
     * Порядок важен: сначала убираем, потом добавляем. Освободившийся узел
     * тут же уходит на противоположный край, и за всю прокрутку списка
     * [ListAdapter.createRow] зовётся ровно столько раз, сколько строк
     * помещается на экран.
     */
    private fun fill() {
        val ui = host ?: return
        val count = adapter.count
        if (count == 0 || viewportExtent <= 0) {
            recycleAll()
            if (count == 0) {
                contentExtent = 0
                scrollOffset = 0
            }
            return
        }

        if (pendingIndex != NO_INDEX) {
            recycleAll()
            firstIndex = pendingIndex.coerceIn(0, count - 1)
            firstOffset = 0
            scrollOffset = 0
        }
        if (firstIndex >= count) {
            // Данных стало меньше, чем было на прошлом кадре.
            recycleAll()
            firstIndex = count - 1
            firstOffset = estimateOffset(firstIndex)
            scrollOffset = firstOffset
        }
        if (isAnchorLost()) {
            recycleAll()
            seedAnchor(count)
        }
        if (active.isEmpty()) {
            firstIndex = firstIndex.coerceIn(0, count - 1)
            active.add(obtainRow(ui, firstIndex))
            activeExtent = active[0].extent
        }
        if (pendingIndex != NO_INDEX) {
            // Одна строка измерена — появился и средний размер, по которому
            // считается место всего, что до неё.
            firstOffset = estimateOffset(firstIndex)
            scrollOffset = firstOffset
            pendingIndex = NO_INDEX
        }

        var pass = 0
        do {
            trimHidden()
            expandWindow(ui, count)
            pass++
        } while (reconcileEdges(count) && pass < RECONCILE_PASSES)
    }

    /**
     * Окно уехало от уложенных строк дальше, чем на экран.
     *
     * Обычная прокрутка так не делает: за кадр окно смещается на пиксели, и
     * якорь идёт за ним. Но после правки оценки или смены данных
     * [scrollOffset] может прыгнуть, и добираться до него строка за строкой
     * значило бы измерить их все.
     */
    private fun isAnchorLost(): Boolean {
        if (active.isEmpty()) return false
        return contentEnd < scrollOffset - viewportExtent ||
            firstOffset > scrollOffset + viewportExtent * 2
    }

    /** Грубая посадка якоря по оценке: точное место стоило бы обхода всех строк. */
    private fun seedAnchor(count: Int) {
        val average = averageExtent
        firstIndex = if (average > 0) (scrollOffset / average).coerceIn(0, count - 1) else 0
        firstOffset = firstIndex * average
    }

    private fun trimHidden() {
        val windowStart = scrollOffset
        val windowEnd = scrollOffset + viewportExtent

        // С начала: первая строка лишняя, когда следующая за ней уже целиком
        // за краем окна, — запасной хватает одной.
        while (active.size > 1 &&
            firstOffset + active[0].extent + active[1].extent <= windowStart
        ) {
            val row = active.removeAt(0)
            firstIndex++
            firstOffset += row.extent
            activeExtent -= row.extent
            recycle(row)
        }

        // С конца — то же самое с другой стороны.
        while (active.size > 1 &&
            contentEnd - active[active.size - 1].extent -
            active[active.size - 2].extent >= windowEnd
        ) {
            val row = active.removeAt(active.size - 1)
            activeExtent -= row.extent
            recycle(row)
        }
    }

    private fun expandWindow(ui: UiContext, count: Int) {
        val windowStart = scrollOffset
        val windowEnd = scrollOffset + viewportExtent

        while (firstIndex > 0 && firstOffset > windowStart) prependRow(ui)
        // Одна запасная в начале: рывок назад не должен показывать пустоту до
        // следующего кадра. Условие проверяет, что первая строка ещё видна,
        // то есть заготовленной перед ней пока нет.
        if (firstIndex > 0 && firstOffset + active[0].extent > windowStart) prependRow(ui)

        while (firstIndex + active.size < count && contentEnd < windowEnd) {
            appendRow(ui)
        }
        if (firstIndex + active.size < count &&
            contentEnd - active[active.size - 1].extent < windowEnd
        ) {
            appendRow(ui)
        }
    }

    private fun prependRow(ui: UiContext) {
        val row = obtainRow(ui, firstIndex - 1)
        active.add(0, row)
        firstIndex--
        firstOffset -= row.extent
        activeExtent += row.extent
    }

    private fun appendRow(ui: UiContext) {
        val row = obtainRow(ui, firstIndex + active.size)
        active.add(row)
        activeExtent += row.extent
    }

    private fun obtainRow(ui: UiContext, index: Int): ActiveRow {
        val type = adapter.rowType(index)
        val node = takeNode(type)
        adapter.bindRow(node, index)
        measureRow(ui, node)

        val row = if (spare.isEmpty()) ActiveRow() else spare.removeAt(spare.size - 1)
        row.type = type
        row.id = adapter.itemId(index)
        row.node = node
        row.extent = rowExtent(node)
        recordExtent(index, row.extent)
        return row
    }

    private fun takeNode(type: Int): Node {
        val bucket = pool.get(type)
        return if (bucket == null || bucket.isEmpty()) {
            adapter.createRow(type)
        } else {
            bucket.removeAt(bucket.size - 1)
        }
    }

    private fun giveNode(type: Int, node: Node) {
        // Узел больше не про эту строку: гасим всё, что на нём доигрывает.
        node.onRecycled()
        val bucket = pool.get(type)
            ?: ArrayList<Node>().also { pool.put(type, it) }
        bucket.add(node)
    }

    private fun recycle(row: ActiveRow) {
        giveNode(row.type, row.node)
        spare.add(row)
    }

    private fun recycleAll() {
        for (i in active.indices) recycle(active[i])
        active.clear()
        activeExtent = 0
    }

    // -------------------------------------------------------------- размеры

    private fun recordExtent(index: Int, value: Int) {
        val previous = rowExtents.get(index, UNKNOWN_EXTENT)
        if (previous == value) return
        if (previous == UNKNOWN_EXTENT) knownCount++ else knownSum -= previous
        knownSum += value
        rowExtents.put(index, value)
        // Полный размер отсюда не трогаем. Его владелец — [reconcileEdges]:
        // он сначала берёт оценку, а потом, если конец содержимого попал в
        // окно, заменяет её точным значением. Пересчёт из замера строки
        // возвращал бы оценку обратно посреди того же прохода, и `maxScroll`
        // прыгал бы от кадра к кадру — у края это видно как дёрганье.
    }

    /**
     * Полный размер — сумма измеренных строк плюс средняя на каждую
     * неизмеренную.
     *
     * Пока измерена одна строка, средний размер равен её собственному: этого
     * достаточно, чтобы прокрутка заработала с первого кадра, а дальше оценка
     * уточняется сама собой по мере того, как строки проходят через окно.
     */
    private fun updateContentExtent() {
        // Точное известно — оценке здесь делать нечего.
        if (exactExtent != UNKNOWN_EXTENT) {
            contentExtent = exactExtent
            return
        }
        val unknown = maxOf(0, adapter.count - knownCount)
        contentExtent = knownSum + averageExtent * unknown
    }

    /**
     * Выбрасывает из кэша размеры строк, которых после правки уже нет.
     *
     * После удаления в [rowExtents] остаются ключи за пределами [ListAdapter.count],
     * и [knownCount] превышает счётчик; тогда `unknown` в [updateContentExtent]
     * зануляется, а размер удалённой строки продолжает копиться в [knownSum] —
     * полный размер завышается, и можно проскроллить в пустоту. Ключи
     * отсортированы, лишние лежат в хвосте — снимаем их оттуда.
     */
    private fun trimExtentCache() {
        val count = adapter.count
        var i = rowExtents.size() - 1
        while (i >= 0 && rowExtents.keyAt(i) >= count) {
            knownSum -= rowExtents.valueAt(i)
            knownCount--
            rowExtents.removeAt(i)
            i--
        }
    }

    /**
     * Убрать из кэша высоту строки [index], поправив суммы.
     *
     * Часть удаления и переезда: сам ключ уходит, соседей двигает [shiftExtents].
     */
    private fun dropExtent(index: Int) {
        val i = rowExtents.indexOfKey(index)
        if (i < 0) return
        knownSum -= rowExtents.valueAt(i)
        knownCount--
        rowExtents.removeAt(i)
    }

    /**
     * Сдвинуть ключи кэша высот от [fromKey] и выше на [delta].
     *
     * Кэш привязан к индексу строки, а вставка и удаление сдвигают индексы —
     * без сдвига высоты остаются на прежних номерах и достаются чужим строкам.
     * При одинаковой высоте это незаметно, при переменной — оценка смещения
     * берёт чужие числа, и якорь после правки уплывает.
     *
     * [knownSum]/[knownCount] не трогаем: числа те же, меняются только их
     * ключи. Пары снимаем во временные массивы и кладём заново — на месте
     * править [SparseIntArray], у которого ключи одновременно и удаляются, и
     * добавляются, значило бы путаться в его внутренних индексах.
     */
    private fun shiftExtents(fromKey: Int, delta: Int) {
        val size = rowExtents.size()
        var start = 0
        while (start < size && rowExtents.keyAt(start) < fromKey) start++
        val count = size - start
        if (count == 0) return
        val keys = IntArray(count)
        val values = IntArray(count)
        for (j in 0 until count) {
            keys[j] = rowExtents.keyAt(start + j)
            values[j] = rowExtents.valueAt(start + j)
        }
        for (j in count - 1 downTo 0) rowExtents.removeAt(start + j)
        for (j in 0 until count) {
            val key = keys[j] + delta
            // Сдвиг вниз у самого начала мог бы увести ключ в минус — такой
            // строки уже нет, её высоту просто забываем (сумму поправляем).
            if (key >= 0) {
                rowExtents.put(key, values[j])
            } else {
                knownSum -= values[j]
                knownCount--
            }
        }
    }

    /**
     * Оценка смещения строки [index] от начала содержимого.
     *
     * Обход измеренных размеров — не O(1), и чем дольше листали, тем их
     * больше. На кадр такое считать нельзя, но зовётся оно только при
     * прыжке ([scrollToIndex]), то есть по действию пользователя.
     */
    private fun estimateOffset(index: Int): Int {
        var offset = 0
        var known = 0
        val size = rowExtents.size()
        for (i in 0 until size) {
            // Ключи SparseIntArray отсортированы — дальше только большие.
            if (rowExtents.keyAt(i) >= index) break
            offset += rowExtents.valueAt(i)
            known++
        }
        return offset + averageExtent * (index - known)
    }

    /**
     * Правит накопленную ошибку оценки там, где точный ответ известен.
     *
     * Пока список не пройден целиком, его размер — догадка, и у краёв она
     * видна глазом: то не даёт доскроллить до последней строки, то оставляет
     * за ней пустоту. Но у нулевой строки начало заведомо нулевое, а когда в
     * окне лежит последняя — конец содержимого известен точно, и оценке там
     * делать нечего.
     *
     * @return true, если пришлось двигать прокрутку: окно надо досыпать.
     */
    private fun reconcileEdges(count: Int): Boolean {
        updateContentExtent()
        var moved = false

        if (firstIndex == 0 && firstOffset != 0) {
            // Якорь и прокрутку двигаем на одну величину — картинка не дёрнется.
            scrollOffset -= firstOffset
            firstOffset = 0
            moved = true
        }
        if (firstIndex + active.size == count) {
            // Шаг строки включает промежуток до следующей, но следующей за
            // последней нет: без вычета под ней остаётся полоса пустоты
            // ровно в один `spacingPx`, и прокрутка уезжает за её край.
            exactExtent = maxOf(0, contentEnd - spacingPx)
            contentExtent = exactExtent
        }

        val overshoot = scrollOffset - maxScroll
        if (overshoot > 0) {
            scrollOffset -= overshoot
            moved = true
        }
        if (scrollOffset < 0) {
            scrollOffset = 0
            moved = true
        }
        return moved
    }

    // ---------------------------------------------------------------- кадр

    override fun draw(canvas: Canvas, ui: UiContext) {
        engine.advanceFling(ui, this)
        if (dragIndex >= 0) advanceDrag(ui)

        engine.drawContent(canvas, ui, left, top, right, bottom, drawWindow)
        // Поверх всего и вне слоя растяжения: тащат её пальцем, а не пружиной.
        if (dragIndex >= 0) drawLifted(canvas, ui)
    }

    /**
     * Отрисовка строк окна, вынесенная в поле.
     *
     * Лямбдой на месте она захватывала бы `ui` каждый кадр — то есть
     * аллокацию на горячем пути; здесь она берёт контекст из [host] и живёт
     * одним экземпляром. Обход по индексам, а не for-each: итератор списка —
     * тоже объект.
     */
    private val drawWindow: (Canvas) -> Unit = { target ->
        val ui = host
        if (ui != null) {
            for (i in active.indices) {
                // Поднятую строку рисуем отдельно, поверх и со смещением, —
                // здесь пропускаем, иначе она задвоится в своём слоте.
                if (dragIndex >= 0 && firstIndex + i == dragIndex) continue
                active[i].node.draw(target, ui)
            }
        }
    }

    // -------------------------------------------------------------- касания

    /**
     * Прокрутка своя, поэтому перетаскивание над списком он забирает себе —
     * иначе вложенный в [Scroll] список был бы мёртв. Если прокручивать
     * нечего, слово за строкой: в ней может быть ползунок.
     *
     * Вопрос задаётся без оси, а спрашивают всегда те, кто тянет по
     * вертикали, — [Scroll] и вертикальный список. Поэтому
     * горизонтальный список жест не отбирает: он убил бы этим чужую
     * вертикальную прокрутку, а свою не потеряет — пока чужой slop не
     * набран, касания идут к нему, и начать движение вбок он успевает
     * первым.
     */
    override fun wantsDragGesture(x: Float, y: Float): Boolean {
        if (!isHorizontal && maxScroll > 0) return true
        return rowAt(x, y)?.wantsDragGesture(x, y) ?: false
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (reorderable) {
            if (touchSlopPx == 0) touchSlopPx = ViewConfiguration.get(ui.context).scaledTouchSlop
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> scheduleLongPress(ui, event)

                MotionEvent.ACTION_MOVE -> {
                    if (dragIndex >= 0) {
                        dragMove(ui, event)
                        return true
                    }
                    // Палец пошёл до захвата — это прокрутка, отсчёт снимаем.
                    if (pendingDragIndex >= 0 &&
                        (abs(event.x - pendingDownX) > touchSlopPx ||
                            abs(event.y - pendingDownY) > touchSlopPx)
                    ) {
                        cancelLongPress(ui)
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress(ui)
                    if (dragIndex >= 0) {
                        endDrag(ui)
                        return true
                    }
                }
            }
        }
        return engine.onTouch(event, ui, this)
    }

    override fun onDetached() {
        engine.release()
        super.onDetached()
    }

    // ------------------------------------------------------- перетаскивание

    private fun mainAxis(event: MotionEvent): Float = if (isHorizontal) event.x else event.y

    private fun rowMainStart(node: Node): Int = if (isHorizontal) node.left else node.top

    private fun rowMainCenter(node: Node): Float = rowMainStart(node) + mainSize(node) / 2f

    /** Индекс строки под точкой в координатах адаптера, или -1. */
    private fun indexAt(x: Float, y: Float): Int {
        if (!contains(x, y)) return -1
        for (i in active.indices) {
            if (active[i].node.contains(x, y)) return firstIndex + i
        }
        return -1
    }

    private fun scheduleLongPress(ui: UiContext, event: MotionEvent) {
        val idx = indexAt(event.x, event.y)
        if (idx < 0) return
        pendingDragIndex = idx
        pendingDragMain = mainAxis(event)
        pendingDownX = event.x
        pendingDownY = event.y
        ui.postDelayed(longPressTimeout, longPress)
    }

    private fun cancelLongPress(ui: UiContext) {
        if (pendingDragIndex < 0) return
        ui.removeCallback(longPress)
        pendingDragIndex = -1
    }

    /**
     * Долгое нажатие сработало — поднимаем строку.
     *
     * Жест движка при этом прерываем: он на нажатии готовился либо
     * прокручивать, либо показать нажатие строки, а теперь строку тащат.
     */
    private fun beginDrag(ui: UiContext) {
        val idx = pendingDragIndex
        pendingDragIndex = -1
        val pos = idx - firstIndex
        if (idx < 0 || pos !in active.indices) return
        val node = active[pos].node
        dragIndex = idx
        dragExtent = mainSize(node)
        dragGrab = pendingDragMain - rowMainStart(node)
        dragMain = pendingDragMain
        val cancel = MotionEvent.obtain(
            0L, 0L, MotionEvent.ACTION_CANCEL, pendingDownX, pendingDownY, 0,
        )
        engine.onTouch(cancel, ui, this)
        cancel.recycle()
        ui.gestureOwner = this
        ui.invalidate()
    }

    private fun dragMove(ui: UiContext, event: MotionEvent) {
        dragMain = mainAxis(event)
        maybeSwap()
        // Палец у края — заводим самопрокрутку; дальше её крутит кадр.
        ui.requestFrame()
        ui.invalidate()
    }

    /**
     * Перетаскиваемая строка перевалила середину соседа — меняемся местами.
     *
     * Знак [dir] учитывает направление укладки: в RTL-горизонтали бОльшие
     * индексы лежат левее, и «дальше по списку» — это меньший экранный x.
     */
    private fun maybeSwap() {
        val pos = dragIndex - firstIndex
        if (pos !in active.indices) return
        val dir = if (isHorizontal && rtl) -1f else 1f
        val center = (dragMain - dragGrab) + dragExtent / 2f
        if (pos + 1 < active.size && dragIndex + 1 < adapter.count &&
            dir * (center - rowMainCenter(active[pos + 1].node)) > 0f
        ) {
            swap(dragIndex, dragIndex + 1)
        } else if (pos - 1 >= 0 && dragIndex - 1 >= 0 &&
            dir * (center - rowMainCenter(active[pos - 1].node)) < 0f
        ) {
            swap(dragIndex, dragIndex - 1)
        }
    }

    private fun swap(from: Int, to: Int) {
        onMove?.invoke(from, to)
        notifyItemMoved(from, to)
        dragIndex = to
        val pos = to - firstIndex
        if (pos in active.indices) dragExtent = mainSize(active[pos].node)
    }

    /**
     * Самопрокрутка, пока палец держат у кромки списка со стороны начала или
     * конца. Кромки — в абсолютных координатах, как и палец; какая из них
     * «начало», зависит от направления укладки: в RTL-горизонтали индекс 0
     * лежит у правого края.
     */
    private fun advanceDrag(ui: UiContext) {
        val zone = dragExtent
        val step = maxOf(ui.dp(3f), dragExtent / 8f).toInt()
        val lowEdge = if (isHorizontal) left else top
        val highEdge = if (isHorizontal) right else bottom
        val lowIsStart = !(isHorizontal && rtl)
        val toward = when {
            dragMain < lowEdge + zone -> if (lowIsStart) -step else step
            dragMain > highEdge - zone -> if (lowIsStart) step else -step
            else -> 0
        }
        val moved = when {
            toward < 0 && scrollOffset > 0 -> toward
            toward > 0 && scrollOffset < maxScroll -> toward
            else -> 0
        }
        if (moved == 0) return
        scrollOffset = (scrollOffset + moved).coerceIn(0, maxScroll)
        onScrolled()
        maybeSwap()
        ui.requestFrame()
    }

    private fun endDrag(ui: UiContext) {
        dragIndex = -1
        dragExtent = 0
        if (ui.gestureOwner === this) ui.gestureOwner = null
        ui.invalidate()
    }

    /** Поднятая строка: тень и фон, чтобы она оторвалась от плоского списка. */
    private fun drawLifted(canvas: Canvas, ui: UiContext) {
        val pos = dragIndex - firstIndex
        if (pos !in active.indices) return
        val node = active[pos].node
        val translation = (dragMain - dragGrab) - rowMainStart(node)
        val save = canvas.save()
        if (isHorizontal) canvas.translate(translation, 0f) else canvas.translate(0f, translation)
        liftRect.set(
            node.left.toFloat(), node.top.toFloat(),
            node.right.toFloat(), node.bottom.toFloat(),
        )
        // Строки прямоугольные — угол нулевой; тень уровня 3 отрывает её.
        Elevation.draw(
            canvas = canvas,
            bounds = liftRect,
            cornerPx = 0f,
            level = Elevation.LEVEL_3,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRect(liftRect, ui.fillRole(Role.SURFACE_CONTAINER_HIGH))
        node.draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    // ------------------------------------------------- содержимое для движка

    /** Под пальцем оказывается строка окна — она и получает нажатие. */
    override fun contentAt(x: Float, y: Float): Node? = rowAt(x, y)

    /**
     * Окно двигается прямо в кадре: ждать следующего прохода укладки
     * нельзя, иначе на месте выехавших строк был бы пустой прямоугольник.
     * Своё поддерево мы для этого не портим — о перекладке не просим.
     */
    override fun onScrolled() {
        fill()
        layoutRows()
    }




    private fun rowAt(x: Float, y: Float): Node? {
        // Границы списка проверяем сами: запасные строки лежат за краем окна,
        // и попасть по ним пальцем нельзя.
        if (!contains(x, y)) return null
        for (i in active.indices) {
            val node = active[i].node
            if (node.contains(x, y)) return node
        }
        return null
    }

    // ----------------------------------------------------------- доступность

    /**
     * Обход только по строкам в окне.
     *
     * Отсюда строится виртуальное дерево доступности, и десять тысяч узлов в
     * нём означали бы, что TalkBack предлагает перейти к элементам, которых
     * не существует. Дерево пересобирается после каждой укладки, поэтому по
     * мере прокрутки в него попадают новые строки.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        for (i in active.indices) action(active[i].node)
    }

    // ------------------------------------------------------------ внутреннее

    /**
     * Строка, лежащая в окне.
     *
     * Тип держим рядом с узлом, а не спрашиваем у адаптера: к моменту
     * возврата в пул адаптер может отвечать уже про другие данные, а узел
     * обязан вернуться ровно туда, откуда пришёл.
     */
    private class ActiveRow {
        var type = 0

        /**
         * Стабильный ключ строки ([ListAdapter.itemId]) на момент привязки.
         * По нему [notifyDataChanged] находит ту же строку в новых данных и
         * удерживает место. [ListAdapter.NO_ID] — адаптер ключей не даёт.
         */
        var id = ListAdapter.NO_ID

        /** Шаг вдоль оси: размер самой строки плюс промежуток до следующей. */
        var extent = 0
        lateinit var node: Node
    }

    private companion object {
        const val UNKNOWN_EXTENT = -1
        const val NO_INDEX = -1

        /** Правка краёв двигает прокрутку; после второго прохода двигать уже нечего. */
        const val RECONCILE_PASSES = 2
    }
}
