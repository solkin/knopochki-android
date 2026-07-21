package com.tomclaw.knopochki.core

/**
 * Горизонтальный ряд.
 *
 * Дети по умолчанию получают свою естественную ширину и прижимаются к
 * верхнему краю. Порядок логический: в RTL ряд сам разворачивается от
 * правого края, а перечисляется как читается.
 *
 * Вся работа в [Linear] — ряд отличается от колонки только осью.
 */
class Row(
    spacingDp: Float = 0f,
    paddingDp: Float = 0f,
) : Linear(Orientation.HORIZONTAL, spacingDp, paddingDp) {

    /**
     * @param weight доля остатка ширины. Ноль — ширина по содержимому.
     * @param align выравнивание поперёк оси, то есть по вертикали.
     */
    fun add(
        node: Node,
        weight: Float = 0f,
        align: Alignment = Alignment.START,
    ): Row {
        addChild(node, weight, align)
        return this
    }

    /** Ребёнок, забирающий всю оставшуюся ширину, — частный случай веса. */
    fun addFilling(node: Node): Row = add(node, weight = 1f)

    fun clear() = clearChildren()
}
