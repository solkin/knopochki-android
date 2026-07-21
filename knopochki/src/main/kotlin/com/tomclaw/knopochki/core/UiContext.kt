package com.tomclaw.knopochki.core

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.theme.Scheme

/**
 * Всё, что нужно узлу для измерения и отрисовки: текущая схема цветов,
 * плотность экрана и общие кисти.
 *
 * Здесь же лежит принципиальное отличие от TCUILite: там виджет тянул
 * `Theme.font`, `Theme.upSize`, `Screen.screen` и свои `static` цвета
 * прямо из глобалей. Тут состояние передаётся аргументом, поэтому
 * можно держать два разных UI с разными скинами в одном процессе.
 *
 * ВНИМАНИЕ: [paint] — общая временная кисть. Брать её нужно
 * непосредственно перед вызовом рисования и не удерживать через
 * обращение к дочерним узлам: они сбросят кисть под собой.
 *
 * Текстовой кисти здесь намеренно нет: [android.text.StaticLayout]
 * запоминает переданный ему TextPaint и рисует им же, поэтому общая
 * кисть означала бы, что чужой узел меняет вид уже свёрстанного текста.
 * Узлы с текстом держат собственный TextPaint.
 */
class UiContext(val context: Context) {

    /**
     * Метрики читаются заново на каждом обращении, а не запоминаются.
     *
     * При смене конфигурации система подменяет у ресурсов внутреннюю
     * реализацию, и захваченный однажды [android.util.DisplayMetrics]
     * остаётся от прежней: `sp()` продолжает возвращать старые пиксели,
     * хотя пользователь уже увеличил шрифт в настройках. Ошибка тихая —
     * ничего не падает, просто настройка не работает.
     */
    private val resources = context.resources

    val density: Float
        get() = resources.displayMetrics.density

    /**
     * Направление вёрстки. Текст `StaticLayout` разворачивает сам, а вот
     * порядок элементов в ряду, сторона индикатора у переключателя и угол,
     * от которого раскрывается меню, — забота узлов.
     */
    var isRtl: Boolean =
        context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        internal set

    val scheme = Scheme()

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Шрифт обычного веса и «медиума» (500) — как в типографике M3. */
    val regular: Typeface = Typeface.DEFAULT
    val medium: Typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(Typeface.DEFAULT, 500, false)
    } else {
        Typeface.DEFAULT
    }

    /**
     * Ставится узлом, если он анимируется и ему нужен следующий кадр.
     * [KnopochkiView] читает флаг после отрисовки и планирует инвалидацию.
     */
    var needsFrame: Boolean = false

    /**
     * Кто забрал текущий жест себе — до конца жеста.
     *
     * Наш ответ платформенному `requestDisallowInterceptTouchEvent`. Спор
     * решается ровно так же, как в Android: каждый следит **только за своей
     * осью** и забирает жест, едва по ней набежал `touchSlop`. Кто успел
     * первым — тот и владеет; предки после этого не вмешиваются, даже если
     * палец потом пойдёт поперёк.
     *
     * Пальцем ровно по прямой не ведут, и на диагонали важно, кто победил.
     * Событие идёт сверху вниз, поэтому одинаковый рывок по обеим осям
     * достаётся родителю — тоже как в Android, где `onInterceptTouchEvent`
     * старшего спрашивают раньше.
     *
     * Хранится здесь, а не в узлах: указателя на родителя у [Node] нет, а
     * жест в каждый момент один. Владелец сбрасывается на ACTION_DOWN.
     */
    var gestureOwner: Any? = null

    /**
     * Отступы системных панелей в пикселях.
     *
     * Хост их не съедает, а выкладывает сюда: шапка обязана уходить своим
     * фоном под статус-бар, а её заголовок — нет. Разные узлы поступают
     * с одними и теми же вставками по-разному, решать за них нельзя.
     */
    var insetLeft = 0
        internal set
    var insetTop = 0
        internal set
    var insetRight = 0
        internal set
    var insetBottom = 0
        internal set

    internal fun setInsets(left: Int, top: Int, right: Int, bottom: Int): Boolean {
        if (left == insetLeft && top == insetTop &&
            right == insetRight && bottom == insetBottom
        ) {
            return false
        }
        insetLeft = left
        insetTop = top
        insetRight = right
        insetBottom = bottom
        return true
    }

    fun requestFrame() {
        needsFrame = true
    }

    /**
     * Обратные вызовы к хосту. Ставит [KnopochkiView]; узлы дёргают их, когда
     * состояние поменялось не в ответ на касание (переключили программно,
     * пришли новые данные).
     */
    var onInvalidate: (() -> Unit)? = null
    var onRequestLayout: (() -> Unit)? = null
    var onNodeStateChanged: ((Node) -> Unit)? = null

    fun invalidate() = onInvalidate?.invoke()

    fun requestLayout() = onRequestLayout?.invoke()

    /** Сообщить сервисам доступности, что узел изменился. */
    fun notifyStateChanged(node: Node) = onNodeStateChanged?.invoke(node)

    /**
     * Запрос на редактирование текста. Хост подводит настоящий [android.widget.EditText]
     * к указанному узлу; `null` — закончить правку.
     */
    var onEditRequested: ((TextEditable?) -> Unit)? = null

    fun requestEdit(target: TextEditable?) = onEditRequested?.invoke(target)

    /**
     * Перечитать свойства ввода у поля, которое сейчас правят: тип, пароль,
     * действие клавиатуры. Нужно, когда они меняются на лету — например при
     * переключении видимости пароля глазком.
     */
    var onRefreshEditor: (() -> Unit)? = null

    fun refreshEditor() = onRefreshEditor?.invoke()

    /**
     * Отложенный вызов на главном потоке. Ставит [KnopochkiView] поверх
     * `View.postDelayed`/`removeCallbacks`. Нужен долгому нажатию — например,
     * захвату строки для перетаскивания. Одна и та же [Runnable] и ставится,
     * и снимается, поэтому её держат в поле.
     */
    var onPostDelayed: ((Long, Runnable) -> Unit)? = null
    var onRemoveCallback: ((Runnable) -> Unit)? = null

    fun postDelayed(delayMs: Long, action: Runnable) = onPostDelayed?.invoke(delayMs, action)

    fun removeCallback(action: Runnable) = onRemoveCallback?.invoke(action)

    fun dp(value: Float): Float = value * density

    fun sp(value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            value,
            resources.displayMetrics,
        )

    /**
     * Ключ для кэшей размеров текста.
     *
     * Кэшировать разметку по [density] нельзя: системная настройка размера
     * шрифта меняет только `fontScale`, плотность остаётся прежней — и
     * подписи молча остаются мерены по-старому.
     *
     * Берётся именно `fontScale` из конфигурации, а не результат `sp()`
     * какого-нибудь опорного размера: с API 34 масштабирование нелинейно,
     * крупные размеры сжимаются, и пробник в 100sp при смене настройки
     * может вовсе не сдвинуться — ключ бы не сработал.
     */
    val textScale: Float
        get() = resources.configuration.fontScale * density

    operator fun get(role: Int): Int = scheme[role]

    fun setPalette(palette: Palette, dark: Boolean) {
        scheme.update(palette, dark)
    }

    /** Сброшенная кисть заливки нужного цвета. */
    fun fill(color: Int): Paint {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = color
        return paint
    }

    /** Сброшенная кисть обводки. */
    fun stroke(color: Int, widthPx: Float): Paint {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = widthPx
        paint.color = color
        return paint
    }

    fun fillRole(role: Int): Paint = fill(scheme[role])

    companion object {
        val DEFAULT_TEXT_ROLE = Role.ON_SURFACE
    }
}
