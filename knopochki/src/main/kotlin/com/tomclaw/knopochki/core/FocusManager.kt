package com.tomclaw.knopochki.core

import android.view.KeyEvent
import kotlin.math.abs

/**
 * Клавиатура и D-pad: обход, активация, хранение текущего фокуса.
 *
 * Нужно не «для галочки»: физическая клавиатура на планшете, Chromebook,
 * пульт на телевизоре — без обхода по Tab интерфейс на них неуправляем.
 *
 * Сам менеджер ничего не рисует. Показывает фокус узел — так же, как это
 * устроено в самой платформе: у кнопки подложка по контейнеру, у флажка
 * круг вокруг коробки, у поля ввода утолщённая рамка. Общая рамка поверх
 * границ узла не совпала бы ни с одной из этих форм.
 */
class FocusManager {

    var focused: Node? = null
        private set

    fun clear() {
        focused?.isFocused = false
        focused = null
    }

    private fun moveTo(node: Node?) {
        if (focused === node) return
        focused?.isFocused = false
        focused = node
        node?.isFocused = true
    }

    /** @return true, если событие обработано и дальше его пускать не надо. */
    fun onKeyDown(event: KeyEvent, order: List<Node>, ui: UiContext): Boolean =
        when (event.keyCode) {
            KeyEvent.KEYCODE_TAB -> step(order, if (event.isShiftPressed) -1 else 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> directional(order, 0, 1, ui)
            KeyEvent.KEYCODE_DPAD_UP -> directional(order, 0, -1, ui)
            KeyEvent.KEYCODE_DPAD_RIGHT -> directional(order, 1, 0, ui)
            KeyEvent.KEYCODE_DPAD_LEFT -> directional(order, -1, 0, ui)
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            -> activate(ui)
            else -> false
        }

    private fun step(order: List<Node>, delta: Int): Boolean {
        val candidates = order.filter { it.isFocusable }
        if (candidates.isEmpty()) return false
        val current = candidates.indexOf(focused)
        val next = when {
            current < 0 -> if (delta > 0) 0 else candidates.size - 1
            else -> (current + delta + candidates.size) % candidates.size
        }
        moveTo(candidates[next])
        return true
    }

    /**
     * Ближайший узел в заданную сторону. Отклонение поперёк направления
     * штрафуется вдвое: иначе с кнопки вниз можно улететь в дальний угол
     * только потому, что тот чуть ближе по прямой.
     */
    private fun directional(order: List<Node>, dx: Int, dy: Int, ui: UiContext): Boolean {
        val from = focused ?: return step(order, 1)
        // Сперва спрашиваем сам узел: ползунок на стрелки двигает значение,
        // а не отдаёт фокус соседу.
        if (from.onDirectionalKey(dx, dy, ui)) return true
        val fromX = (from.left + from.right) / 2f
        val fromY = (from.top + from.bottom) / 2f

        var best: Node? = null
        var bestScore = Float.MAX_VALUE
        for (node in order) {
            if (node === from || !node.isFocusable) continue
            val x = (node.left + node.right) / 2f
            val y = (node.top + node.bottom) / 2f
            val along = (x - fromX) * dx + (y - fromY) * dy
            if (along <= 0f) continue
            val across = if (dx != 0) abs(y - fromY) else abs(x - fromX)
            val score = along + across * 2f
            if (score < bestScore) {
                bestScore = score
                best = node
            }
        }
        if (best == null) return false
        moveTo(best)
        return true
    }

    private fun activate(ui: UiContext): Boolean {
        val node = focused ?: return false
        if (!node.isAccessibilityEnabled) return false
        return node.performAccessibilityClick(ui)
    }

    /**
     * Снимает фокус с узла, который ушёл из дерева вместе с экраном или
     * строкой списка: иначе он остался бы подсвеченным навсегда.
     */
    fun validate(order: List<Node>) {
        val node = focused ?: return
        if (!order.contains(node)) clear()
    }
}
