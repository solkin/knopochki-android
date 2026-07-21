package com.tomclaw.knopochki.draw

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Тени под приподнятыми поверхностями.
 *
 * Размытие — операция программная, поэтому силуэт размывается один раз в
 * небольшой битмап, а дальше растягивается кусками: стоимость не зависит
 * от размера поверхности. По духу это тот же кэш, что `DrawUtil.drawShadow`
 * в TCUILite, только размытие делает [BlurMaskFilter].
 *
 * Две вещи, на которых легко ошибиться и на которых я ошибся:
 *
 * 1. **Прямой участок между дугами должен быть длиннее радиуса размытия.**
 *    Если делать патч квадратным со стороной `2*(радиус+поле)`, между
 *    дугами остаётся всего пара пикселей. Размытие тянет туда обе дуги
 *    сразу, центральная полоска выходит темнее настоящей прямой кромки —
 *    и, растянутая на всю середину, даёт тёмное пятно со швами у торцов.
 *    Поэтому по каждой оси закладывается прямой прогон длиной [pad].
 *
 * 2. **У таблетки нет прямого вертикального участка вовсе:** её радиус
 *    равен половине высоты. Резать такую ось на три части нечем, поэтому
 *    оси нарезаются независимо — неподходящая остаётся в масштабе 1:1.
 *
 * Силуэт всегда чёрный; цвет и прозрачность накладываются фильтром на
 * отрисовке, поэтому ключ кэша не зависит от палитры и морфинг темы не
 * заставляет пересобирать патчи каждый кадр.
 */
object ShadowCache {

    private const val MAX_ENTRIES = 24

    /** Ширина растягиваемой полоски. Не 1px: билинейная фильтрация её выцветает. */
    private const val CENTER = 4

    private val cache = object : LruCache<Long, Bitmap>(MAX_ENTRIES) {
        override fun entryRemoved(evicted: Boolean, key: Long, old: Bitmap, new: Bitmap?) {
            if (evicted) old.recycle()
        }
    }

    private val src = Rect()
    private val dst = RectF()

    /**
     * Границы нарезки: не больше четырёх на ось. Переиспользуются, как [src]
     * и [dst] рядом. Всё это UI-поток — тень рисуется только из кадра.
     */
    private val sx = IntArray(4)
    private val sy = IntArray(4)
    private val dx = FloatArray(4)
    private val dy = FloatArray(4)

    private var filterColor = 0
    private var filter: PorterDuffColorFilter? = null

    /**
     * @param blurPx размытие в терминах CSS `box-shadow`
     * @param spreadPx насколько раздуть силуэт до размытия
     * @param offsetY смещение вниз
     */
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        cornerPx: Float,
        blurPx: Float,
        spreadPx: Float,
        offsetY: Float,
        shadowColor: Int,
        paint: Paint,
    ) {
        val alpha = Color.alpha(shadowColor)
        if (blurPx <= 0f || alpha == 0) return

        val spread = spreadPx.roundToInt()
        val corner = (cornerPx + spread).roundToInt().coerceAtLeast(0)
        val pad = ceil(blurPx * 1.5f).toInt() + 1
        // поле под размытие + дуга + прямой прогон
        val edge = pad + corner + pad

        val left = Math.round(bounds.left - spread - pad)
        val top = Math.round(bounds.top - spread - pad + offsetY)
        val right = Math.round(bounds.right + spread + pad)
        val bottom = Math.round(bounds.bottom + spread + pad + offsetY)

        val dstWidth = right - left
        val dstHeight = bottom - top
        if (dstWidth <= 0 || dstHeight <= 0) return

        val sliceable = 2 * edge + CENTER
        val sliceX = dstWidth >= sliceable
        val sliceY = dstHeight >= sliceable
        val patchWidth = if (sliceX) sliceable else dstWidth
        val patchHeight = if (sliceY) sliceable else dstHeight

        val patch = patchFor(patchWidth, patchHeight, corner, pad, blurPx) ?: return

        paint.reset()
        paint.isFilterBitmap = true
        paint.alpha = alpha
        paint.colorFilter = filterFor(shadowColor)

        // Границы нарезки пишутся в готовые массивы, а не собираются заново.
        // Тень рисуется двумя слоями на каждую приподнятую поверхность, то
        // есть восемь массивов на виджет на кадр — при неизменной геометрии
        // всё это были бы одни и те же числа.
        val cols: Int
        if (sliceX) {
            sx[0] = 0; sx[1] = edge; sx[2] = edge + CENTER; sx[3] = patchWidth
            dx[0] = left.toFloat(); dx[1] = (left + edge).toFloat()
            dx[2] = (right - edge).toFloat(); dx[3] = right.toFloat()
            cols = 4
        } else {
            sx[0] = 0; sx[1] = patchWidth
            dx[0] = left.toFloat(); dx[1] = right.toFloat()
            cols = 2
        }
        val rows: Int
        if (sliceY) {
            sy[0] = 0; sy[1] = edge; sy[2] = edge + CENTER; sy[3] = patchHeight
            dy[0] = top.toFloat(); dy[1] = (top + edge).toFloat()
            dy[2] = (bottom - edge).toFloat(); dy[3] = bottom.toFloat()
            rows = 4
        } else {
            sy[0] = 0; sy[1] = patchHeight
            dy[0] = top.toFloat(); dy[1] = bottom.toFloat()
            rows = 2
        }

        for (row in 0 until rows - 1) {
            for (col in 0 until cols - 1) {
                if (dx[col] >= dx[col + 1] || dy[row] >= dy[row + 1]) continue
                src.set(sx[col], sy[row], sx[col + 1], sy[row + 1])
                dst.set(dx[col], dy[row], dx[col + 1], dy[row + 1])
                canvas.drawBitmap(patch, src, dst, paint)
            }
        }
        paint.colorFilter = null
    }

    private fun filterFor(color: Int): PorterDuffColorFilter {
        val opaque = color or 0xFF000000.toInt()
        val cached = filter
        if (cached != null && filterColor == opaque) return cached
        val created = PorterDuffColorFilter(opaque, PorterDuff.Mode.SRC_IN)
        filterColor = opaque
        filter = created
        return created
    }

    private fun patchFor(
        width: Int,
        height: Int,
        corner: Int,
        pad: Int,
        blurPx: Float,
    ): Bitmap? {
        if (width <= 2 * pad || height <= 2 * pad) return null
        val key = key(width, height, corner, blurPx.roundToInt())
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            maskFilter = BlurMaskFilter(maskRadius(blurPx), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRoundRect(
            pad.toFloat(), pad.toFloat(),
            (width - pad).toFloat(), (height - pad).toFloat(),
            corner.toFloat(), corner.toFloat(),
            paint,
        )
        cache.put(key, bitmap)
        return bitmap
    }

    /**
     * CSS `blur-radius b` — это гауссиана с sigma = b/2, а [BlurMaskFilter]
     * понимает радиус, для которого sigma = r * 0.57735 + 0.5. Без пересчёта
     * тень выходит примерно на треть шире эталона и читается как ореол.
     */
    private fun maskRadius(cssBlur: Float): Float =
        ((cssBlur / 2f - 0.5f) / 0.57735f).coerceAtLeast(0.5f)

    private fun key(width: Int, height: Int, corner: Int, blur: Int): Long =
        (width.toLong() and 0x1FFF) or
            ((height.toLong() and 0x1FFF) shl 13) or
            ((corner.toLong() and 0xFFF) shl 26) or
            ((blur.toLong() and 0xFF) shl 38)

    fun clear() = cache.evictAll()
}
