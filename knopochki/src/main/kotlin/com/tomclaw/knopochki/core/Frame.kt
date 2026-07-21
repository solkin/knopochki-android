package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.View

/**
 * Обёртка фиксированного размера и/или соотношения сторон.
 *
 * То, ради чего в Compose тянут `Modifier.size`/`Modifier.aspectRatio`, а в
 * разметке — `layout_width`+`ratio`: задать узлу размер, не полагаясь на то,
 * сколько он намерит сам. Нужна прежде всего обложкам — картинка с [scale]
 * `CROP` заполняет ровно ту рамку, что ей отвели, а не диктует её своими
 * пикселями.
 *
 * Что именно задано, тем узел и меряется:
 * - [widthDp] и [heightDp] — фиксированный прямоугольник (обложка-квадрат);
 * - [aspectRatio] без размеров — занять предложенную ширину и вывести из неё
 *   высоту (широкая обложка 16:9 во всю строку);
 * - один размер плюс [aspectRatio] — вывести второй.
 *
 * Ребёнок всегда меряется ровно под рамку (EXACTLY) и укладывается во всю её
 * площадь: рамка задаёт размер, а как заполнить — дело ребёнка ([scale] у
 * картинки). Чего не задали и вывести не из чего — берётся у ребёнка, и рамка
 * вырождается в прозрачную обёртку.
 *
 * [aspectRatio] — это ширина, делённая на высоту: 16:9 это `16f / 9f`, квадрат
 * это `1f`.
 */
class Frame(
    private val child: Node,
    private val widthDp: Float? = null,
    private val heightDp: Float? = null,
    private val aspectRatio: Float? = null,
) : Node() {

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        // Ноль и отрицательное соотношение бессмысленны (делить нечем) —
        // считаем, что его просто нет.
        val ratio = aspectRatio?.takeIf { it > 0f }
        val fixedW = widthDp?.let { ui.dp(it).toInt() }
        val fixedH = heightDp?.let { ui.dp(it).toInt() }

        // Ширина: заданная; иначе выведенная из высоты и соотношения; иначе
        // предложенная родителем (обложке во всю строку). Неограниченной
        // ширины не выводим — там размер придёт от ребёнка.
        val wMode = View.MeasureSpec.getMode(widthSpec)
        var tw: Int? = fixedW ?: when {
            ratio != null && fixedH != null -> (fixedH * ratio).toInt()
            wMode != View.MeasureSpec.UNSPECIFIED -> View.MeasureSpec.getSize(widthSpec)
            else -> null
        }

        // Высота: заданная; иначе выведенная из уже известной ширины; иначе
        // предложенная приказом (EXACTLY); иначе неизвестна — возьмём у ребёнка.
        val hMode = View.MeasureSpec.getMode(heightSpec)
        var th: Int? = fixedH ?: when {
            ratio != null && tw != null -> (tw!! / ratio).toInt()
            hMode == View.MeasureSpec.EXACTLY -> View.MeasureSpec.getSize(heightSpec)
            else -> null
        }
        // Ширина могла остаться неизвестной, а высота — известной: тогда её и
        // соотношения хватает, чтобы вывести ширину.
        if (tw == null && th != null && ratio != null) {
            tw = (th!! * ratio).toInt()
        }

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        child.measure(
            ui,
            tw?.let { View.MeasureSpec.makeMeasureSpec(it, View.MeasureSpec.EXACTLY) } ?: free,
            th?.let { View.MeasureSpec.makeMeasureSpec(it, View.MeasureSpec.EXACTLY) } ?: free,
        )
        setMeasured(tw ?: child.measuredWidth, th ?: child.measuredHeight)
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        child.layout(l, t, r, b)
    }

    override fun draw(canvas: Canvas, ui: UiContext) = child.draw(canvas, ui)

    override fun onTouch(event: android.view.MotionEvent, ui: UiContext): Boolean =
        child.onTouch(event, ui)

    override fun forEachChild(action: (Node) -> Unit) = action(child)
}
