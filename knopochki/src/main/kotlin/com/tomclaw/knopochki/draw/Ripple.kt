package com.tomclaw.knopochki.draw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.animation.AnimationUtils
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import kotlin.math.hypot

/**
 * Ripple — фирменный отклик на касание.
 *
 * Собран по действующей модели платформы (`STYLE_PATTERNED`, включён
 * начиная с Android 12), а не по прежней сплошной. Разница видна сразу:
 *
 * - **Слой один.** Подложку во всю форму `RippleDrawable` заводит только
 *   под наведение мышью и фокус, а под палец — никогда. Две одновременно
 *   дают подсветку с рябью поверх, которой в системе не бывает.
 * - **Край мягкий.** Пятно не круг с обрезанной кромкой, а размывка:
 *   плотность держится до половины радиуса и сходит на нет к полутора.
 *   Оттого отклик и читается как всплеск, а не как заливка.
 * - **Всё считает один прогресс.** Нажатие гонит его от нуля до половины,
 *   отпускание — от половины до единицы, и радиус, снос центра и
 *   прозрачность висят на нём же.
 *
 * Из-за половины прогресса удержание выглядит не так, как ожидалось бы:
 * волна не дорастает до краёв и не гаснет, а замирает — и стоит, пока
 * держат палец. Отпускание доводит её до конца.
 *
 * Числа сняты с `RippleAnimationSession` и шейдера `RippleShader`; сверка
 * на устройстве совпала до десятых долей процента плотности.
 *
 * Один экземпляр на компонент; на кадр не аллоцирует.
 */
class Ripple {

    private var startTime = 0L

    /** Момент начала ухода; 0 — пока держат палец. */
    private var exitTime = 0L
    private var held = false
    private var active = false

    private var touchX = 0f
    private var touchY = 0f
    private var centerX = 0f
    private var centerY = 0f

    /** Нормаль размывки: половина диагонали, растянутая множителем платформы. */
    private var maxRadius = 0f

    private val matrix = Matrix()

    /**
     * Профиль размывки в белом и единичном радиусе.
     *
     * Цвет накладывается фильтром, а размер — матрицей, поэтому градиент
     * строится ровно один раз за всю жизнь узла: пересобирать его на кадр
     * значило бы аллоцировать на каждый кадр отклика.
     */
    private val gradient = RadialGradient(
        0f, 0f, 1f, EDGE_ALPHA, EDGE_STOPS, Shader.TileMode.CLAMP,
    )

    private var filter: PorterDuffColorFilter? = null
    private var filterColor = 0

    private val clip = Path()
    private var clipL = Float.NaN
    private var clipT = Float.NaN
    private var clipR = Float.NaN
    private var clipB = Float.NaN
    private var clipCorner = Float.NaN

    val isActive: Boolean get() = active

    /**
     * @param bounds форма, которой волна обрезается; она же задаёт радиус.
     *
     * Область отклика бывает уже области попадания пальцем: у пункта нижней
     * навигации волна живёт в пилюле 64×32dp, а нажимается вся ячейка вместе
     * с подписью. Точку нажатия поэтому загоняем внутрь формы — снос центра
     * к середине довершит остальное.
     */
    fun press(x: Float, y: Float, bounds: RectF) {
        centerX = bounds.centerX()
        centerY = bounds.centerY()
        touchX = x.coerceIn(bounds.left, bounds.right)
        touchY = y.coerceIn(bounds.top, bounds.bottom)
        maxRadius = hypot(bounds.width() / 2f, bounds.height() / 2f) * RADIUS_SCALE
        startTime = AnimationUtils.currentAnimationTimeMillis()
        exitTime = 0L
        held = true
        active = true
    }

    fun release() {
        if (!active || !held) return
        held = false
        // Уход не начинается, пока не доиграл приход: короткий тап платформа
        // всё равно показывает целиком, иначе отклик едва мелькает.
        val now = AnimationUtils.currentAnimationTimeMillis()
        exitTime = maxOf(now, startTime + ENTER_MS)
    }

    /**
     * Палец ушёл с компонента или жест забрали.
     *
     * Отклик при этом не срезается, а уходит тем же путём, что и после
     * отпускания: платформа снимает нажатие обоими случаями через один
     * `setPressed(false)`, и другого выхода у неё просто нет. Обрубленная
     * на полукадре подсветка читается как сбой отрисовки, а не как
     * отменённое нажатие.
     */
    fun cancel() = release()

    /**
     * Узел уходит в переиспользование: гасим отклик мгновенно.
     *
     * Не то же самое, что [cancel]. Там палец ушёл с живого узла, и
     * затухание — правильное поведение платформы. Здесь узел вот-вот
     * достанется другой строке, и доигрывающая волна выехала бы уже в
     * ней: при быстрой прокрутке это выглядит как вспышка на строке,
     * которой никто не касался.
     */
    fun reset() {
        active = false
        held = false
    }

    /** @return true, если нужен ещё кадр. */
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        cornerPx: Float,
        contentColor: Int,
        paint: Paint,
    ): Boolean {
        if (!active) return false
        val now = AnimationUtils.currentAnimationTimeMillis()
        val progress = progressAt(now)
        if (progress >= 1f) {
            active = false
            return false
        }

        // Проявление за первые тринадцать сотых прогресса, угасание — с
        // четырёх десятых до конца. На удержании они дают ровно 0.833.
        val fadeIn = (progress / FADE_IN_END).coerceIn(0f, 1f)
        val fadeOut = ((progress - FADE_OUT_START) / (1f - FADE_OUT_START)).coerceIn(0f, 1f)
        val fade = minOf(fadeIn, 1f - fadeOut)

        val radius = maxRadius * progress * EDGE_SPAN
        if (fade > 0f && radius > 0f) {
            // Центр съезжает от пальца к середине за первую половину хода —
            // к концу прихода волна уже симметрична форме.
            val drift = (progress * DRIFT_RATE).coerceAtMost(1f)
            val cx = touchX + (centerX - touchX) * drift
            val cy = touchY + (centerY - touchY) * drift

            updateClip(bounds, cornerPx)
            val save = canvas.save()
            canvas.clipPath(clip)

            matrix.setScale(radius, radius)
            matrix.postTranslate(cx, cy)
            gradient.setLocalMatrix(matrix)

            val opaque = contentColor or ALPHA_MASK
            if (filter == null || filterColor != opaque) {
                filter = PorterDuffColorFilter(opaque, PorterDuff.Mode.SRC_IN)
                filterColor = opaque
            }

            paint.reset()
            paint.isAntiAlias = true
            paint.shader = gradient
            paint.colorFilter = filter
            paint.alpha = (StateLayer.PRESSED * fade * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, radius, paint)

            // Кисть общая на весь движок — оставлять на ней шейдер нельзя.
            paint.shader = null
            paint.colorFilter = null
            canvas.restoreToCount(save)
        }

        // Пока держат палец и приход уже доигран, меняться нечему: кадры
        // просить незачем, отпускание разбудит перерисовку само.
        return !(held && now - startTime >= ENTER_MS)
    }

    /** Доля хода: 0 — отклика нет, 0.5 — палец держат, 1 — волна ушла. */
    private fun progressAt(now: Long): Float {
        val entered = ENTER_CURVE.getInterpolation(
            ((now - startTime).toFloat() / ENTER_MS).coerceIn(0f, 1f)
        ) * HOLD_PROGRESS
        if (exitTime == 0L || now < exitTime) return entered
        val exit = ((now - exitTime).toFloat() / EXIT_MS).coerceIn(0f, 1f)
        return HOLD_PROGRESS + (1f - HOLD_PROGRESS) * exit
    }

    private fun updateClip(bounds: RectF, cornerPx: Float) {
        if (bounds.left == clipL && bounds.top == clipT &&
            bounds.right == clipR && bounds.bottom == clipB && cornerPx == clipCorner
        ) {
            return
        }
        clip.reset()
        clip.addRoundRect(bounds, cornerPx, cornerPx, Path.Direction.CW)
        clipL = bounds.left
        clipT = bounds.top
        clipR = bounds.right
        clipB = bounds.bottom
        clipCorner = cornerPx
    }

    private companion object {
        /** `RippleAnimationSession.ENTER_ANIM_DURATION` и `EXIT_ANIM_DURATION`. */
        const val ENTER_MS = 450L
        const val EXIT_MS = 375L

        /** Приход доводит прогресс только до половины — остальное за уходом. */
        const val HOLD_PROGRESS = 0.5f

        /** Пороги из шейдера: `subProgress(0, .13)` и `subProgress(.4, 1)`. */
        const val FADE_IN_END = 0.13f
        const val FADE_OUT_START = 0.4f

        /** `mix(touch, origin, saturate(progress * 2))`. */
        const val DRIFT_RATE = 2f

        /** `RippleShader.setRadius`: `in_maxRadius = radius * 2.3`. */
        const val RADIUS_SCALE = 2.3f

        /**
         * Размывка идёт от половины нормали до полутора, поэтому рисуемый
         * круг в полтора раза шире её самой.
         */
        const val EDGE_SPAN = 1.5f

        const val ALPHA_MASK = 0xFF000000.toInt()

        val ENTER_CURVE: Interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)

        /**
         * `1 - smoothstep(.5, 1.5, d / radius)`, снятая по точкам.
         *
         * Аналитической кривой у [RadialGradient] нет, поэтому сглаживание
         * задаётся остановками: до трети радиуса плотность полная, дальше
         * сходит на нет. Десяти точек хватает — полос на градиенте не видно.
         */
        val EDGE_STOPS = floatArrayOf(
            0f, 0.333f, 0.417f, 0.5f, 0.583f, 0.667f, 0.75f, 0.833f, 0.917f, 1f,
        )
        val EDGE_ALPHA = intArrayOf(
            Color.WHITE,
            Color.WHITE,
            0xF4FFFFFF.toInt(),
            0xD7FFFFFF.toInt(),
            0xAEFFFFFF.toInt(),
            0x80FFFFFF.toInt(),
            0x51FFFFFF.toInt(),
            0x28FFFFFF.toInt(),
            0x0BFFFFFF.toInt(),
            0x00FFFFFF,
        )
    }
}
