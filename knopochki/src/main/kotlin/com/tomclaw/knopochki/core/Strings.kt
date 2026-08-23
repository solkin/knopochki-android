package com.tomclaw.knopochki.core

/**
 * Строки, которые тулкит произносит службам доступности.
 *
 * Виджеты рисуются целиком сами, ресурсов у библиотеки нет — это
 * единственные человекочитаемые строки, которые она выдаёт наружу.
 * Дефолты английские; чтобы локализовать, присвойте [Strings.current]
 * свой подкласс с переводом — например при старте `Application`:
 *
 * ```kotlin
 * Strings.current = object : Strings() {
 *     override val bottomSheet get() = "Нижняя панель"
 *     override fun sliderValue(value: CharSequence, max: CharSequence) = "$value из $max"
 * }
 * ```
 */
open class Strings {

    /** Подпись ведущей кнопки навигации у [com.tomclaw.knopochki.widget.TopAppBar]. */
    open val navigation: CharSequence get() = "Navigation"

    /** Подпись модальной панели навигации. */
    open val navigationDrawer: CharSequence get() = "Navigation drawer"

    /** Подпись модального нижнего листа. */
    open val bottomSheet: CharSequence get() = "Bottom sheet"

    /** Значение ползунка, произносимое после подписи: «40 of 100». */
    open fun sliderValue(value: CharSequence, max: CharSequence): CharSequence =
        "$value of $max"

    /** Чип с крестиком: у него есть второе действие — убрать себя. */
    open val chipRemovable: CharSequence get() = "Removable"

    /** Пункт нижней навигации с бейджем-точкой (без числа). */
    open fun badgeDot(label: CharSequence): CharSequence =
        "$label, new notification"

    /** Пункт, чей бейдж больше [max] (на экране показан как «max+»). */
    open fun badgeOverflow(label: CharSequence, max: Int): CharSequence =
        "$label, more than $max notifications"

    /** Пункт с числовым бейджем. */
    open fun badgeCount(label: CharSequence, count: Int): CharSequence =
        "$label, $count " + if (count == 1) "notification" else "notifications"

    companion object {
        /** Действующий набор строк. Замените, чтобы локализовать. */
        @JvmField
        var current: Strings = Strings()
    }
}
