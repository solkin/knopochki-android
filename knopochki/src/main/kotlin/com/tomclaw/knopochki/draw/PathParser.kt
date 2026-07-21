package com.tomclaw.knopochki.draw

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Разбор path-данных SVG (атрибут `d`) и векторных ресурсов Android
 * (`android:pathData`) в [Path].
 *
 * Парсер свой, потому что чужого нет: платформенный `android.util.PathParser`
 * закрыт `@hide`, а androidx движок не тянет принципиально. Формат при этом
 * невелик — двадцать команд и грамматика чисел, — так что своя реализация
 * выходит дешевле любой зависимости.
 *
 * Три решения, ради которых он написан именно так:
 *
 * 1. **Числа разбираются посимвольно.** В `pathData` их тысячи, и `split`
 *    с `substring` означали бы по строке на каждое число — на набор иконок
 *    это десятки тысяч мусорных объектов. Здесь на весь разбор приходится
 *    один [Cursor], а сами числа собираются в `Long` без аллокаций вовсе.
 *
 * 2. **Числа могут идти слитно.** `1-2.5.3` — это три числа: минус и вторая
 *    точка сами по себе работают разделителями. Оптимизаторы SVG этим
 *    пользуются вовсю, и разбор «по пробелам и запятым» ломается на первой
 *    же настоящей иконке.
 *
 * 3. **Мусор не роняет приложение.** Данные приходят из файла скина или из
 *    сети; на любую неожиданность парсер пропускает символ и идёт дальше,
 *    рисуя то, что успел понять. Каждый шаг цикла гарантированно двигает
 *    курсор вперёд, поэтому зациклиться на битой строке нельзя.
 */
object PathParser {

    /**
     * Разбирает [pathData] и **дописывает** команды в готовый [out].
     *
     * Именно дописывает, а не создаёт: контур обычно живёт в кэше и
     * переиспользуется, а сборка иконки из нескольких строк — рядовой
     * случай. Чистить [out] должен вызывающий.
     *
     * @param scale множитель координат; иконка задана во вьюпорте, а рисуется
     *              в пикселях, и умножать на месте дешевле, чем гонять потом
     *              [android.graphics.Matrix] по готовому контуру.
     */
    fun parse(pathData: String, out: Path, scale: Float = 1f) {
        // Приёмник переиспользуется: разбор идёт из потока кадра, поэтому
        // заводить обёртку на каждый вызов незачем. Ссылка на Path после
        // разбора сбрасывается, чтобы парсер не держал чужой объект.
        val target = pathTarget
        target.path = out
        try {
            parseInto(pathData, target, scale)
        } finally {
            target.path = null
        }
    }

    // ------------------------------------------------------------ грамматика

    /**
     * Приёмник команд контура.
     *
     * Прослойка стоит здесь ради тестов: [Path] — нативный объект, в
     * JVM-тестах любой его метод бросает «not mocked», и проверить разбор
     * можно только через подставной приёмник. Заодно она отделяет грамматику
     * от получателя — те же команды можно отправить куда угодно.
     */
    internal interface PathSink {
        fun moveTo(x: Float, y: Float)
        fun lineTo(x: Float, y: Float)
        fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float)
        fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)
        fun close()
    }

    /**
     * Основной цикл разбора.
     *
     * Одна итерация — одна группа аргументов, а не одна команда: в
     * `L 1 2 3 4` буква написана единожды, но линий две. Повтор без буквы
     * законен для всех команд, кроме `Z`, и после `M` продолжается уже
     * линиями — это требование спецификации, а не вольность.
     */
    internal fun parseInto(pathData: String, sink: PathSink, scale: Float) {
        val cursor = Cursor(pathData)

        var command = NO_COMMAND
        var previous = NO_COMMAND

        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f

        // Вторая контрольная точка последней кривой — её отражают S и T.
        var ctrlX = 0f
        var ctrlY = 0f

        loop@ while (true) {
            cursor.skipSeparators()
            if (cursor.isAtEnd) break
            val head = cursor.peek()

            if (isCommand(head)) {
                cursor.advance()
                command = head
            } else if (command == NO_COMMAND || !isNumberStart(head)) {
                // Мусор до первой команды или между аргументами: пропускаем
                // символ. Здесь же гасится повтор после `Z` — аргументов у
                // него нет, и без явной буквы дальше делать нечего.
                cursor.advance()
                continue@loop
            } else if (command == 'M') {
                command = 'L'
            } else if (command == 'm') {
                command = 'l'
            }

            // Относительные команды отсчитываются от текущей точки,
            // абсолютные — от начала координат. Вся разница между парой
            // `C`/`c` умещается в это смещение.
            val relative = command in 'a'..'z'
            val baseX = if (relative) curX else 0f
            val baseY = if (relative) curY else 0f

            when (command) {
                'M', 'm' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    curX = x
                    curY = y
                    startX = x
                    startY = y
                    sink.moveTo(x * scale, y * scale)
                }

                'L', 'l' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    curX = x
                    curY = y
                    sink.lineTo(x * scale, y * scale)
                }

                'H', 'h' -> {
                    if (!cursor.nextNumber()) continue@loop
                    curX = baseX + cursor.value
                    sink.lineTo(curX * scale, curY * scale)
                }

                'V', 'v' -> {
                    if (!cursor.nextNumber()) continue@loop
                    curY = baseY + cursor.value
                    sink.lineTo(curX * scale, curY * scale)
                }

                'C', 'c' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x1 = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y1 = baseY + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val x2 = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y2 = baseY + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    sink.cubicTo(
                        x1 * scale, y1 * scale,
                        x2 * scale, y2 * scale,
                        x * scale, y * scale,
                    )
                    ctrlX = x2
                    ctrlY = y2
                    curX = x
                    curY = y
                }

                'S', 's' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x2 = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y2 = baseY + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    // Гладкая кривая продолжает предыдущую: первая
                    // контрольная точка — зеркало последней. После любой
                    // другой команды зеркалить нечего, и она совпадает с
                    // текущей точкой — тогда кривая стартует прямой.
                    val mirror = isCubic(previous)
                    val x1 = if (mirror) curX * 2f - ctrlX else curX
                    val y1 = if (mirror) curY * 2f - ctrlY else curY
                    sink.cubicTo(
                        x1 * scale, y1 * scale,
                        x2 * scale, y2 * scale,
                        x * scale, y * scale,
                    )
                    ctrlX = x2
                    ctrlY = y2
                    curX = x
                    curY = y
                }

                'Q', 'q' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x1 = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y1 = baseY + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    sink.quadTo(x1 * scale, y1 * scale, x * scale, y * scale)
                    ctrlX = x1
                    ctrlY = y1
                    curX = x
                    curY = y
                }

                'T', 't' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    val mirror = isQuad(previous)
                    val x1 = if (mirror) curX * 2f - ctrlX else curX
                    val y1 = if (mirror) curY * 2f - ctrlY else curY
                    sink.quadTo(x1 * scale, y1 * scale, x * scale, y * scale)
                    ctrlX = x1
                    ctrlY = y1
                    curX = x
                    curY = y
                }

                'A', 'a' -> {
                    if (!cursor.nextNumber()) continue@loop
                    val rx = cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val ry = cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val rotation = cursor.value
                    // Флаги — ровно по одному символу: в `a1 1 0 011 1`
                    // оба флага и первая координата слиплись в «011», и
                    // обычный разбор числа проглотил бы их разом.
                    val largeArc = cursor.nextFlag()
                    if (largeArc < 0) continue@loop
                    val sweep = cursor.nextFlag()
                    if (sweep < 0) continue@loop
                    if (!cursor.nextNumber()) continue@loop
                    val x = baseX + cursor.value
                    if (!cursor.nextNumber()) continue@loop
                    val y = baseY + cursor.value
                    arcTo(
                        sink, scale,
                        curX, curY, rx, ry, rotation,
                        largeArc == 1, sweep == 1,
                        x, y,
                    )
                    curX = x
                    curY = y
                }

                'Z', 'z' -> {
                    sink.close()
                    // Текущая точка возвращается в начало подконтура: `m`
                    // после `z` отсчитывается именно от неё.
                    curX = startX
                    curY = startY
                    command = NO_COMMAND
                }
            }
            previous = command
        }
    }

    // ------------------------------------------------------------------ дуги

    /**
     * Переводит эллиптическую дугу в кубические безье.
     *
     * [Path] дуги умеет только по прямоугольнику, а в SVG дуга задана
     * концом, радиусами и наклоном — привести одно к другому напрямую
     * нельзя. Стандартный путь (SVG 1.1, приложение F.6.5) — перейти от
     * записи «через концы» к записи «через центр», а дальше нарезать угол
     * кусками не больше четверти оборота: на такой дуге кубика повторяет
     * эллипс с точностью до долей пикселя.
     */
    private fun arcTo(
        sink: PathSink,
        scale: Float,
        x0: Float,
        y0: Float,
        radiusX: Float,
        radiusY: Float,
        rotationDeg: Float,
        largeArc: Boolean,
        sweep: Boolean,
        x: Float,
        y: Float,
    ) {
        // Спецификация: совпали концы — дуги нет вовсе. Без этой проверки
        // ниже получилось бы деление на ноль.
        if (x0 == x && y0 == y) return

        var rx = abs(radiusX.toDouble())
        var ry = abs(radiusY.toDouble())
        // Вырожденный эллипс спецификация велит рисовать прямой, а не считать
        // ошибкой: так ведут себя и браузеры.
        if (rx < EPSILON || ry < EPSILON) {
            sink.lineTo(x * scale, y * scale)
            return
        }

        val phi = rotationDeg.toDouble() * PI / 180.0
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)

        val dx = (x0 - x) / 2.0
        val dy = (y0 - y) / 2.0
        val xp = cosPhi * dx + sinPhi * dy
        val yp = -sinPhi * dx + cosPhi * dy

        // Радиусы, которых не хватает на такую хорду, спецификация велит
        // раздуть до минимально достаточных, а не отбрасывать дугу.
        val lambda = xp * xp / (rx * rx) + yp * yp / (ry * ry)
        if (lambda > 1.0) {
            val k = sqrt(lambda)
            rx *= k
            ry *= k
        }

        val rx2 = rx * rx
        val ry2 = ry * ry
        val denominator = rx2 * yp * yp + ry2 * xp * xp
        val numerator = rx2 * ry2 - denominator
        // Ровно на полуокружности (lambda == 1) округление загоняет
        // подкоренное выражение в микроскопический минус.
        var coef = sqrt((numerator / denominator).coerceAtLeast(0.0))
        if (largeArc == sweep) coef = -coef

        val cxp = coef * rx * yp / ry
        val cyp = -coef * ry * xp / rx
        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) / 2.0
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) / 2.0

        val ux = (xp - cxp) / rx
        val uy = (yp - cyp) / ry
        val vx = (-xp - cxp) / rx
        val vy = (-yp - cyp) / ry

        var theta = atan2(uy, ux)
        var delta = atan2(vy, vx) - theta
        // Флаг направления решает, идём мы коротким путём или длинным.
        if (!sweep && delta > 0.0) delta -= 2.0 * PI
        if (sweep && delta < 0.0) delta += 2.0 * PI

        val segments = ceil(abs(delta) / QUARTER_TURN - EPSILON).toInt().coerceAtLeast(1)
        val step = delta / segments
        // Длина касательных, при которой кубика ложится на дугу: классическое
        // 4/3 * tan(угол/4), дающее на четверти оборота знакомые 0.5523.
        val tangent = 4.0 / 3.0 * tan(step / 4.0)

        var px = cx + rx * cos(theta) * cosPhi - ry * sin(theta) * sinPhi
        var py = cy + rx * cos(theta) * sinPhi + ry * sin(theta) * cosPhi
        var dxdt = -rx * sin(theta) * cosPhi - ry * cos(theta) * sinPhi
        var dydt = -rx * sin(theta) * sinPhi + ry * cos(theta) * cosPhi

        for (segment in 0 until segments) {
            val next = theta + step
            val cosNext = cos(next)
            val sinNext = sin(next)
            val nx = cx + rx * cosNext * cosPhi - ry * sinNext * sinPhi
            val ny = cy + rx * cosNext * sinPhi + ry * sinNext * cosPhi
            val ndx = -rx * sinNext * cosPhi - ry * cosNext * sinPhi
            val ndy = -rx * sinNext * sinPhi + ry * cosNext * cosPhi

            // Последнюю точку берём заявленную, а не вычисленную: копившаяся
            // по сегментам ошибка оставляет между подконтурами волосяную щель.
            val last = segment == segments - 1
            val endX = if (last) x.toDouble() else nx
            val endY = if (last) y.toDouble() else ny

            sink.cubicTo(
                ((px + tangent * dxdt) * scale).toFloat(),
                ((py + tangent * dydt) * scale).toFloat(),
                ((nx - tangent * ndx) * scale).toFloat(),
                ((ny - tangent * ndy) * scale).toFloat(),
                (endX * scale).toFloat(),
                (endY * scale).toFloat(),
            )

            theta = next
            px = nx
            py = ny
            dxdt = ndx
            dydt = ndy
        }
    }

    // -------------------------------------------------------------- служебное

    /**
     * Курсор по строке с данными.
     *
     * Отдельный класс, а не пара локальных переменных: разбор числа обязан
     * вернуть и значение, и новую позицию, а возвращать пару без аллокации
     * иначе нельзя. Заодно грамматику чисел получается проверить тестами
     * в отрыве от команд.
     */
    internal class Cursor(private val data: String) {

        var index = 0
            private set

        /** Значение последнего успешного [nextNumber]. */
        var value = 0f
            private set

        val isAtEnd: Boolean get() = index >= data.length

        fun peek(): Char = if (index < data.length) data[index] else '\u0000'

        fun advance() {
            index++
        }

        /** Пробелы и запятые между аргументами взаимозаменяемы и необязательны. */
        fun skipSeparators() {
            while (index < data.length) {
                val c = data[index]
                if (c != ' ' && c != ',' && c != '\t' && c != '\n' && c != '\r' && c != '\u000C') {
                    break
                }
                index++
            }
        }

        /**
         * Читает одно число в [value].
         *
         * Мантисса копится в `Long`, а не в `Float`: `Float` теряет точность
         * уже на седьмой значащей цифре, а данные иконок сплошь и рядом
         * содержат шесть знаков после запятой, и накопленная ошибка вылезает
         * заметным сдвигом контура.
         *
         * @return false, если числа впереди нет. Курсор при этом либо стоит
         *         на месте (впереди команда или мусор — разбираться с ними
         *         вызывающему), либо съел заведомо битый огрызок вроде `-.`,
         *         и тогда разбор гарантированно продвинулся вперёд.
         */
        fun nextNumber(): Boolean {
            skipSeparators()
            val length = data.length
            if (index >= length) return false

            var negative = false
            val first = data[index]
            if (first == '+' || first == '-') {
                negative = first == '-'
                index++
            }

            var mantissa = 0L
            var digits = 0
            var exponent = 0

            while (index < length) {
                val c = data[index]
                if (c < '0' || c > '9') break
                if (mantissa < MANTISSA_LIMIT) {
                    mantissa = mantissa * 10L + (c - '0')
                } else {
                    // Цифра за пределами точности: держим порядок величины,
                    // саму цифру отбрасываем.
                    exponent++
                }
                digits++
                index++
            }

            if (index < length && data[index] == '.') {
                index++
                while (index < length) {
                    val c = data[index]
                    if (c < '0' || c > '9') break
                    if (mantissa < MANTISSA_LIMIT) {
                        mantissa = mantissa * 10L + (c - '0')
                        exponent--
                    }
                    digits++
                    index++
                }
            }

            if (digits == 0) return false

            if (index < length && (data[index] == 'e' || data[index] == 'E')) {
                val mark = index
                index++
                var negativeExponent = false
                if (index < length && (data[index] == '+' || data[index] == '-')) {
                    negativeExponent = data[index] == '-'
                    index++
                }
                var exponentDigits = 0
                var written = 0
                while (index < length) {
                    val c = data[index]
                    if (c < '0' || c > '9') break
                    if (written < EXPONENT_LIMIT) written = written * 10 + (c - '0')
                    exponentDigits++
                    index++
                }
                if (exponentDigits == 0) {
                    // `12e` или `12e-`: буква к числу не относится — откат,
                    // иначе следующая команда осталась бы не разобранной.
                    index = mark
                } else {
                    exponent += if (negativeExponent) -written else written
                }
            }

            var result = mantissa.toDouble()
            if (exponent != 0) result *= pow10(exponent)
            value = (if (negative) -result else result).toFloat()
            return true
        }

        /**
         * Читает флаг дуги — ровно один символ `0` или `1`.
         *
         * По грамматике SVG флаг занимает один символ и разделителя после
         * себя не требует, поэтому `0 011 1` — это флаг, флаг и координата,
         * а вовсе не «ноль и одиннадцать».
         *
         * @return 0, 1 или -1, если флага впереди нет
         */
        fun nextFlag(): Int {
            skipSeparators()
            if (index >= data.length) return -1
            return when (data[index]) {
                '0' -> {
                    index++
                    0
                }
                '1' -> {
                    index++
                    1
                }
                else -> -1
            }
        }

        private companion object {
            /** Дальше цифры в мантиссе на `Float` всё равно не влияют. */
            const val MANTISSA_LIMIT = 1_000_000_000_000_000L

            /** Порядок больше этого уже гарантированно даёт 0 или бесконечность. */
            const val EXPONENT_LIMIT = 1000

            val POWERS = DoubleArray(19) { Math.pow(10.0, it.toDouble()) }

            fun pow10(exponent: Int): Double = when {
                exponent in 0..18 -> POWERS[exponent]
                exponent in -18..-1 -> 1.0 / POWERS[-exponent]
                else -> Math.pow(10.0, exponent.toDouble())
            }
        }
    }

    /**
     * Обёртка [Path] под [PathSink].
     *
     * Живёт одна на весь парсер и держит цель только на время разбора:
     * иначе объект висел бы в поле и не давал собрать чужой контур.
     */
    private class PathTarget : PathSink {

        var path: Path? = null

        override fun moveTo(x: Float, y: Float) {
            path?.moveTo(x, y)
        }

        override fun lineTo(x: Float, y: Float) {
            path?.lineTo(x, y)
        }

        override fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) {
            path?.quadTo(x1, y1, x2, y2)
        }

        override fun cubicTo(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float,
        ) {
            path?.cubicTo(x1, y1, x2, y2, x3, y3)
        }

        override fun close() {
            path?.close()
        }
    }

    private val pathTarget = PathTarget()

    /** Команды ещё не было: до первой буквы повторять нечего. */
    private const val NO_COMMAND = '\u0000'

    private const val QUARTER_TURN = PI / 2.0

    private const val EPSILON = 1e-9

    private fun isCommand(c: Char): Boolean = when (c) {
        'M', 'm', 'L', 'l', 'H', 'h', 'V', 'v',
        'C', 'c', 'S', 's', 'Q', 'q', 'T', 't',
        'A', 'a', 'Z', 'z',
        -> true

        else -> false
    }

    private fun isNumberStart(c: Char): Boolean =
        c in '0'..'9' || c == '.' || c == '-' || c == '+'

    private fun isCubic(c: Char): Boolean = c == 'C' || c == 'c' || c == 'S' || c == 's'

    private fun isQuad(c: Char): Boolean = c == 'Q' || c == 'q' || c == 'T' || c == 't'
}
