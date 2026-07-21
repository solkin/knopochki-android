package com.tomclaw.knopochki.theme

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Цветовая математика: sRGB ↔ линейный RGB ↔ CIELAB / LCh(ab).
 *
 * Тон в Material 3 — это L* из CIELAB, поэтому тональная палитра строится
 * фиксацией hue/chroma и перебором L*.
 *
 * ВАЖНО: настоящий M3 берёт hue/chroma из CAM16 (HCT), здесь — из CIELAB.
 * Ряды тонов получаются близкими, заметное расхождение — на насыщенных синих.
 * Замена на честный HCT — отдельная задача (вендоринг material-color-utilities).
 */
internal object ColorMath {

    /** Опорный белый D65, шкала 0..100. */
    private const val WHITE_X = 95.047
    private const val WHITE_Y = 100.000
    private const val WHITE_Z = 108.883

    private const val EPSILON = 216.0 / 24389.0
    private const val KAPPA = 24389.0 / 27.0

    /** sRGB → линейный: таблица на 256 значений, чтобы не звать pow() в горячем пути. */
    private val LINEAR = DoubleArray(256) { i ->
        val s = i / 255.0
        if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun toLinear(component: Int): Double = LINEAR[component and 0xFF]

    fun fromLinear(value: Double): Int {
        val c = value.coerceIn(0.0, 1.0)
        val s = if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1.0 / 2.4) - 0.055
        return Math.round(s * 255.0).toInt().coerceIn(0, 255)
    }

    // ---------------------------------------------------------------- смешивание

    /**
     * Интерполяция в линейном RGB — используется для морфинга палитр.
     * В линейном пространстве переход между темами не проваливается в грязь
     * на середине, как при наивном lerp по sRGB-байтам.
     */
    fun lerp(from: Int, to: Int, t: Float): Int {
        if (t <= 0f) return from
        if (t >= 1f) return to
        val f = t.toDouble()
        val a = (from ushr 24 and 0xFF) + (((to ushr 24 and 0xFF) - (from ushr 24 and 0xFF)) * f)
        val r = toLinear(from ushr 16) + (toLinear(to ushr 16) - toLinear(from ushr 16)) * f
        val g = toLinear(from ushr 8) + (toLinear(to ushr 8) - toLinear(from ushr 8)) * f
        val b = toLinear(from) + (toLinear(to) - toLinear(from)) * f
        return (Math.round(a).toInt().coerceIn(0, 255) shl 24) or
            (fromLinear(r) shl 16) or (fromLinear(g) shl 8) or fromLinear(b)
    }


    fun withAlpha(color: Int, alpha: Float): Int =
        (Math.round(alpha.coerceIn(0f, 1f) * 255f) shl 24) or (color and 0x00FFFFFF)

    // ---------------------------------------------------------------- CIELAB

    private fun pivot(t: Double): Double =
        if (t > EPSILON) cbrt(t) else (KAPPA * t + 16.0) / 116.0

    private fun pivotInv(t: Double): Double {
        val cube = t * t * t
        return if (cube > EPSILON) cube else (116.0 * t - 16.0) / KAPPA
    }

    /** ARGB → [L*, a*, b*] */
    fun toLab(color: Int): DoubleArray {
        val r = toLinear(color ushr 16) * 100.0
        val g = toLinear(color ushr 8) * 100.0
        val b = toLinear(color) * 100.0
        val x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
        val y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
        val z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041
        val fx = pivot(x / WHITE_X)
        val fy = pivot(y / WHITE_Y)
        val fz = pivot(z / WHITE_Z)
        return doubleArrayOf(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
    }

    /** [L*, a*, b*] → линейный RGB 0..1, БЕЗ обрезки (может выйти за гамут). */
    private fun labToLinearRgb(l: Double, a: Double, b: Double, out: DoubleArray) {
        val fy = (l + 16.0) / 116.0
        val fx = fy + a / 500.0
        val fz = fy - b / 200.0
        val x = pivotInv(fx) * WHITE_X
        val y = pivotInv(fy) * WHITE_Y
        val z = pivotInv(fz) * WHITE_Z
        out[0] = (3.2404542 * x - 1.5371385 * y - 0.4985314 * z) / 100.0
        out[1] = (-0.9692660 * x + 1.8760108 * y + 0.0415560 * z) / 100.0
        out[2] = (0.0556434 * x - 0.2040259 * y + 1.0572252 * z) / 100.0
    }

    private val scratchLocal = object : ThreadLocal<DoubleArray>() {
        override fun initialValue(): DoubleArray = DoubleArray(3)
    }

    private fun scratch(): DoubleArray = scratchLocal.get() ?: DoubleArray(3)

    fun labToArgb(l: Double, a: Double, b: Double): Int {
        val rgb = scratch()
        labToLinearRgb(l, a, b, rgb)
        return (0xFF shl 24) or (fromLinear(rgb[0]) shl 16) or
            (fromLinear(rgb[1]) shl 8) or fromLinear(rgb[2])
    }

    private fun inGamut(l: Double, a: Double, b: Double): Boolean {
        val rgb = scratch()
        labToLinearRgb(l, a, b, rgb)
        // Небольшой допуск: округление до 8 бит всё равно съест края.
        return rgb[0] >= -0.0001 && rgb[0] <= 1.0001 &&
            rgb[1] >= -0.0001 && rgb[1] <= 1.0001 &&
            rgb[2] >= -0.0001 && rgb[2] <= 1.0001
    }

    // ---------------------------------------------------------------- LCh

    fun chromaOf(color: Int): Double {
        val lab = toLab(color)
        return hypot(lab[1], lab[2])
    }

    /** Угол тона в градусах, 0..360. */
    fun hueOf(color: Int): Double {
        val lab = toLab(color)
        var h = Math.toDegrees(atan2(lab[2], lab[1]))
        if (h < 0) h += 360.0
        return h
    }

    /**
     * LCh → ARGB с приведением в гамут: если цвет не помещается в sRGB,
     * насыщенность урезается бинарным поиском, тон и hue сохраняются.
     * Так тональный ряд остаётся монотонным по светлоте.
     */
    fun lchToArgb(lightness: Double, chroma: Double, hueDegrees: Double): Int {
        val l = lightness.coerceIn(0.0, 100.0)
        val rad = Math.toRadians(hueDegrees)
        val a = cos(rad)
        val b = sin(rad)
        if (inGamut(l, chroma * a, chroma * b)) {
            return labToArgb(l, chroma * a, chroma * b)
        }
        var lo = 0.0
        var hi = chroma
        repeat(24) {
            val mid = (lo + hi) / 2.0
            if (inGamut(l, mid * a, mid * b)) lo = mid else hi = mid
        }
        return labToArgb(l, lo * a, lo * b)
    }
}
