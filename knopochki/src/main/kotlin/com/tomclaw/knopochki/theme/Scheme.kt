package com.tomclaw.knopochki.theme

/**
 * Раскладка [Palette] в роли M3 для светлой или тёмной схемы.
 *
 * Обновляется на месте ([update]) — во время морфинга темы это происходит
 * каждый кадр, и аллокации здесь недопустимы.
 */
class Scheme {

    val colors = IntArray(Role.COUNT)

    var isDark: Boolean = false
        private set

    operator fun get(role: Int): Int = colors[role]

    fun update(palette: Palette, dark: Boolean) {
        isDark = dark
        val rows = if (dark) DARK_ROW else LIGHT_ROW
        val tones = if (dark) DARK_TONE else LIGHT_TONE
        for (role in 0 until Role.COUNT) {
            colors[role] = palette.tone(rows[role], tones[role])
        }
    }

    private companion object {
        private const val P = Palette.PRIMARY
        private const val S = Palette.SECONDARY
        private const val T = Palette.TERTIARY
        private const val N = Palette.NEUTRAL
        private const val V = Palette.NEUTRAL_VARIANT
        private const val E = Palette.ERROR

        /**
         * Порядок строк соответствует константам [Role].
         * Тоны вроде 96/94/92/87/17/22/24 в палитре не хранятся —
         * [Palette.tone] получает их интерполяцией соседних.
         */
        val LIGHT_ROW = intArrayOf(
            P, P, P, P,
            S, S, S, S,
            T, T, T, T,
            E, E, E, E,
            N, N, N, N, V, V,
            V, V,
            N, N, N, N, N, N, N,
            N, N, P,
            N, N, P,
        )
        val LIGHT_TONE = floatArrayOf(
            40f, 100f, 90f, 10f,
            40f, 100f, 90f, 10f,
            40f, 100f, 90f, 10f,
            40f, 100f, 90f, 10f,
            98f, 10f, 98f, 10f, 90f, 30f,
            50f, 80f,
            100f, 96f, 94f, 92f, 90f, 98f, 87f,
            20f, 95f, 80f,
            0f, 0f, 40f,
        )

        val DARK_ROW = intArrayOf(
            P, P, P, P,
            S, S, S, S,
            T, T, T, T,
            E, E, E, E,
            N, N, N, N, V, V,
            V, V,
            N, N, N, N, N, N, N,
            N, N, P,
            N, N, P,
        )
        val DARK_TONE = floatArrayOf(
            80f, 20f, 30f, 90f,
            80f, 20f, 30f, 90f,
            80f, 20f, 30f, 90f,
            80f, 20f, 30f, 90f,
            6f, 90f, 6f, 90f, 30f, 80f,
            60f, 30f,
            4f, 10f, 12f, 17f, 22f, 24f, 6f,
            90f, 20f, 40f,
            0f, 0f, 80f,
        )
    }
}
