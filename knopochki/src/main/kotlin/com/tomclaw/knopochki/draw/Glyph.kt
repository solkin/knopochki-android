package com.tomclaw.knopochki.draw

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import java.util.concurrent.atomic.AtomicInteger

/**
 * Векторная иконка: контур в координатах квадратного вьюпорта.
 *
 * Иконка — это строка, а не ресурс, и в этом весь смысл. `VectorDrawable`
 * тянет за собой ресурсную систему, от которой движок как раз и отказался,
 * а строку можно положить в скин, прислать по сети или собрать в коде.
 * Двадцать четыре единицы вьюпорта — сетка Material Symbols; своя иконка
 * может объявить любую другую, лишь бы контур в неё укладывался.
 *
 * Объект неизменяемый и заведомо разделяемый: одна и та же иконка спокойно
 * стоит в полусотне узлов, разбирается один раз и живёт в [GlyphCache].
 *
 * Называется глифом, а не иконкой, потому что имя `Icon` занято узлом,
 * который его рисует: узлы движка идут без суффикса, и `Icon` — это то,
 * что стоит в дереве. Здесь же лежит само описание контура. Compose
 * разводит эту пару так же: композабл `Icon` и значение `ImageVector`.
 */
class Glyph(val pathData: String, val viewportSize: Float = 24f) {

    /**
     * Номер экземпляра — старшая половина ключа кэша.
     *
     * Не `hashCode` строки: разные иконки с одинаковым контуром совпали бы
     * ключами, а `identityHashCode` не гарантирует уникальности вовсе.
     * Счётчик и то и другое закрывает даром.
     */
    internal val id: Int = COUNTER.getAndIncrement()

    private companion object {
        val COUNTER = AtomicInteger()
    }
}

/**
 * Кэш разобранных контуров.
 *
 * Разбор строки — работа не для кадра: набор иконок на экране означал бы
 * десятки тысяч арифметических операций шестьдесят раз в секунду. Поэтому
 * контур разбирается один раз на пару «иконка + размер в пикселях» и
 * дальше только рисуется.
 *
 * Ключ — упакованный `Long`, а не строка: склейка `id + "@" + size` давала
 * бы по строке на каждое обращение, то есть ровно тот мусор, ради борьбы
 * с которым кэш и заводился.
 */
object GlyphCache {

    /**
     * Экранов с полусотней разных иконок не бывает, а каждая ещё и живёт в
     * двух-трёх размерах — сотни хватает с запасом.
     */
    private const val MAX_ENTRIES = 128

    private val cache = LruCache<Long, Path>(MAX_ENTRIES)

    /**
     * Готовый контур, отмасштабированный под [sizePx] и с началом координат
     * в левом верхнем углу иконки.
     *
     * Узлам, которые рисуются каждый кадр, стоит взять контур один раз на
     * разметке и держать у себя: обращение сюда упаковывает ключ в
     * `java.lang.Long`, а это аллокация — в `draw()` ей не место.
     */
    fun path(icon: Glyph, sizePx: Float): Path {
        val key = key(icon, sizePx)
        cache.get(key)?.let { return it }

        val path = Path()
        // Вьюпорт нулевой или отрицательный — данные битые; пустой контур
        // не нарисует ничего, и это лучше, чем деление на ноль и бесконечные
        // координаты, от которых Skia спотыкается.
        if (icon.viewportSize > 0f) {
            PathParser.parse(icon.pathData, path, sizePx / icon.viewportSize)
        }
        cache.put(key, path)
        return path
    }

    /**
     * Рисует иконку левым верхним углом в ([left], [top]).
     *
     * @param paint общая кисть — сбрасывается на месте, держать её через
     *              вызов нельзя, как и любую кисть из [com.tomclaw.knopochki.core.UiContext]
     */
    fun draw(
        canvas: Canvas,
        icon: Glyph,
        left: Float,
        top: Float,
        sizePx: Float,
        color: Int,
        paint: Paint,
    ) {
        if (sizePx <= 0f) return
        draw(canvas, path(icon, sizePx), left, top, color, paint)
    }

    /**
     * То же, но с уже добытым через [path] контуром.
     *
     * Вариант для узлов: контур берётся на разметке, а в кадре не остаётся
     * ни поиска по кэшу, ни упаковки ключа — ни одной аллокации.
     */
    fun draw(
        canvas: Canvas,
        path: Path,
        left: Float,
        top: Float,
        color: Int,
        paint: Paint,
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = color
        // Контур общий на всех, кто рисует иконку в этом размере, поэтому
        // сдвигает холст, а не сам себя: `Path.offset` испортил бы кэш.
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(save)
    }

    fun clear() = cache.evictAll()

    /**
     * Размер кладётся в ключ битами `Float`, а не округлённым до пикселя:
     * `dp()` при одной плотности всегда даёт одно и то же число, так что
     * промахов это не добавляет, зато иконка рисуется ровно того размера,
     * который запросили.
     */
    private fun key(icon: Glyph, sizePx: Float): Long =
        (icon.id.toLong() shl 32) or (sizePx.toRawBits().toLong() and 0xFFFFFFFFL)
}
