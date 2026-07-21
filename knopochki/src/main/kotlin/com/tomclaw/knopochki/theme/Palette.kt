package com.tomclaw.knopochki.theme

/**
 * Тональная палитра Material 3.
 *
 * Вся визуальная идентичность приложения — это [SIZE] чисел:
 * 6 ключевых палитр × 13 тонов = 78 int = 312 байт.
 *
 * Прямой наследник идеи TCUILite (тема как int[]), но вместо плоского списка
 * подобранных руками цветов здесь тональные ряды, из которых роли M3
 * выводятся формулой (см. [Scheme]). Отсюда два бонуса:
 *
 *  * палитру можно взять у системы целиком (Material You, API 31+);
 *  * две палитры можно интерполировать — это и есть морфинг темы.
 */
class Palette(val tones: IntArray) {

    init {
        require(tones.size == SIZE) { "Expected $SIZE colors, got ${tones.size}" }
    }

    /** Цвет палитры [palette] на тоне [tone] (0..100), с интерполяцией промежуточных. */
    fun tone(palette: Int, tone: Float): Int {
        val value = tone.coerceIn(0f, 100f)
        val base = palette * TONE_COUNT
        var hi = 1
        while (hi < TONE_COUNT && TONE_VALUES[hi] < value) hi++
        if (hi >= TONE_COUNT) return tones[base + TONE_COUNT - 1]
        val lo = hi - 1
        val from = TONE_VALUES[lo].toFloat()
        val to = TONE_VALUES[hi].toFloat()
        if (to == from) return tones[base + lo]
        val f = (value - from) / (to - from)
        return ColorMath.lerp(tones[base + lo], tones[base + hi], f)
    }

    fun copy(): Palette = Palette(tones.copyOf())

    companion object {
        const val PRIMARY = 0
        const val SECONDARY = 1
        const val TERTIARY = 2
        const val NEUTRAL = 3
        const val NEUTRAL_VARIANT = 4
        const val ERROR = 5

        const val PALETTE_COUNT = 6
        const val TONE_COUNT = 13
        const val SIZE = PALETTE_COUNT * TONE_COUNT

        /** Тоны, которые реально хранятся. Совпадают с набором Material You. */
        val TONE_VALUES = intArrayOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100)

        /** Затравка M3 baseline. */
        const val BASELINE_SEED = 0xFF6750A4.toInt()

        /**
         * Хроматичность ключевых палитр по правилам M3 CorePalette.
         * Числа взяты из CAM16-модели и применяются здесь к CIELAB C* —
         * см. оговорку в [ColorMath].
         */
        private const val CHROMA_PRIMARY_MIN = 48.0
        private const val CHROMA_SECONDARY = 16.0
        private const val CHROMA_TERTIARY = 24.0
        private const val HUE_TERTIARY_SHIFT = 60.0
        private const val CHROMA_NEUTRAL = 4.0
        private const val CHROMA_NEUTRAL_VARIANT = 8.0
        private const val HUE_ERROR = 25.0
        private const val CHROMA_ERROR = 84.0

        /** Палитра M3 baseline (затравка #6750A4). */
        val BASELINE: Palette by lazy { fromSeed(BASELINE_SEED) }

        /** Строит все шесть тональных рядов из одного затравочного цвета. */
        fun fromSeed(seed: Int): Palette {
            val hue = ColorMath.hueOf(seed)
            val chroma = ColorMath.chromaOf(seed)
            val tones = IntArray(SIZE)
            fillRow(tones, PRIMARY, hue, maxOf(CHROMA_PRIMARY_MIN, chroma))
            fillRow(tones, SECONDARY, hue, CHROMA_SECONDARY)
            fillRow(tones, TERTIARY, hue + HUE_TERTIARY_SHIFT, CHROMA_TERTIARY)
            fillRow(tones, NEUTRAL, hue, CHROMA_NEUTRAL)
            fillRow(tones, NEUTRAL_VARIANT, hue, CHROMA_NEUTRAL_VARIANT)
            fillRow(tones, ERROR, HUE_ERROR, CHROMA_ERROR)
            return Palette(tones)
        }

        /** Ряд ошибок фиксирован в M3 и не зависит от затравки. */
        fun fillErrorRow(tones: IntArray) = fillRow(tones, ERROR, HUE_ERROR, CHROMA_ERROR)

        private fun fillRow(tones: IntArray, palette: Int, hue: Double, chroma: Double) {
            val base = palette * TONE_COUNT
            for (i in 0 until TONE_COUNT) {
                tones[base + i] = ColorMath.lchToArgb(TONE_VALUES[i].toDouble(), chroma, hue)
            }
        }

        /**
         * Интерполяция палитр в заранее выделенный [out] — вызывается каждый кадр
         * во время морфинга, поэтому не аллоцирует.
         */
        fun lerpInto(from: Palette, to: Palette, t: Float, out: Palette) {
            for (i in 0 until SIZE) {
                out.tones[i] = ColorMath.lerp(from.tones[i], to.tones[i], t)
            }
        }
    }
}
