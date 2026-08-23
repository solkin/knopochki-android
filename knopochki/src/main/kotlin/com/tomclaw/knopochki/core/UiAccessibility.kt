package com.tomclaw.knopochki.core

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import java.util.IdentityHashMap

/**
 * Виртуальное дерево доступности над деревом [Node].
 *
 * Одна View на весь интерфейс означает, что для TalkBack экран пуст:
 * система видит один безымянный прямоугольник. Поэтому узлы описывают
 * себя через контракт в [Node], а здесь это превращается в набор
 * «виртуальных вьюх», которые сервисы доступности умеют обходить.
 *
 * Без этого слоя разговоры о нативности беспредметны — приложением
 * нельзя пользоваться со скринридером.
 *
 * Идентификаторы выдаются по экземпляру узла ([IdentityHashMap]), а не по
 * индексу в списке: иначе при любом изменении дерева фокус TalkBack
 * перескакивал бы на соседний элемент.
 */
@Suppress("DEPRECATION")
class UiAccessibility(
    private val host: View,
    private val ui: UiContext,
) {

    private val manager =
        host.context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager

    private val ids = IdentityHashMap<Node, Int>()
    private val nodes = HashMap<Int, Node>()
    private var nextId = 1

    private val visible = ArrayList<Node>()

    /** Буфер обхода: используется как стек, чтобы не выделять список на узел. */
    private val pending = ArrayList<Node>()
    private var accessibilityFocusedId = NO_ID
    private var hoveredId = NO_ID

    private val bounds = Rect()
    private val screenBounds = Rect()
    private val hostLocation = IntArray(2)

    var root: Node? = null
        set(value) {
            field = value
            invalidateTree()
        }

    /**
     * Узлы в порядке обхода дерева. Тем же порядком ходит и клавиатурный
     * фокус: два разных обхода рано или поздно разъехались бы, и Tab повёл
     * бы не туда, куда ведёт свайп TalkBack.
     */
    val orderedNodes: List<Node> get() = visible

    /** Включено ли исследование касанием — по нему решаем, тратиться ли на события. */
    val isExploring: Boolean
        get() = manager.isEnabled && manager.isTouchExplorationEnabled

    val provider: AccessibilityNodeProvider = object : AccessibilityNodeProvider() {

        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            if (virtualViewId == HOST_ID) return createHostInfo()
            return createNodeInfo(virtualViewId)
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (virtualViewId == HOST_ID) return host.performAccessibilityAction(action, arguments)
            val node = nodes[virtualViewId] ?: return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    if (!node.isAccessibilityClickable || !node.isAccessibilityEnabled) {
                        false
                    } else {
                        val handled = node.performAccessibilityClick(ui)
                        if (handled) {
                            sendEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                            host.invalidate()
                        }
                        handled
                    }
                }
                AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                    if (!node.isAccessibilityLongClickable || !node.isAccessibilityEnabled) {
                        false
                    } else {
                        val handled = node.performAccessibilityLongClick(ui)
                        if (handled) {
                            sendEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
                            host.invalidate()
                        }
                        handled
                    }
                }
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                -> {
                    if (!node.isSteppable || !node.isAccessibilityEnabled) return false
                    // «Вперёд» — это всегда увеличить, независимо от того,
                    // в какую сторону нарисована шкала при RTL.
                    val forward = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    val direction = if (ui.isRtl) -1 else 1
                    val handled = node.onDirectionalKey(
                        if (forward) direction else -direction,
                        0,
                        ui,
                    )
                    if (handled) {
                        sendEvent(virtualViewId, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                        host.invalidate()
                    }
                    handled
                }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (accessibilityFocusedId == virtualViewId) return false
                    val previous = accessibilityFocusedId
                    accessibilityFocusedId = virtualViewId
                    if (previous != NO_ID) {
                        sendEvent(
                            previous,
                            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED,
                        )
                    }
                    sendEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (accessibilityFocusedId != virtualViewId) return false
                    accessibilityFocusedId = NO_ID
                    sendEvent(
                        virtualViewId,
                        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED,
                    )
                    true
                }
                else -> false
            }
        }

        override fun findFocus(focus: Int): AccessibilityNodeInfo? {
            if (focus != AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) return null
            if (accessibilityFocusedId == NO_ID) return null
            return createAccessibilityNodeInfo(accessibilityFocusedId)
        }
    }

    /** Пересобрать список доступных узлов. Зовётся после layout. */
    fun invalidateTree() {
        visible.clear()
        nodes.clear()
        val start = root ?: return
        collect(start)
    }

    private fun collect(node: Node) {
        val labelled = node.accessibilityLabel != null
        if (labelled) {
            val id = ids.getOrPut(node) { nextId++ }
            nodes[id] = node
            visible.add(node)
        }
        // Внутрь готового элемента управления не спускаемся: строка списка
        // уже назвала себя целиком, и её внутренние подписи TalkBack прочёл
        // бы вторым и третьим узлом поверх той же самой строки.
        if (labelled && (node.isAccessibilityClickable || node.isAccessibilityCheckable)) {
            return
        }

        // Дети собираются в общий стек-буфер, чтобы найти среди них
        // модальный: всё, что лежит под ним, из дерева выпадает.
        val base = pending.size
        node.forEachChild { pending.add(it) }
        var from = base
        for (index in pending.size - 1 downTo base) {
            if (pending[index].isAccessibilityModal) {
                from = index
                break
            }
        }
        for (index in from until pending.size) {
            collect(pending[index])
        }
        while (pending.size > base) {
            pending.removeAt(pending.size - 1)
        }
    }

    /** Узел изменил состояние — сообщаем сервисам, иначе TalkBack озвучит старое. */
    fun notifyStateChanged(node: Node) {
        if (!manager.isEnabled) return
        val id = ids[node] ?: return
        sendEvent(id, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    /**
     * Исследование касанием: палец скользит по экрану, а мы сообщаем,
     * над каким элементом он оказался.
     */
    fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (!isExploring) return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val id = idAt(event.x, event.y)
                updateHovered(id)
                id != NO_ID
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                updateHovered(NO_ID)
                false
            }
            else -> false
        }
    }

    private fun updateHovered(id: Int) {
        if (hoveredId == id) return
        val previous = hoveredId
        hoveredId = id
        if (previous != NO_ID) {
            sendEvent(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        if (id != NO_ID) {
            sendEvent(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
    }

    private fun idAt(x: Float, y: Float): Int {
        // С конца: верхние узлы дерева нарисованы позже и лежат выше.
        for (index in visible.indices.reversed()) {
            val node = visible[index]
            if (node.contains(x, y)) return ids[node] ?: NO_ID
        }
        return NO_ID
    }

    private fun createHostInfo(): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain(host)
        host.onInitializeAccessibilityNodeInfo(info)
        for (node in visible) {
            ids[node]?.let { info.addChild(host, it) }
        }
        return info
    }

    private fun createNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
        val node = nodes[virtualViewId] ?: return null
        val info = AccessibilityNodeInfo.obtain(host, virtualViewId)
        info.packageName = host.context.packageName
        info.className = node.accessibilityClassName
        info.contentDescription = node.accessibilityLabel
        info.setParent(host)
        info.setSource(host, virtualViewId)

        info.isEnabled = node.isAccessibilityEnabled
        info.isVisibleToUser = true
        info.isFocusable = true
        // Выключенный узел не должен объявляться нажимаемым: TalkBack
        // предложит действие, которое ничего не сделает.
        info.isClickable = node.isAccessibilityClickable && node.isAccessibilityEnabled
        info.isLongClickable = node.isAccessibilityLongClickable && node.isAccessibilityEnabled
        info.isCheckable = node.isAccessibilityCheckable
        info.isChecked = node.isAccessibilityChecked
        // Появился в API 28; на 24–27 безусловный вызов роняет любого клиента
        // доступности (TalkBack, uiautomator) через NoSuchMethodError.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.isScreenReaderFocusable = true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            info.stateDescription = node.accessibilityStateDescription
        }

        bounds.set(node.left, node.top, node.right, node.bottom)
        info.setBoundsInParent(bounds)

        host.getLocationOnScreen(hostLocation)
        screenBounds.set(
            node.left + hostLocation[0],
            node.top + hostLocation[1],
            node.right + hostLocation[0],
            node.bottom + hostLocation[1],
        )
        info.setBoundsInScreen(screenBounds)

        if (node.isAccessibilityClickable && node.isAccessibilityEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        }
        if (node.isAccessibilityLongClickable && node.isAccessibilityEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
        }
        // Ползунок и подобные ему меняются шагом, а не нажатием: TalkBack
        // двигает такие жестом прокрутки, и без этих действий ползунок
        // остаётся только «прочитать», но не изменить.
        if (node.isSteppable && node.isAccessibilityEnabled) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
        if (accessibilityFocusedId == virtualViewId) {
            info.isAccessibilityFocused = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
        } else {
            info.isAccessibilityFocused = false
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        }
        return info
    }

    private fun sendEvent(virtualViewId: Int, eventType: Int) {
        if (!manager.isEnabled) return
        val parent = host.parent ?: return
        val event = AccessibilityEvent.obtain(eventType)
        event.packageName = host.context.packageName
        event.className = nodes[virtualViewId]?.accessibilityClassName ?: host.javaClass.name
        event.setSource(host, virtualViewId)
        parent.requestSendAccessibilityEvent(host, event)
    }

    companion object {
        const val NO_ID = Int.MIN_VALUE
        private const val HOST_ID = AccessibilityNodeProvider.HOST_VIEW_ID
    }
}
