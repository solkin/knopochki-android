package com.tomclaw.knopochki.core

/**
 * Вертикальный стек.
 *
 * Дети по умолчанию растягиваются на всю ширину, высота — по содержимому.
 * Вся работа в [Linear]: колонка отличается от ряда только осью, и держать
 * под это два тела значит чинить каждую правку дважды.
 */
class Column(
    spacingDp: Float = 0f,
    paddingDp: Float = 0f,
) : Linear(Orientation.VERTICAL, spacingDp, paddingDp) {

    /**
     * @param weight доля остатка высоты. Ноль — высота по содержимому.
     *   Требует ограниченной высоты у самой колонки: внутри [Scroll] делить
     *   нечего, и вес там ничего не значит.
     * @param align выравнивание поперёк оси, то есть по горизонтали.
     */
    fun add(
        node: Node,
        weight: Float = 0f,
        align: Alignment = Alignment.STRETCH,
    ): Column {
        addChild(node, weight, align)
        return this
    }

    /** Ребёнок, забирающий всю оставшуюся высоту, — частный случай веса. */
    fun addFilling(node: Node): Column = add(node, weight = 1f)

    /** Подменить растягивающегося ребёнка, оставив остальных на местах. */
    fun setFilling(node: Node) = replaceWeighted(node, Alignment.STRETCH)

    fun clear() = clearChildren()
}
