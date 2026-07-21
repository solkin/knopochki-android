package com.tomclaw.knopochki.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.tomclaw.knopochki.core.ClassNames
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Shape

/** Как вписать картинку в отведённое место. */
enum class ImageScale {
    /** Целиком внутри, с полями по одной оси. Как `fitCenter` у `ImageView`. */
    FIT,

    /** Заполнить, лишнее обрезать по центру. Как `centerCrop`. */
    CROP,

    /** Растянуть по обеим осям, пропорции не беречь. Как `fitXY`. */
    STRETCH,
}

/**
 * Растровая картинка.
 *
 * Свой узел, а не `Drawable`: движок рисует всё в один `Canvas`, и растру
 * место там же, где иконкам и тексту. Масштаб и обрезку считает [Matrix],
 * скругление — отсечение по форме, ровно как у карточек. По умолчанию узел
 * принимает размер картинки; в `EXACTLY` подчиняется приказу и вписывает
 * содержимое выбранным режимом.
 *
 * Декодирование — забота вызывающего: узел рисует уже готовый [Bitmap] и
 * своей памятью на него не претендует. Так же поступает и `ImageView`.
 * Присвоение нового битмапа само просит перемер и перерисовку — картинку
 * можно догрузить асинхронно и просто положить сюда.
 */
class Image(
    bitmap: Bitmap? = null,
    private val scale: ImageScale = ImageScale.FIT,
    private val cornerToken: Float = Shape.NONE,
    private val label: CharSequence? = null,
) : Node() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val clip = Path()

    /** Матрица и угол пересобираются на укладке, а не на кадре: в прокрутке
     *  `draw` зовётся каждый кадр, а зависят они лишь от границ и битмапа. */
    private val matrix = Matrix()
    private var cornerPx = 0f
    private var host: UiContext? = null

    var bitmap: Bitmap? = bitmap
        set(value) {
            if (field === value) return
            field = value
            // Размер узла может зависеть от картинки — просим полный круг.
            host?.requestLayout()
            host?.invalidate()
        }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val bmp = bitmap
        setMeasured(
            sizeFor(widthSpec, bmp?.width ?: 0),
            sizeFor(heightSpec, bmp?.height ?: 0),
        )
    }

    private fun sizeFor(spec: Int, intrinsic: Int): Int = when (View.MeasureSpec.getMode(spec)) {
        View.MeasureSpec.EXACTLY -> View.MeasureSpec.getSize(spec)
        View.MeasureSpec.AT_MOST -> minOf(View.MeasureSpec.getSize(spec), intrinsic)
        else -> intrinsic
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        bounds.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        val ui = host ?: return
        cornerPx = Shape.resolve(cornerToken, bounds.height(), ui.density)
        updateMatrix()
    }

    private fun updateMatrix() {
        val bmp = bitmap ?: return
        if (bmp.width == 0 || bmp.height == 0) return
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        matrix.reset()
        if (scale == ImageScale.STRETCH) {
            matrix.setScale(bounds.width() / bw, bounds.height() / bh)
        } else {
            // FIT вписывает целиком (меньший коэффициент), CROP заполняет
            // (больший) и режет лишнее; и то и другое центрируется.
            val factor = if (scale == ImageScale.CROP) {
                maxOf(bounds.width() / bw, bounds.height() / bh)
            } else {
                minOf(bounds.width() / bw, bounds.height() / bh)
            }
            matrix.setScale(factor, factor)
            matrix.postTranslate(
                (bounds.width() - bw * factor) / 2f,
                (bounds.height() - bh * factor) / 2f,
            )
        }
        matrix.postTranslate(bounds.left, bounds.top)
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val bmp = bitmap ?: return
        if (bmp.width == 0 || bmp.height == 0 || bounds.isEmpty) return

        val save = canvas.save()
        if (cornerPx > 0f) {
            clip.reset()
            clip.addRoundRect(bounds, cornerPx, cornerPx, Path.Direction.CW)
            canvas.clipPath(clip)
        } else {
            canvas.clipRect(bounds)
        }
        canvas.drawBitmap(bmp, matrix, paint)
        canvas.restoreToCount(save)
    }

    /** Смысловую картинку озвучиваем, декоративную (без подписи) — пропускаем. */
    override val accessibilityLabel: CharSequence? get() = label

    override val accessibilityClassName: String get() = ClassNames.IMAGE
}
