package com.tomclaw.knopochki.theme

/**
 * Роли цвета Material 3 — индексы в [Scheme.colors].
 *
 * Именно роли, а не «цвета кнопки»: в TCUILite каждый виджет держал свои
 * `public static int foreColor/backColor/gradFrom/...`, из-за чего тема
 * была обязана знать про каждый виджет поимённо. Здесь виджет спрашивает
 * роль, а тема про виджеты не знает вовсе.
 */
object Role {
    const val PRIMARY = 0
    const val ON_PRIMARY = 1
    const val PRIMARY_CONTAINER = 2
    const val ON_PRIMARY_CONTAINER = 3

    const val SECONDARY = 4
    const val ON_SECONDARY = 5
    const val SECONDARY_CONTAINER = 6
    const val ON_SECONDARY_CONTAINER = 7

    const val TERTIARY = 8
    const val ON_TERTIARY = 9
    const val TERTIARY_CONTAINER = 10
    const val ON_TERTIARY_CONTAINER = 11

    const val ERROR = 12
    const val ON_ERROR = 13
    const val ERROR_CONTAINER = 14
    const val ON_ERROR_CONTAINER = 15

    const val BACKGROUND = 16
    const val ON_BACKGROUND = 17
    const val SURFACE = 18
    const val ON_SURFACE = 19
    const val SURFACE_VARIANT = 20
    const val ON_SURFACE_VARIANT = 21

    const val OUTLINE = 22
    const val OUTLINE_VARIANT = 23

    const val SURFACE_CONTAINER_LOWEST = 24
    const val SURFACE_CONTAINER_LOW = 25
    const val SURFACE_CONTAINER = 26
    const val SURFACE_CONTAINER_HIGH = 27
    const val SURFACE_CONTAINER_HIGHEST = 28
    const val SURFACE_BRIGHT = 29
    const val SURFACE_DIM = 30

    const val INVERSE_SURFACE = 31
    const val INVERSE_ON_SURFACE = 32
    const val INVERSE_PRIMARY = 33

    const val SCRIM = 34
    const val SHADOW = 35

    const val COUNT = 37
}
