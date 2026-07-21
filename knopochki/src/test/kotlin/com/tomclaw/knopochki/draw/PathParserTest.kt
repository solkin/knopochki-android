package com.tomclaw.knopochki.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Разбор path-данных — место, где ошибка не падает, а тихо кривит контур:
 * иконка просто выглядит «немного не так», и найти это глазами почти
 * невозможно. Поэтому грамматика проверяется здесь до последнего случая.
 *
 * [android.graphics.Path] в JVM-тестах недоступен — любой его метод бросает
 * «not mocked», — поэтому проверяются внутренности: [PathParser.Cursor] на
 * числах и [PathParser.parseInto] на подставном приёмнике.
 */
class PathParserTest {

    // ----------------------------------------------------------------- числа

    @Test
    fun `числа читаются без разделителей`() {
        // Минус и вторая точка сами работают разделителями: так пишут
        // оптимизаторы SVG, и это законная запись, а не порча данных.
        assertNumbers("1-2.5.3", 1f, -2.5f, 0.3f)
    }

    @Test
    fun `знак, ведущая точка и пустая дробная часть`() {
        assertNumbers("+1 .5 -.25 2. -3", 1f, 0.5f, -0.25f, 2f, -3f)
    }

    @Test
    fun `экспонента понимается в обоих регистрах`() {
        assertNumbers("1e-5 2.5E3 -1.5e2 3e+2", 1e-5f, 2500f, -150f, 300f)
    }

    @Test
    fun `буква без показателя к числу не относится`() {
        // «12e» — это число 12, а дальше мусор; съесть «e» значит потерять
        // следующую команду, если ею окажется буква.
        assertNumbers("12e 7", 12f, 7f)
    }

    @Test
    fun `длинное число не переполняет мантиссу`() {
        assertNumbers("12345678901234567890", 1.2345679e19f)
        assertNumbers("0.000000123", 1.23e-7f)
    }

    @Test
    fun `огрызки пропускаются, а разбор идёт дальше`() {
        // `-.` цифр не содержит, `e` числом не начинается: оба обязаны
        // пропуститься, не остановив чтение остального.
        assertNumbers("-. 5 e 7", 5f, 7f)
        assertNumbers("", *FloatArray(0))
    }

    @Test
    fun `флаг дуги занимает ровно один символ`() {
        val cursor = PathParser.Cursor("011 1")
        assertEquals(0, cursor.nextFlag())
        assertEquals(1, cursor.nextFlag())
        assertTrue(cursor.nextNumber())
        assertEquals(1f, cursor.value, 0f)
        assertEquals(-1, PathParser.Cursor("x").nextFlag())
    }

    // -------------------------------------------------------------- команды

    @Test
    fun `команда без буквы повторяется`() {
        assertEquals("M 0 0 L 1 2 L 3 4", record("M0 0 L1 2 3 4"))
    }

    @Test
    fun `повтор после M продолжается линиями`() {
        // Требование спецификации: вторая пара координат после M — это уже
        // L, иначе `M0 0 1 1` рисовало бы два отдельных подконтура.
        assertEquals("M 1 1 L 2 2 L 3 3", record("M1 1 2 2 3 3"))
        assertEquals("M 1 1 L 3 3 L 6 6", record("m1 1 2 2 3 3"))
    }

    @Test
    fun `относительные команды складываются с текущей точкой`() {
        assertEquals("M 1 1 L 3 3 L 6 6", record("M1 1 l2 2 l3 3"))
    }

    @Test
    fun `H и V меняют по одной координате`() {
        assertEquals("M 1 2 L 5 2 L 5 7 L 7 7 L 7 10", record("M1 2 H5 V7 h2 v3"))
    }

    @Test
    fun `Z возвращает текущую точку в начало подконтура`() {
        assertEquals("M 1 1 L 5 5 Z L 2 2", record("M1 1 L5 5 Z l1 1"))
    }

    @Test
    fun `после Z повторять нечего`() {
        // Числа после Z спецификацией не предусмотрены; главное, чтобы
        // разбор не зациклился на команде без аргументов.
        assertEquals("M 1 1 Z", record("M1 1 Z 5 5"))
    }

    @Test
    fun `S отражает предыдущую контрольную точку`() {
        assertEquals(
            "M 0 0 C 1 1 2 2 3 3 C 4 4 5 5 6 6",
            record("M0 0 C1 1 2 2 3 3 S5 5 6 6"),
        )
    }

    @Test
    fun `S без предыдущей кривой стартует из текущей точки`() {
        assertEquals("M 1 1 C 1 1 5 5 6 6", record("M1 1 S5 5 6 6"))
    }

    @Test
    fun `T отражает предыдущую контрольную точку`() {
        assertEquals("M 0 0 Q 2 2 4 0 Q 6 -2 8 0", record("M0 0 Q2 2 4 0 T8 0"))
    }

    @Test
    fun `T без предыдущей кривой даёт прямую`() {
        assertEquals("M 1 1 Q 1 1 5 5", record("M1 1 T5 5"))
    }

    @Test
    fun `масштаб умножает координаты`() {
        assertEquals("M 2 4 L 6 8", record("M1 2 L3 4", scale = 2f))
    }

    // ----------------------------------------------------------------- дуги

    @Test
    fun `дуга разбивается на кубические кривые по четверти оборота`() {
        // Полуокружность из (0,0) в (10,0) радиусом 5: два сегмента,
        // касательные по 4/3*tan(45°/2)*5 ≈ 2.76.
        assertEquals(
            "M 0 0 C 0 -2.76 2.24 -5 5 -5 C 7.76 -5 10 -2.76 10 0",
            record("M0 0 A5 5 0 0 1 10 0"),
        )
    }

    @Test
    fun `флаг направления разворачивает дугу`() {
        val up = record("M0 0 A5 5 0 0 1 10 0")
        val down = record("M0 0 A5 5 0 0 0 10 0")
        assertTrue("дуга вверх: $up", up.contains("-5"))
        assertTrue("дуга вниз: $down", !down.contains("-5"))
    }

    @Test
    fun `нехватающие радиусы раздуваются до хорды`() {
        // Радиус 1 на хорду 10 не натягивается; спецификация велит увеличить
        // его, а не выбрасывать дугу.
        val log = record("M0 0 A1 1 0 0 1 10 0")
        assertTrue("дуга не построена: $log", log.startsWith("M 0 0 C "))
        assertTrue("конец не на месте: $log", log.endsWith(" 10 0"))
    }

    @Test
    fun `нулевой радиус вырождается в прямую`() {
        assertEquals("M 0 0 L 10 0", record("M0 0 A0 0 0 0 1 10 0"))
    }

    @Test
    fun `дуга в ту же точку пропускается`() {
        assertEquals("M 5 5", record("M5 5 A3 3 0 1 1 5 5"))
    }

    @Test
    fun `слипшиеся флаги дуги разбираются`() {
        // `a5 5 0 011 1` — это флаги 0 и 1 и координаты 1,1.
        val log = record("M0 0 a5 5 0 011 1")
        assertTrue("дуга не построена: $log", log.startsWith("M 0 0 C "))
        assertTrue("конец не на месте: $log", log.endsWith(" 1 1"))
    }

    // ---------------------------------------------------------------- мусор

    @Test
    fun `мусор между командами пропускается`() {
        assertEquals("M 0 0 L 1 1 Z", record("M0 0 ? L1 1 @@@ z"))
        assertEquals("M 0 0 L 1 1", record("M0 0 X L1 1"))
    }

    @Test
    fun `недобранные аргументы отбрасываются целиком`() {
        // Половина линии — это не линия: рисовать по одной координате
        // означало бы увести контур в случайное место.
        assertEquals("M 0 0 L 1 2", record("M0 0 L1 2 3"))
        assertEquals("M 0 0 C 1 1 2 2 3 3", record("M0 0 C1 1 2 2 3 3 C4 4 5"))
    }

    @Test
    fun `команда до первого M отдаётся как есть`() {
        // Спецификация требует начинать с moveto, но данные бывают всякие.
        // Отбрасывать такую команду незачем: Skia сама подставит начало в
        // (0,0) — ровно так же ведёт себя платформенный разбор.
        assertEquals("L 1 2", record("L1 2"))
    }

    @Test(timeout = 5000)
    fun `битые данные не роняют и не зацикливают разбор`() {
        val broken = listOf(
            "",
            "   ",
            "Z",
            "zzzz",
            "M",
            "M0",
            "M0 0 A",
            "M0 0 A5 5 0",
            "M0 0 A5 5 0 9 9 1 1",
            "-.-.-.",
            "e-e-e",
            ",,,,,,",
            "M0 0 C1",
            "МоскваL1 2",
            "M0,0L1,1L,,,,",
            "1 2 3 4 5",
            "M0 0 l1e 1",
        )
        for (data in broken) {
            // Проверка одна: вернулись живыми и не зависли.
            record(data)
        }
    }

    // ------------------------------------------------------------ служебное

    /** Приёмник, складывающий команды в строку: так их удобно сверять глазами. */
    private class Recorder : PathParser.PathSink {

        private val log = StringBuilder()

        override fun moveTo(x: Float, y: Float) = add("M", x, y)

        override fun lineTo(x: Float, y: Float) = add("L", x, y)

        override fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) = add("Q", x1, y1, x2, y2)

        override fun cubicTo(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float,
        ) = add("C", x1, y1, x2, y2, x3, y3)

        override fun close() = add("Z")

        override fun toString(): String = log.toString()

        private fun add(name: String, vararg values: Float) {
            if (log.isNotEmpty()) log.append(' ')
            log.append(name)
            for (value in values) log.append(' ').append(text(value))
        }

        /** Два знака после запятой: больше — уже разница округления, не смысла. */
        private fun text(value: Float): String {
            val rounded = Math.round(value * 100f) / 100f
            val whole = rounded.toLong()
            return if (rounded == whole.toFloat()) whole.toString() else rounded.toString()
        }
    }

    private fun record(pathData: String, scale: Float = 1f): String {
        val recorder = Recorder()
        PathParser.parseInto(pathData, recorder, scale)
        return recorder.toString()
    }

    /**
     * Все числа строки подряд. Заодно проверяет обещание курсора: если число
     * не прочиталось и позиция не сдвинулась, шаг делает вызывающий — на
     * этом держится защита от зацикливания.
     */
    private fun numbers(data: String): List<Float> {
        val cursor = PathParser.Cursor(data)
        val values = ArrayList<Float>()
        while (!cursor.isAtEnd) {
            val before = cursor.index
            if (cursor.nextNumber()) {
                values.add(cursor.value)
            } else if (cursor.index == before) {
                cursor.advance()
            }
        }
        return values
    }

    private fun assertNumbers(data: String, vararg expected: Float) {
        val actual = numbers(data)
        assertEquals("количество чисел в «$data»: $actual", expected.size, actual.size)
        for (index in expected.indices) {
            val tolerance = 1e-6f * maxOf(1f, abs(expected[index]))
            assertEquals("число №$index в «$data»", expected[index], actual[index], tolerance)
        }
    }
}
