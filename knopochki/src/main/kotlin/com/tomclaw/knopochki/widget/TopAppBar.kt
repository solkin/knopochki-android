package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.NestedScroll
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.Strings
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role

/**
 * Размер шапки M3.
 *
 * Высоты сняты с ресурсов Material: `m3_comp_app_bar_small_container_height`
 * 64dp, средняя 112dp, `m3_comp_app_bar_large_container_height` 152dp.
 * Заголовок — titleLarge, headlineSmall и headlineMedium соответственно.
 *
 * Сворачивается только средняя и большая: у маленькой развёрнутая высота
 * совпадает со свёрнутой, и сворачиваться ей некуда — по спецификации она
 * при прокрутке только подкрашивается.
 */
enum class TopAppBarSize(val expandedDp: Float, val expandedStyle: TextStyle) {
    SMALL(64f, TextStyle.TITLE_LARGE),
    MEDIUM(112f, TextStyle.HEADLINE_SMALL),
    LARGE(152f, TextStyle.HEADLINE_MEDIUM),
}

/**
 * Верхняя шапка M3.
 *
 * Размер задаёт [TopAppBarSize]; по умолчанию маленькая, 64dp. Средняя и
 * большая сворачиваются при прокрутке — для этого шапку надо отдать
 * содержимому как [com.tomclaw.knopochki.core.NestedScroll]:
 * `list.nested = bar`. Заголовок при сворачивании не затухает, а едет:
 * кегль и положение интерполируются непрерывно.
 *
 * Подкраска при прокрутке — не украшение. Пока содержимое ещё не уехало
 * под шапку, ей положено сливаться с фоном; как только уехало — она
 * обязана от него отделиться, иначе текст ползёт по тексту. Решает это
 * шапка сама: снаружи ничего выставлять не нужно.
 *
 * Хранится не цвет, а доля перехода между двумя ролями, и смешиваются
 * они на каждом кадре. Так подкраска переживает морфинг палитры, идущий
 * одновременно с ней: запомненный ARGB на середине смены скина был бы
 * из уже несуществующей темы.
 */
class TopAppBar(
    title: CharSequence,
    private val size: TopAppBarSize = TopAppBarSize.SMALL,
    scrolled: Boolean = false,
    navigationIcon: Glyph? = null,
    navigationLabel: CharSequence = Strings.current.navigation,
    onNavigationClick: (() -> Unit)? = null,
) : Node(), NestedScroll {

    private val titleNode = Text(title, TextStyle.TITLE_LARGE, Role.ON_SURFACE)

    /**
     * Ведущая кнопка шапки: «назад» или гамбургер боковой панели.
     *
     * Без неё шапка не может быть точкой входа в навигацию — а в M3 это
     * её основная роль, помимо заголовка.
     */
    private val navigation: IconButton? = navigationIcon?.let { icon ->
        IconButton(icon, IconButtonStyle.STANDARD) { onNavigationClick?.invoke() }
            .also { it.accessibilityLabel = navigationLabel }
    }
    /**
     * Кнопки действий в хвосте строки.
     *
     * Порядок логический: первая добавленная стоит ближе к заголовку, а
     * последняя — у самого края. Именно к последней принято привязывать
     * выпадающее меню, поэтому она отдельно доступна снаружи.
     */
    private val actions = ArrayList<IconButton>()

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var paddingPx = 0
    private var leadPaddingPx = 0

    /**
     * Отступ до начала заголовка с последнего measure.
     *
     * Он же решает, сколько ширины остаётся самому заголовку, поэтому
     * считается на измерении, а не на укладке.
     */
    private var titleStartPx = 0

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    /** Доля подкраски: 0 — surface, 1 — surfaceContainer. */
    private var tintFrom = 0f
    private var tintStart = 0L

    /**
     * Сколько уже свёрнуто, в пикселях. Ноль — развёрнута полностью.
     *
     * Хранится в пикселях, а не долей: доля при смене плотности или размера
     * шрифта означала бы другое число пикселей, и шапка дёрнулась бы на
     * повороте экрана.
     */
    private var collapsedPx = 0f

    /** Кисть развёрнутого заголовка: его кегль и место едут непрерывно. */
    private val expandedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var expandedLabel: CharSequence = title
    private var expandedLimitPx = -1f
    private var expandedScale = 0f

    /** Запас сворачивания в пикселях: 0 у маленькой шапки. */
    private val collapseRangePx: Float
        get() = maxOf(0f, expandedHeightPx - collapsedHeightPx)

    private var expandedHeightPx = 0f
    private var collapsedHeightPx = 0f

    /** Доля сворачивания: 0 — развёрнута, 1 — свёрнута. */
    private val collapse: Float
        get() = if (collapseRangePx <= 0f) 1f else (collapsedPx / collapseRangePx).coerceIn(0f, 1f)

    /** Последняя кнопка действий — якорь для выпадающего меню. */
    val lastAction: Node? get() = actions.lastOrNull()

    fun action(icon: Glyph, label: String, onClick: () -> Unit): TopAppBar {
        actions.add(
            IconButton(icon, IconButtonStyle.STANDARD) { onClick() }
                .also { it.accessibilityLabel = label }
        )
        host?.requestLayout()
        return this
    }

    var title: CharSequence
        get() = titleNode.text
        set(value) {
            if (titleNode.text == value) return
            titleNode.text = value
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    var scrolled: Boolean = scrolled
        set(value) {
            if (field == value) return
            // Отсчёт ведём от того цвета, что сейчас на экране, а не от
            // роли-источника: иначе скролл туда-обратно даёт скачок на
            // середине незакончившегося перехода.
            val now = AnimationUtils.currentAnimationTimeMillis()
            tintFrom = tintAt(now)
            tintStart = now
            field = value
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    /**
     * Шапка забирает прокрутку себе, пока есть что сворачивать.
     *
     * Заодно отсюда же берётся подкраска: раньше её выставляли снаружи
     * (`appBar.scrolled = offset > 0`), то есть каждый экран повторял одну
     * и ту же строку и мог её забыть. Шапка знает это сама.
     */
    override fun onNestedPreScroll(delta: Int): Int {
        if (delta <= 0) return 0
        val room = collapseRangePx - collapsedPx
        if (room <= 0f) return 0
        val taken = minOf(delta.toFloat(), room)
        collapsedPx += taken
        onCollapsed()
        return taken.toInt()
    }

    override fun onNestedPostScroll(delta: Int): Int {
        if (delta >= 0) return 0
        if (collapsedPx <= 0f) return 0
        val given = minOf(-delta.toFloat(), collapsedPx)
        collapsedPx -= given
        onCollapsed()
        return -given.toInt()
    }

    /**
     * Содержимое доложило смещение: этого хватает, чтобы решить про
     * подкраску даже у маленькой шапки, которой сворачиваться некуда.
     */
    fun onContentScrolled(offset: Int) {
        scrolled = offset > 0 || collapsedPx > 0f
    }

    private fun onCollapsed() {
        scrolled = collapsedPx > 0f
        host?.requestLayout()
        host?.invalidate()
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl
        paddingPx = ui.dp(PADDING_DP).toInt()
        leadPaddingPx = ui.dp(LEAD_PADDING_DP).toInt()
        // Заголовок прижимается к началу строки, и в RTL это правый край:
        // выравнивание нужно и абзацу, иначе перенесённый заголовок разъедется.
        titleNode.align = if (rtl) TextAlign.END else TextAlign.START

        val available = View.MeasureSpec.getSize(widthSpec)
        val mode = View.MeasureSpec.getMode(widthSpec)
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        navigation?.measure(ui, free, free)
        var actionsWidth = 0
        for (action in actions) {
            action.measure(ui, free, free)
            actionsWidth += action.measuredWidth
        }
        actionsWidthPx = actionsWidth

        // С ведущей иконкой заголовок встаёт на вторую опорную линию, и это
        // именно линия, а не «ширина кнопки плюс отступ»: у штатного
        // `Toolbar` замер даёт 72dp независимо от того, во что померилась
        // сама кнопка.
        titleStartPx = if (navigation != null) ui.dp(TITLE_INSET_DP).toInt() else paddingPx

        val titleSpec = if (mode == View.MeasureSpec.UNSPECIFIED) {
            free
        } else {
            View.MeasureSpec.makeMeasureSpec(
                maxOf(
                    0,
                    available - titleStartPx - paddingPx - actionsWidthPx -
                        ui.insetLeft - ui.insetRight,
                ),
                View.MeasureSpec.AT_MOST,
            )
        }
        titleNode.measure(ui, titleSpec, free)

        val width = when (mode) {
            View.MeasureSpec.EXACTLY -> available
            // Узкой шапки не бывает: она разделяет экран, а не украшает его.
            View.MeasureSpec.AT_MOST -> available
            else -> titleStartPx + titleNode.measuredWidth + paddingPx
        }
        // Шапка уходит фоном под статус-бар, а заголовок остаётся под ним:
        // ради этого хост и не съедает вставки сам.
        insetTopPx = ui.insetTop
        insetLeftPx = ui.insetLeft
        insetRightPx = ui.insetRight

        collapsedHeightPx = ui.dp(HEIGHT_DP)
        expandedHeightPx = ui.dp(this@TopAppBar.size.expandedDp)
        // Плотность или размер шрифта могли смениться — запас сворачивания
        // стал другим, и накопленное надо ужать в новые границы.
        collapsedPx = collapsedPx.coerceIn(0f, collapseRangePx)
        prepareExpandedTitle(ui, available)

        setMeasured(width, (expandedHeightPx - collapsedPx).toInt() + insetTopPx)
    }

    /**
     * Кегль и обрезка развёрнутого заголовка.
     *
     * Считаются на замере: `ellipsize` выделяет строку, и звать его на
     * каждой отрисовке — мусор по кадру.
     */
    private fun prepareExpandedTitle(ui: UiContext, available: Int) {
        if (size == TopAppBarSize.SMALL) return
        val scale = ui.textScale
        val limit = maxOf(0f, available - ui.dp(EXPANDED_MARGIN_DP) * 2f)
        if (expandedScale == scale && expandedLimitPx == limit) return
        expandedPaint.textSize = ui.sp(size.expandedStyle.sizeSp)
        expandedPaint.typeface = if (size.expandedStyle.isMedium) ui.medium else ui.regular
        expandedLabel = TextUtils.ellipsize(title, expandedPaint, limit, TextUtils.TruncateAt.END)
        expandedLimitPx = limit
        expandedScale = scale
    }

    private var actionsWidthPx = 0
    private var insetTopPx = 0
    private var insetLeftPx = 0
    private var insetRightPx = 0

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        // Горизонтальная вставка берётся с той стороны, к которой прижат
        // заголовок: в вырезе экрана она бывает только с одной из них.
        val rowTop = t + insetTopPx
        // Ведущая кнопка и действия живут в свёрнутой строке даже у
        // развёрнутой шапки: разворачивается вниз только заголовок.
        val rowHeight = collapsedHeightPx.toInt()

        // Ведущая кнопка стоит не по краю, а так, чтобы её глиф встал на
        // опорную линию в 16dp: область касания шире картинки, и равнять по
        // ней значит увезти саму иконку правее, чем у платформы.
        navigation?.let { nav ->
            val navY = rowTop + (rowHeight - nav.measuredHeight) / 2
            val navX = if (rtl) {
                r - leadPaddingPx - insetRightPx - nav.measuredWidth
            } else {
                l + leadPaddingPx + insetLeftPx
            }
            nav.layout(navX, navY, navX + nav.measuredWidth, navY + nav.measuredHeight)
        }

        // Действия идут от края внутрь: последняя добавленная — крайняя.
        var edge = if (rtl) l + leadPaddingPx + insetLeftPx else r - leadPaddingPx - insetRightPx
        for (index in actions.indices.reversed()) {
            val action = actions[index]
            val actionY = rowTop + (rowHeight - action.measuredHeight) / 2
            val actionX = if (rtl) edge else edge - action.measuredWidth
            action.layout(
                actionX, actionY,
                actionX + action.measuredWidth, actionY + action.measuredHeight,
            )
            edge += if (rtl) action.measuredWidth else -action.measuredWidth
        }

        val x = if (rtl) {
            r - insetRightPx - titleStartPx - titleNode.measuredWidth
        } else {
            l + insetLeftPx + titleStartPx
        }
        val y = rowTop + (rowHeight - titleNode.measuredHeight) / 2
        titleNode.layout(x, y, x + titleNode.measuredWidth, y + titleNode.measuredHeight)
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val tint = tintAt(AnimationUtils.currentAnimationTimeMillis())
        if (tint != tintTarget) ui.requestFrame()

        canvas.drawRect(
            bounds,
            ui.fill(ColorMath.lerp(ui[Role.SURFACE], ui[Role.SURFACE_CONTAINER], tint)),
        )

        // Заголовок, не влезший в строку, Text переносит на вторую —
        // обрезаем, чтобы он не выехал на содержимое под шапкой.
        val save = canvas.save()
        canvas.clipRect(bounds)
        navigation?.draw(canvas, ui)
        // Обход по индексам: итератор списка — объект, а это кадр.
        for (i in actions.indices) actions[i].draw(canvas, ui)
        if (size == TopAppBarSize.SMALL) {
            titleNode.draw(canvas, ui)
        } else {
            drawCollapsingTitle(canvas, ui)
        }
        canvas.restoreToCount(save)
    }

    /**
     * Заголовок в обход не отдаётся.
     *
     * Шапка озвучивает его сама, а [Text] с недавних пор отдаёт свою
     * строку как подпись для сервисов доступности — отдай его ещё и
     * ребёнком, и TalkBack прочитает заголовок дважды подряд.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        navigation?.let(action)
        for (i in actions.indices) action(actions[i])
    }

    override fun onTouch(event: android.view.MotionEvent, ui: UiContext): Boolean {
        if (navigation?.onTouch(event, ui) == true) return true
        for (button in actions) {
            if (button.onTouch(event, ui)) return true
        }
        return false
    }

    /**
     * Заголовок средней и большой шапки: кегль и место едут непрерывно.
     *
     * Не перекрёстное затухание двух подписей, а один заголовок, у которого
     * меняются размер и положение, — так это делает `CollapsingToolbarLayout`.
     * Затухание выдаёт себя на полпути: видны обе подписи разом, и глаз
     * читает их как двоение.
     */
    private fun drawCollapsingTitle(canvas: Canvas, ui: UiContext) {
        val t = collapse
        expandedPaint.textSize =
            lerp(ui.sp(size.expandedStyle.sizeSp), ui.sp(TextStyle.TITLE_LARGE.sizeSp), t)
        expandedPaint.color = ui[Role.ON_SURFACE]
        expandedPaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT

        val margin = ui.dp(EXPANDED_MARGIN_DP)
        val startInset = lerp(margin, titleStartPx.toFloat(), t)
        val x = if (rtl) {
            bounds.right - insetRightPx - startInset
        } else {
            bounds.left + insetLeftPx + startInset
        }

        val rowTop = bounds.top + insetTopPx
        val collapsedBaseline = rowTop + collapsedHeightPx / 2f -
            (expandedPaint.ascent() + expandedPaint.descent()) / 2f
        val expandedBaseline = bounds.bottom - margin - expandedPaint.descent()
        val baseline = lerp(expandedBaseline, collapsedBaseline, t)

        canvas.drawText(expandedLabel, 0, expandedLabel.length, x, baseline, expandedPaint)
    }

    private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t

    // ------------------------------------------------------------ доступность

    override val accessibilityLabel: CharSequence get() = title

    override val accessibilityClassName: String get() = ClassNames.HEADER

    // ------------------------------------------------------------ внутреннее

    private val tintTarget: Float get() = if (scrolled) 1f else 0f

    private fun tintAt(now: Long): Float {
        if (tintStart == 0L) return tintTarget
        val progress = ((now - tintStart).toFloat() / Motion.DURATION_SHORT_4).coerceIn(0f, 1f)
        return tintFrom + (tintTarget - tintFrom) * Motion.standard.getInterpolation(progress)
    }

    private companion object {
        const val HEIGHT_DP = 64f

        /** Отступ содержимого от края: заголовок без иконки и хвост строки. */
        const val PADDING_DP = 16f

        /**
         * Отступ до самой кнопки, а не до её глифа.
         *
         * Кнопка-иконка меряется на 48dp под палец, глиф внутри — 24dp,
         * поэтому опорная линия иконки в 16dp достаётся сдвигом контейнера
         * на 16 - (48 - 24) / 2 = 4dp. Замер штатного `Toolbar`: центр глифа
         * в 28dp от края, то же самое даёт и эта арифметика.
         */
        const val LEAD_PADDING_DP = 4f

        /**
         * Начало заголовка, когда в шапке есть ведущая иконка.
         *
         * Вторая опорная линия Material: 72dp против 16dp у шапки без
         * иконки. Число самостоятельное — от ширины кнопки оно не считается.
         */
        const val TITLE_INSET_DP = 72f

        /**
         * Отступ развёрнутого заголовка от края и от низа шапки:
         * `m3_appbar_expanded_title_margin_horizontal` и
         * `m3_appbar_expanded_title_margin_bottom`, оба 16dp.
         */
        const val EXPANDED_MARGIN_DP = 16f
    }
}
