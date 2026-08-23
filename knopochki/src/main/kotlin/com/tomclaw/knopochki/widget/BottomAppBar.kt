package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Glyph
import com.tomclaw.knopochki.theme.Role

/**
 * Нижняя панель действий M3: кнопки-иконки слева, плавающая кнопка справа.
 *
 * Не путать с [NavigationBar]. Та переключает разделы приложения и говорит
 * «где вы находитесь»; эта показывает действия над тем, что уже открыто, —
 * и потому меняется вместе с экраном, а не остаётся неизменной. Стоять
 * одновременно они не могут: две панели по нижней кромке — это два разных
 * ответа на вопрос «что тут внизу».
 *
 * **Панель уходит фоном под системную навигацию, а кнопки — нет.** Вставка
 * прибавляется к высоте, но содержимому не отдаётся: иначе одно из двух —
 * либо под жестовой полосой видна подложка окна, либо иконки лезут прямо
 * под неё. Правило то же, что у [NavigationBar].
 *
 * Действия — обычные [IconButton]: панель их только раскладывает. Своего
 * типа для них нет намеренно — иначе ту же кнопку пришлось бы заводить
 * второй раз ради того, что она стоит в панели.
 *
 * Плавающая кнопка ставится слотом [fab] и прижимается к замыкающему краю.
 * Выемки под неё в контуре панели нет: в актуальном M3 её убрали, кнопка
 * просто лежит поверх.
 */
class BottomAppBar(
    /**
     * Плавающая кнопка у замыкающего края. Обычный узел, а не [Fab]:
     * панели незачем знать, что именно ей дали, — она отводит место и
     * центрирует по высоте.
     */
    private val fab: Node? = null,
) : Node() {

    private val actions = ArrayList<IconButton>()

    private val bounds = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var touchTarget: Node? = null

    private var contentHeightPx = 0
    private var insetBottomPx = 0
    private var insetLeftPx = 0
    private var insetRightPx = 0
    private var actionSizePx = 0
    private var paddingPx = 0
    private var fabMarginPx = 0

    /**
     * Добавляет действие. Кнопки идут от начала вёрстки в порядке
     * добавления — в RTL от правого края.
     */
    fun action(icon: Glyph, label: String, onClick: () -> Unit): BottomAppBar {
        actions.add(
            IconButton(icon, IconButtonStyle.STANDARD) { onClick() }
                .also { it.accessibilityLabel = label }
        )
        host?.requestLayout()
        host?.invalidate()
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        rtl = ui.isRtl

        insetBottomPx = ui.insetBottom
        insetLeftPx = ui.insetLeft
        insetRightPx = ui.insetRight

        contentHeightPx = ui.dp(HEIGHT_DP).toInt()
        actionSizePx = ui.dp(ACTION_SIZE_DP).toInt()
        paddingPx = ui.dp(PADDING_DP).toInt()
        fabMarginPx = ui.dp(FAB_MARGIN_DP).toInt()

        val width = View.MeasureSpec.getSize(widthSpec)
        val actionSpec =
            View.MeasureSpec.makeMeasureSpec(actionSizePx, View.MeasureSpec.EXACTLY)
        for (action in actions) action.measure(ui, actionSpec, actionSpec)

        fab?.measure(
            ui,
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(contentHeightPx, View.MeasureSpec.AT_MOST),
        )

        setMeasured(width, contentHeightPx + insetBottomPx)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())

        // Содержимое живёт выше вставки: под системной навигацией остаётся
        // только фон.
        val contentBottom = b - insetBottomPx
        val centerY = (t + contentBottom) / 2

        val startEdge = l + insetLeftPx + paddingPx
        val endEdge = r - insetRightPx - paddingPx

        for (index in actions.indices) {
            val action = actions[index]
            val offset = index * actionSizePx
            val left = if (rtl) endEdge - offset - actionSizePx else startEdge + offset
            action.layout(
                left, centerY - actionSizePx / 2,
                left + actionSizePx, centerY + actionSizePx / 2,
            )
        }

        fab?.let {
            // Плавающая кнопка отступает от края на свои 16dp, а не на 4dp
            // панели: она крупнее кнопок-иконок и вплотную к кромке
            // выглядит вывалившейся из панели.
            val edge = if (rtl) {
                l + insetLeftPx + fabMarginPx
            } else {
                r - insetRightPx - fabMarginPx - it.measuredWidth
            }
            it.layout(
                edge, centerY - it.measuredHeight / 2,
                edge + it.measuredWidth, centerY + it.measuredHeight / 2,
            )
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        canvas.drawRect(bounds, ui.fillRole(Role.SURFACE_CONTAINER))
        for (index in actions.indices) actions[index].draw(canvas, ui)
        fab?.draw(canvas, ui)
    }

    override fun forEachChild(action: (Node) -> Unit) {
        for (index in actions.indices) action(actions[index])
        fab?.let(action)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = fab?.takeIf { it.contains(event.x, event.y) }
                    ?: actions.lastOrNull { it.contains(event.x, event.y) }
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

    private companion object {
        /** `m3_comp_bottom_app_bar_container_height`. */
        const val HEIGHT_DP = 80f

        /** Цель для пальца у кнопки-иконки — она же шаг между действиями. */
        const val ACTION_SIZE_DP = 48f

        /** `m3_bottomappbar_horizontal_padding`. */
        const val PADDING_DP = 4f

        /** `m3_bottomappbar_fab_end_margin`. */
        const val FAB_MARGIN_DP = 16f
    }
}
