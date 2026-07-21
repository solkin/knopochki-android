package com.tomclaw.knopochki.theme

import android.content.Context
import android.os.Build

/**
 * Material You: на API 31+ система сама отдаёт пять тональных палитр
 * по 13 тонов — ровно ту структуру, в которой мы храним скин.
 *
 * То есть Dynamic Color и наш движок скинов — это одна и та же идея:
 * «палитра приезжает в рантайме». Забираем её как обычный скин.
 */
object SystemPalette {

    val isAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /**
     * Читает системные тона обоев. Возвращает null до API 31.
     *
     * Ряд ошибок система не предоставляет — достраиваем фиксированным
     * рядом M3 (hue 25, chroma 84).
     */
    fun read(context: Context): Palette? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val tones = IntArray(Palette.SIZE)
        copyRow(context, Palette.PRIMARY, accent1(), tones)
        copyRow(context, Palette.SECONDARY, accent2(), tones)
        copyRow(context, Palette.TERTIARY, accent3(), tones)
        copyRow(context, Palette.NEUTRAL, neutral1(), tones)
        copyRow(context, Palette.NEUTRAL_VARIANT, neutral2(), tones)
        Palette.fillErrorRow(tones)
        return Palette(tones)
    }

    private fun copyRow(context: Context, palette: Int, ids: IntArray, out: IntArray) {
        val base = palette * Palette.TONE_COUNT
        for (i in ids.indices) {
            out[base + i] = context.getColor(ids[i])
        }
    }

    /**
     * Системные ресурсы нумеруются «оттенками» 0..1000, где 0 — самый светлый.
     * Наши тоны идут наоборот (0 — самый тёмный), поэтому порядок обратный:
     * tone = (1000 - shade) / 10.
     */
    private fun accent1() = intArrayOf(
        android.R.color.system_accent1_1000, android.R.color.system_accent1_900,
        android.R.color.system_accent1_800, android.R.color.system_accent1_700,
        android.R.color.system_accent1_600, android.R.color.system_accent1_500,
        android.R.color.system_accent1_400, android.R.color.system_accent1_300,
        android.R.color.system_accent1_200, android.R.color.system_accent1_100,
        android.R.color.system_accent1_50, android.R.color.system_accent1_10,
        android.R.color.system_accent1_0,
    )

    private fun accent2() = intArrayOf(
        android.R.color.system_accent2_1000, android.R.color.system_accent2_900,
        android.R.color.system_accent2_800, android.R.color.system_accent2_700,
        android.R.color.system_accent2_600, android.R.color.system_accent2_500,
        android.R.color.system_accent2_400, android.R.color.system_accent2_300,
        android.R.color.system_accent2_200, android.R.color.system_accent2_100,
        android.R.color.system_accent2_50, android.R.color.system_accent2_10,
        android.R.color.system_accent2_0,
    )

    private fun accent3() = intArrayOf(
        android.R.color.system_accent3_1000, android.R.color.system_accent3_900,
        android.R.color.system_accent3_800, android.R.color.system_accent3_700,
        android.R.color.system_accent3_600, android.R.color.system_accent3_500,
        android.R.color.system_accent3_400, android.R.color.system_accent3_300,
        android.R.color.system_accent3_200, android.R.color.system_accent3_100,
        android.R.color.system_accent3_50, android.R.color.system_accent3_10,
        android.R.color.system_accent3_0,
    )

    private fun neutral1() = intArrayOf(
        android.R.color.system_neutral1_1000, android.R.color.system_neutral1_900,
        android.R.color.system_neutral1_800, android.R.color.system_neutral1_700,
        android.R.color.system_neutral1_600, android.R.color.system_neutral1_500,
        android.R.color.system_neutral1_400, android.R.color.system_neutral1_300,
        android.R.color.system_neutral1_200, android.R.color.system_neutral1_100,
        android.R.color.system_neutral1_50, android.R.color.system_neutral1_10,
        android.R.color.system_neutral1_0,
    )

    private fun neutral2() = intArrayOf(
        android.R.color.system_neutral2_1000, android.R.color.system_neutral2_900,
        android.R.color.system_neutral2_800, android.R.color.system_neutral2_700,
        android.R.color.system_neutral2_600, android.R.color.system_neutral2_500,
        android.R.color.system_neutral2_400, android.R.color.system_neutral2_300,
        android.R.color.system_neutral2_200, android.R.color.system_neutral2_100,
        android.R.color.system_neutral2_50, android.R.color.system_neutral2_10,
        android.R.color.system_neutral2_0,
    )
}
