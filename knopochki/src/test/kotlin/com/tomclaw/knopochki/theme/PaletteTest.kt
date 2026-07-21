package com.tomclaw.knopochki.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Палитра — самая тонкая часть первого этапа: ошибка здесь тихо
 * разъедется по всем ролям сразу. Тесты держат её на месте.
 *
 * [ColorMath] и [Palette] не трогают Android API, поэтому обычный JVM-тест.
 */
class PaletteTest {

    private fun rgb(color: Int) = color and 0x00FFFFFF

    private fun distance(a: Int, b: Int): Int {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return maxOf(kotlin.math.abs(dr), kotlin.math.abs(dg), kotlin.math.abs(db))
    }

    @Test
    fun `затравка воспроизводится на своём тоне`() {
        // #6750A4 имеет L* ≈ 40, значит primary40 обязан совпасть с затравкой.
        val palette = Palette.fromSeed(Palette.BASELINE_SEED)
        assertEquals(0x6750A4, rgb(palette.tone(Palette.PRIMARY, 40f)))
    }

    @Test
    fun `светлые тона M3 baseline воспроизводятся с точностью до пары единиц`() {
        val palette = Palette.fromSeed(Palette.BASELINE_SEED)
        // Эталонные значения M3. Допуск 4/255 — расхождение CIELAB против CAM16.
        assertTrue(distance(rgb(palette.tone(Palette.PRIMARY, 90f)), 0xEADDFF) <= 4)
        assertTrue(distance(rgb(palette.tone(Palette.PRIMARY, 80f)), 0xD0BCFF) <= 4)
    }

    @Test
    fun `тональный ряд монотонен по светлоте`() {
        val palette = Palette.fromSeed(Palette.BASELINE_SEED)
        for (row in 0 until Palette.PALETTE_COUNT) {
            var previous = -1.0
            for (tone in Palette.TONE_VALUES) {
                val lightness = ColorMath.toLab(palette.tone(row, tone.toFloat()))[0]
                assertTrue(
                    "Ряд $row не монотонен на тоне $tone: $lightness после $previous",
                    lightness > previous - 0.5,
                )
                previous = lightness
            }
        }
    }

    @Test
    fun `промежуточные тона интерполируются между соседями`() {
        val palette = Palette.fromSeed(Palette.BASELINE_SEED)
        // 94 нет в таблице — он должен лечь между 90 и 95.
        val low = ColorMath.toLab(palette.tone(Palette.NEUTRAL, 90f))[0]
        val mid = ColorMath.toLab(palette.tone(Palette.NEUTRAL, 94f))[0]
        val high = ColorMath.toLab(palette.tone(Palette.NEUTRAL, 95f))[0]
        assertTrue("$low < $mid < $high", mid > low && mid < high)
    }

    @Test
    fun `края тонов не выходят за таблицу`() {
        val palette = Palette.fromSeed(Palette.BASELINE_SEED)
        assertEquals(palette.tones[Palette.PRIMARY * Palette.TONE_COUNT], palette.tone(Palette.PRIMARY, 0f))
        assertEquals(
            palette.tones[Palette.PRIMARY * Palette.TONE_COUNT + Palette.TONE_COUNT - 1],
            palette.tone(Palette.PRIMARY, 100f),
        )
        // Выход за диапазон зажимается, а не падает.
        assertEquals(palette.tone(Palette.PRIMARY, 0f), palette.tone(Palette.PRIMARY, -20f))
        assertEquals(palette.tone(Palette.PRIMARY, 100f), palette.tone(Palette.PRIMARY, 140f))
    }

    @Test
    fun `морфинг не портит исходные палитры`() {
        val from = Palette.fromSeed(Palette.BASELINE_SEED)
        val to = Palette.fromSeed(0xFF006A6A.toInt())
        val fromCopy = from.tones.copyOf()
        val toCopy = to.tones.copyOf()
        val out = Palette(IntArray(Palette.SIZE))

        Palette.lerpInto(from, to, 0.5f, out)

        assertTrue(from.tones.contentEquals(fromCopy))
        assertTrue(to.tones.contentEquals(toCopy))
        // Края интерполяции обязаны совпадать с концами.
        Palette.lerpInto(from, to, 0f, out)
        assertTrue(out.tones.contentEquals(from.tones))
        Palette.lerpInto(from, to, 1f, out)
        assertTrue(out.tones.contentEquals(to.tones))
    }

    @Test
    fun `схема заполняет все роли`() {
        val scheme = Scheme()
        for (dark in listOf(false, true)) {
            scheme.update(Palette.BASELINE, dark)
            for (role in 0 until Role.COUNT) {
                assertEquals(
                    "Роль $role без альфы (dark=$dark)",
                    0xFF,
                    (scheme[role] ushr 24) and 0xFF,
                )
            }
        }
    }

    @Test
    fun `светлая и тёмная схемы контрастны`() {
        val scheme = Scheme()
        scheme.update(Palette.BASELINE, dark = false)
        val lightSurface = ColorMath.toLab(scheme[Role.SURFACE])[0]
        val lightOnSurface = ColorMath.toLab(scheme[Role.ON_SURFACE])[0]
        scheme.update(Palette.BASELINE, dark = true)
        val darkSurface = ColorMath.toLab(scheme[Role.SURFACE])[0]
        val darkOnSurface = ColorMath.toLab(scheme[Role.ON_SURFACE])[0]

        assertTrue("светлая: фон должен быть светлее текста", lightSurface > lightOnSurface + 50)
        assertTrue("тёмная: текст должен быть светлее фона", darkOnSurface > darkSurface + 50)
    }

    @Test
    fun `скин переживает запись и чтение`() {
        val skin = Skin("Ретро", "TomClaw", Palette.fromSeed(0xFFA575BD.toInt()))
        val buffer = java.io.ByteArrayOutputStream()
        SkinIo.write(buffer, skin)

        val bytes = buffer.toByteArray()
        val restored = SkinIo.read(java.io.ByteArrayInputStream(bytes))

        assertEquals("Ретро", restored.title)
        assertEquals("TomClaw", restored.author)
        assertTrue(restored.palette.tones.contentEquals(skin.palette.tones))
        // 78 цветов + заголовок: файл должен остаться в районе трёхсот байт.
        assertTrue("Скин раздулся до ${bytes.size} байт", bytes.size < 400)
    }
}
