package com.tomclaw.knopochki.demo

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Animatable
import android.os.Bundle
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.widget.Progress
import com.tomclaw.knopochki.widget.ProgressStyle
import kotlin.math.cos
import kotlin.math.sin

/**
 * Замерочный стенд: штатный `ProgressBar` против нашего [Progress].
 *
 * Так же, как `ShadowCompareActivity` сверяет тени: рядом ставится
 * настоящий платформенный виджет и наш, а разница снимается не на глаз, а
 * числом. Каждый кадр обе пары перерисовываются в свои `Bitmap`, оттуда
 * вынимается геометрия индикатора — у линейного это границы полос в долях
 * ширины, у кругового углы начала и конца дуги — и уходит в logcat под
 * тегом `PROBE`. Дальше след разбирается скриптом и сравнивается фаза в
 * фазу.
 *
 * Обе анимации перезапускаются одним кадром, поэтому следы синхронны и
 * сравнимы напрямую, без подгонки сдвига.
 *
 * Экран временный, нужен только для сверки.
 */
class ExtrasProbeActivity : Activity() {

    private val probes = ArrayList<Probe>()
    private var startedAtMs = 0L
    private var synced = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.WHITE)
        root.setPadding(dp(24f), dp(48f), dp(24f), dp(24f))

        val barWidth = dp(280f)

        // --------------------------------------------------------- линейный
        val nativeLinear = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        nativeLinear.isIndeterminate = true
        nativeLinear.setPadding(0, 0, 0, 0)
        softwareLayer(nativeLinear)
        // Красный, чтобы полосу нельзя было спутать с дорожкой: дорожка у
        // платформы — тот же цвет, но с пониженной альфой.
        nativeLinear.indeterminateTintList = ColorStateList.valueOf(Color.RED)
        root.addView(nativeLinear, LinearLayout.LayoutParams(barWidth, dp(12f)).also {
            it.bottomMargin = dp(32f)
        })

        val oursLinear = NodeHost(this, Progress(ProgressStyle.LINEAR, indeterminate = true))
        root.addView(oursLinear, LinearLayout.LayoutParams(barWidth, dp(12f)).also {
            it.bottomMargin = dp(48f)
        })

        // --------------------------------------------------------- круговой
        val nativeCircular = ProgressBar(this)
        nativeCircular.setPadding(0, 0, 0, 0)
        softwareLayer(nativeCircular)
        nativeCircular.indeterminateTintList = ColorStateList.valueOf(Color.RED)
        root.addView(nativeCircular, LinearLayout.LayoutParams(dp(48f), dp(48f)).also {
            it.bottomMargin = dp(32f)
            it.gravity = Gravity.START
        })

        val oursCircular = NodeHost(this, Progress(ProgressStyle.CIRCULAR, indeterminate = true))
        root.addView(oursCircular, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        setContentView(root)

        probes += Probe("LN", nativeLinear, Color.RED, circular = false)
        probes += Probe("LO", oursLinear, oursLinear.ui[Role.PRIMARY], circular = false)
        probes += Probe("CN", nativeCircular, Color.RED, circular = true)
        probes += Probe("CO", oursCircular, oursCircular.ui[Role.PRIMARY], circular = true)

        Choreographer.getInstance().postFrameCallback(::onFrame)
    }

    /**
     * Загоняет платформенный виджет в программный слой.
     *
     * `AnimatedVectorDrawable` по умолчанию крутит свои аниматоры на
     * RenderThread, и в подставленный нами `Canvas` попадает застывший
     * снимок — след получается постоянным. На программном слое рисование
     * идёт обычным `Canvas`, и рисовалка сама переключается на аниматор
     * UI-потока (`fallbackOntoUI`), то есть в кадр попадает живое
     * состояние. Ключевые кадры и длительности при этом те же самые —
     * меняется только поток, который их проигрывает.
     */
    private fun softwareLayer(view: View) = view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)

    // ------------------------------------------------------------------ след

    private fun onFrame(frameTimeNanos: Long) {
        val now = frameTimeNanos / 1_000_000L
        if (startedAtMs == 0L) startedAtMs = now
        val sinceStart = now - startedAtMs

        if (!synced) {
            // Даём вёрстке устояться, потом перезапускаем обе анимации одним
            // кадром — с этого мгновения следы сопоставимы напрямую.
            if (sinceStart >= SETTLE_MS) {
                probes.forEach { restart(it.view) }
                synced = true
                startedAtMs = now
                Log.i(TAG, "sync")
            }
            Choreographer.getInstance().postFrameCallback(::onFrame)
            return
        }

        if (sinceStart > TRACE_MS) {
            Log.i(TAG, "done")
            return
        }

        val line = StringBuilder()
        line.append("t=").append(sinceStart)
        probes.forEach { probe ->
            line.append(' ').append(probe.name).append('=')
            probe.sample(line)
        }
        Log.i(TAG, line.toString())
        Choreographer.getInstance().postFrameCallback(::onFrame)
    }

    /** Перезапуск анимации: у платформы — через `Animatable`, у нас — флагом. */
    private fun restart(view: View) {
        when (view) {
            is ProgressBar -> (view.indeterminateDrawable as? Animatable)?.let {
                it.stop()
                it.start()
            }

            is NodeHost -> {
                view.node.indeterminate = false
                view.node.indeterminate = true
            }
        }
        view.invalidate()
    }

    // -------------------------------------------------------------- пробники

    private class Probe(
        val name: String,
        val view: View,
        val indicator: Int,
        val circular: Boolean,
    ) {
        private var bitmap: Bitmap? = null
        private var canvas: Canvas? = null

        /** Снимает кадр и дописывает в [out] границы индикатора. */
        fun sample(out: StringBuilder) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) {
                out.append('?')
                return
            }
            var target = bitmap
            if (target == null || target.width != w || target.height != h) {
                target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bitmap = target
                canvas = Canvas(target)
            }
            val c = canvas ?: return
            c.drawColor(Color.WHITE)
            view.draw(c)
            if (circular) sampleCircular(target, out) else sampleLinear(target, out)
        }

        private fun isIndicator(pixel: Int): Boolean {
            if (Color.alpha(pixel) < 128) return false
            val dr = Color.red(pixel) - Color.red(indicator)
            val dg = Color.green(pixel) - Color.green(indicator)
            val db = Color.blue(pixel) - Color.blue(indicator)
            return dr * dr + dg * dg + db * db < TOLERANCE
        }

        /**
         * Линейный: берём строку с наибольшим числом точек индикатора —
         * так не важно, на какой высоте внутри вьюхи платформа положила
         * дорожку, — и выписываем отрезки в долях ширины.
         */
        private fun sampleLinear(bitmap: Bitmap, out: StringBuilder) {
            val w = bitmap.width
            val h = bitmap.height
            var bestRow = h / 2
            var bestCount = -1
            for (y in 0 until h) {
                var count = 0
                for (x in 0 until w) if (isIndicator(bitmap.getPixel(x, y))) count++
                if (count > bestCount) {
                    bestCount = count
                    bestRow = y
                }
            }
            var runs = 0
            var x = 0
            while (x < w) {
                if (!isIndicator(bitmap.getPixel(x, bestRow))) {
                    x++
                    continue
                }
                val from = x
                while (x < w && isIndicator(bitmap.getPixel(x, bestRow))) x++
                if (runs > 0) out.append(',')
                out.append(fmt(from.toFloat() / w)).append(':').append(fmt(x.toFloat() / w))
                runs++
            }
            if (runs == 0) out.append('-')
        }

        /**
         * Круговой: по каждому лучу от центра ищем точку индикатора на любом
         * радиусе кольца — так не нужно знать толщину и радиус заранее, а
         * они у платформы и у нас разные. Угол считаем от двенадцати часов
         * по часовой стрелке, как задан путь у платформы.
         */
        private fun sampleCircular(bitmap: Bitmap, out: StringBuilder) {
            val w = bitmap.width
            val h = bitmap.height
            val cx = w / 2f
            val cy = h / 2f
            val outer = minOf(cx, cy)
            val hit = BooleanArray(360)
            for (a in 0 until 360) {
                val rad = Math.toRadians(a.toDouble() - 90.0)
                val dx = cos(rad).toFloat()
                val dy = sin(rad).toFloat()
                var r = outer * 0.3f
                while (r <= outer) {
                    val x = (cx + dx * r).toInt()
                    val y = (cy + dy * r).toInt()
                    if (x in 0 until w && y in 0 until h && isIndicator(bitmap.getPixel(x, y))) {
                        hit[a] = true
                        break
                    }
                    r += 0.5f
                }
            }
            // Начало дуги — там, где след прерывается: иначе отрезок,
            // переходящий через двенадцать часов, распался бы на два.
            var origin = -1
            for (a in 0 until 360) {
                if (hit[a] && !hit[(a + 359) % 360]) {
                    origin = a
                    break
                }
            }
            if (origin < 0) {
                out.append(if (hit[0]) "0:360" else "-")
                return
            }
            var runs = 0
            var i = 0
            while (i < 360) {
                val a = (origin + i) % 360
                if (!hit[a]) {
                    i++
                    continue
                }
                val from = i
                while (i < 360 && hit[(origin + i) % 360]) i++
                if (runs > 0) out.append(',')
                out.append(origin + from).append(':').append(origin + i)
                runs++
            }
            if (runs == 0) out.append('-')
        }

        private fun fmt(value: Float): String = String.format("%.4f", value)
    }

    // --------------------------------------------------------- хост для узла

    /** Минимальный хозяин одного узла: без вставок, фона и дерева доступности. */
    private class NodeHost(context: Context, val node: Progress) : View(context) {

        val ui = UiContext(context)

        init {
            ui.setPalette(Palette.BASELINE, dark = false)
            ui.onInvalidate = { invalidate() }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            node.measure(ui, widthMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                MeasureSpec.getSize(heightMeasureSpec),
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            node.layout(0, 0, r - l, b - t)
        }

        override fun onDraw(canvas: Canvas) {
            ui.needsFrame = false
            node.draw(canvas, ui)
            if (ui.needsFrame) postInvalidateOnAnimation()
        }
    }

    private companion object {
        const val TAG = "PROBE"

        /** Пока вёрстка не устоялась, замерять нечего. */
        const val SETTLE_MS = 700L

        /** Три цикла линейного и пять оборотов обрезки у кругового. */
        const val TRACE_MS = 7000L

        /** Квадрат допустимого расстояния по RGB — края сглажены. */
        const val TOLERANCE = 40 * 40
    }
}
