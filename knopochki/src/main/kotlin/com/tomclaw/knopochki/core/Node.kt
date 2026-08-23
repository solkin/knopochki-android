package com.tomclaw.knopochki.core

import android.graphics.Canvas
import android.view.MotionEvent

/**
 * Узел дерева интерфейса.
 *
 * Три раздельные фазы — measure, layout, draw — в этом всё отличие от
 * TCUILite, где геометрия считалась внутри `repaint()`. Там из-за этого
 * выделение в списке вычислялось «по ходу рисования», и нажатие работало
 * только если между изменением данных и тапом успел пройти кадр.
 *
 * Спецификации размеров — штатные [android.view.View.MeasureSpec],
 * незачем изобретать своё.
 */
abstract class Node {

    var left = 0
        protected set
    var top = 0
        protected set
    var right = 0
        protected set
    var bottom = 0
        protected set

    var measuredWidth = 0
        protected set
    var measuredHeight = 0
        protected set

    val width: Int get() = right - left
    val height: Int get() = bottom - top

    /** Считает [measuredWidth]/[measuredHeight]. Рисовать здесь нельзя. */
    abstract fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int)

    open fun layout(l: Int, t: Int, r: Int, b: Int) {
        left = l
        top = t
        right = r
        bottom = b
    }

    /** Рисует себя. Геометрию здесь менять нельзя — она уже посчитана. */
    abstract fun draw(canvas: Canvas, ui: UiContext)

    /** @return true, если событие обработано. */
    open fun onTouch(event: MotionEvent, ui: UiContext): Boolean = false

    open fun contains(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom

    /** Обход детей: нужен для виртуального дерева доступности. */
    open fun forEachChild(action: (Node) -> Unit) = Unit

    /**
     * Узел забирает перетаскивание себе, и прокрутка не должна его отнимать.
     *
     * Так ведёт себя платформенный `SeekBar` внутри `ScrollView`: он зовёт
     * `requestDisallowInterceptTouchEvent`, иначе вертикальное движение по
     * ползунку одновременно и листало бы экран, и меняло значение.
     */
    open fun wantsDragGesture(x: Float, y: Float): Boolean = false

    /**
     * Узел уходит в пул и достанется другим данным.
     *
     * Всё, что доигрывает на нём прямо сейчас, принадлежит прежней строке
     * и обязано исчезнуть здесь же: пул отдаёт узел мгновенно, а анимация
     * об этом не знает и продолжит идти уже под чужим содержимым.
     *
     * По умолчанию снимает фокус и обходит детей — составная строка
     * должна очиститься целиком, а не только своим корнем.
     */
    open fun onRecycled() {
        isFocused = false
        forEachChild { it.onRecycled() }
    }

    /**
     * View, в которой живёт дерево, отсоединяется от окна.
     *
     * Жест мог оборваться без завершающего ACTION_UP/CANCEL — узел
     * освобождает то, что держал на время жеста (трекеры скорости). По
     * умолчанию обходит детей; после этого кадров уже не будет.
     */
    open fun onDetached() {
        forEachChild { it.onDetached() }
    }

    // ------------------------------------------------------------ доступность

    /**
     * Одна View на весь интерфейс означает, что для TalkBack экран пуст.
     * Чтобы этого не было, каждый интерактивный узел описывает себя здесь,
     * а [KnopochkiView] строит из этого виртуальное дерево.
     *
     * Узел с `accessibilityLabel == null` для сервисов доступности невидим.
     */
    open val accessibilityLabel: CharSequence? get() = null

    /** Класс-аналог из фреймворка — по нему TalkBack выбирает формулировки. */
    open val accessibilityClassName: String get() = ClassNames.VIEW

    open val isAccessibilityClickable: Boolean get() = false

    open val isAccessibilityCheckable: Boolean get() = false

    open val isAccessibilityChecked: Boolean get() = false

    open val isAccessibilityEnabled: Boolean get() = true

    /** Произносится после подписи: «включено», «3 из 10». */
    open val accessibilityStateDescription: CharSequence? get() = null

    /**
     * Узел закрывает собой всё, что лежит под ним в том же контейнере.
     *
     * Модальный диалог перехватывает касания сам, но для сервисов
     * доступности этого мало: без явного признака TalkBack спокойно уходит
     * свайпом в подложку и читает то, до чего пальцем не дотянуться.
     */
    open val isAccessibilityModal: Boolean get() = false

    /** Нажатие, пришедшее от сервиса доступности, а не от пальца. */
    open fun performAccessibilityClick(ui: UiContext): Boolean = false

    /**
     * Умеет ли узел долгое нажатие. Отдельный признак, а не догадка по
     * наличию обработчика: службе доступности долгое нажатие надо предложить
     * явным действием, пальцем его никто не «нащупает».
     */
    open val isAccessibilityLongClickable: Boolean get() = false

    /** Долгое нажатие от службы доступности. */
    open fun performAccessibilityLongClick(ui: UiContext): Boolean = false

    // -------------------------------------------------------------- фокус

    /**
     * Узел получает клавиатурный фокус. По умолчанию — всё, что нажимается:
     * отдельный список фокусируемого разошёлся бы со списком нажимаемого.
     *
     * Переопределяют те, кем управляют не нажатием: ползунку нужен шаг
     * стрелками, и без этого он оказывался бы недостижим с клавиатуры.
     */
    open val isFocusable: Boolean
        get() = isAccessibilityClickable && isAccessibilityEnabled

    /**
     * Узел меняется шагами вперёд и назад — стрелками с клавиатуры и
     * жестами прокрутки в TalkBack.
     */
    open val isSteppable: Boolean get() = false

    /**
     * Стрелка при клавиатурном фокусе. Возврат true означает «съел» —
     * фокус остаётся на месте, а узел меняет своё значение.
     *
     * Так ведёт себя платформенный `SeekBar`: стрелки влево-вправо на нём
     * двигают значение, а не уводят фокус к соседу.
     */
    open fun onDirectionalKey(dx: Int, dy: Int, ui: UiContext): Boolean = false

    /**
     * Узел под клавиатурным фокусом. Ставит [FocusManager], показывает узел.
     *
     * Рисовать фокус централизованно нельзя, и это видно на самой платформе:
     * у кнопки подложка накрывает весь контейнер, у флажка — только круг
     * вокруг коробки, у переключателя — круг вокруг ползунка, а у поля
     * ввода фокус вообще выражен рамкой и цветом подписи. Общая обводка
     * поверх границ узла не совпала бы ни с одним из них.
     *
     * Показывают его слоем состояния ([com.tomclaw.knopochki.draw.StateLayer.FOCUS]),
     * ровно там же, где узел рисует нажатие.
     */
    var isFocused: Boolean = false
        internal set

    protected fun setMeasured(width: Int, height: Int) {
        measuredWidth = width
        measuredHeight = height
    }
}

/** Имена классов фреймворка для [Node.accessibilityClassName]. */
object ClassNames {
    const val VIEW = "android.view.View"
    const val TEXT = "android.widget.TextView"
    const val BUTTON = "android.widget.Button"
    const val CHECKBOX = "android.widget.CheckBox"
    const val RADIO = "android.widget.RadioButton"
    const val SWITCH = "android.widget.Switch"
    const val SEEK_BAR = "android.widget.SeekBar"
    const val EDIT_TEXT = "android.widget.EditText"
    const val IMAGE = "android.widget.ImageView"
    const val HEADER = "android.view.View"
}
