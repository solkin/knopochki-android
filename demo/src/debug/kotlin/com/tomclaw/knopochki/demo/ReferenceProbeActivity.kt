package com.tomclaw.knopochki.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.theme.Palette
import java.io.File

/**
 * Замерочный стенд: настоящие виджеты Material Components против наших узлов.
 *
 * Тот же приём, которым `ExtrasProbeActivity` сверяет индикаторы, а
 * `ShadowCompareActivity` — тени, только шире: здесь эталон и наш вариант
 * не сравниваются на глаз, а рендерятся в `Bitmap` и ложатся на диск парами
 * `ref_*.png` / `our_*.png`. Дальше их разбирает скрипт — границы контейнера,
 * толщина линий, базовая линия подписи и цвета берутся из пикселей, а не из
 * спецификации.
 *
 * Почему из пикселей. Спецификация Material описывает намерение, а на
 * экране оказывается то, что нарисовала библиотека: у неё свои округления
 * до пикселя, свои inset'ы у кнопок и свой `includeFontPadding`. Расхождение
 * в один-два пикселя спецификацией не ловится вовсе, а рядом на экране
 * видно сразу.
 *
 * **Снимок снимается только с живого виджета.** Отрисовать его сразу после
 * `measure`/`layout` не выйдет, и это не мелочь: половина вида компонента M3
 * возникает уже после присоединения к окну. Всплывшая подпись у заполненного
 * поля ставится из `onAttachedToWindow`, выбранный сегмент красится по
 * `drawableState`, у чипа применяется галочка. Снятый до этого кадр
 * показывает поле с подписью поверх значения — сверять по нему нечего.
 * Поэтому дерево сначала строится и выводится на экран, а снимки берутся
 * кадром позже.
 *
 * Библиотека Material подключена только к отладочной сборке демо
 * (`debugImplementation`) — ни в релизе демо, ни в самой Knopochki
 * зависимостей по-прежнему нет.
 *
 * Запуск:
 * ```
 * adb shell am start -n com.tomclaw.knopochki.demo/.ReferenceProbeActivity
 * adb shell run-as com.tomclaw.knopochki.demo ls files/probe
 * ```
 */
class ReferenceProbeActivity : AppCompatActivity() {

    private lateinit var ui: UiContext

    /** Куда складываются снимки. Чистится на каждом запуске — следы не копятся. */
    private lateinit var outDir: File

    private var probes: List<Probe> = emptyList()

    /** Снимки берутся один раз: кадров будет много, а следов нужен один набор. */
    private var captured = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ui = UiContext(this)
        ui.setPalette(Palette.BASELINE, dark = false)

        outDir = File(filesDir, "probe")
        outDir.deleteRecursively()
        outDir.mkdirs()

        val density = resources.displayMetrics.density
        Log.i(TAG, "density=$density fontScale=${resources.configuration.fontScale}")

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setBackgroundColor(Color.WHITE)

        probes = References.build(this, ui) + OurNodes.build(this)
        probes.forEach { probe ->
            column.addView(
                probe.view,
                LinearLayout.LayoutParams(
                    probe.widthDp?.let { (it * density).toInt() }
                        ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    probe.heightDp?.let { (it * density).toInt() }
                        ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        // Прокрутка нужна не для просмотра, а ради разметки: столбец эталонов
        // выше экрана, и без неё нижние виджеты получили бы обрезанную высоту.
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.WHITE)
        scroll.addView(
            column,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        setContentView(scroll)
    }

    /**
     * Окно получило фокус — виджеты выглядят так же, как в живом приложении.
     *
     * Обычный, но не единственный повод снимать: под скриптом экран эмулятора
     * успевает погаснуть, фокуса тогда не будет вовсе, и стенд молча не
     * сделает ничего. Поэтому есть и второй завод — по таймеру из [onResume].
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) scheduleCapture()
    }

    override fun onResume() {
        super.onResume()
        scheduleCapture()
    }

    /**
     * Снимает, когда разметка заведомо прошла.
     *
     * Задержка не «на всякий случай»: подписи у заполненных полей всплывают
     * на разметке, которая идёт уже после `onResume`, а у эталонных виджетов
     * с анимацией состояние доезжает ещё кадр-другой. Снимок раньше этого
     * поймал бы промежуточный кадр — ровно ту ошибку, из-за которой первая
     * версия стенда показывала подпись поверх значения.
     */
    private fun scheduleCapture() {
        if (captured) return
        captured = true
        window.decorView.postDelayed({
            // Состояние доводится отдельным шагом и снимается не сразу:
            // выбранному пункту нужны и разметка, и доигранная анимация
            // пилюли, а всё это случится только на следующих кадрах.
            probes.forEach { it.beforeCapture?.invoke() }
            window.decorView.postDelayed({ capture() }, SETTLE_DELAY_MS)
        }, CAPTURE_DELAY_MS)
    }

    private fun capture() {
        probes.forEach { probe ->
            val bitmap = render(probe.view)
            write("${probe.name}.png", bitmap)
            Log.i(TAG, "${probe.name} ${bitmap.width}x${bitmap.height}")
        }
        logFontMetrics()
        Log.i(TAG, "done -> ${outDir.absolutePath}")
    }

    /**
     * Метрики шрифта в тех кеглях, на которых стоит вертикаль компонентов.
     *
     * Без них вертикаль подгоняется вслепую: базовая линия значения в поле
     * ввода отсчитывается от подъёма строки, а он у системного шрифта свой
     * и на глаз не угадывается. `top`/`bottom` отличаются от `ascent`/`descent`
     * — платформенный `TextView` по умолчанию резервирует именно первые
     * (`includeFontPadding`), и разница между ними как раз объясняет
     * «лишние» пиксели при сверке.
     */
    private fun logFontMetrics() {
        val density = resources.displayMetrics.density
        val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        listOf(11f, 12f, 14f, 16f, 22f).forEach { sp ->
            listOf(false, true).forEach { medium ->
                paint.textSize = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics,
                )
                paint.typeface = if (medium) {
                    android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false)
                } else {
                    android.graphics.Typeface.DEFAULT
                }
                val m = paint.fontMetrics
                Log.i(
                    TAG,
                    "font ${sp}sp${if (medium) " medium" else ""}: " +
                        "ascent=%.2fdp descent=%.2fdp top=%.2fdp bottom=%.2fdp"
                            .format(
                                m.ascent / density, m.descent / density,
                                m.top / density, m.bottom / density,
                            ),
                )
            }
        }
    }

    /**
     * Снимок виджета ровно его размера.
     *
     * Фон белый и непрозрачный: тень и сглаживание по краям иначе легли бы
     * на пустоту, и попиксельная разница пошла бы по альфе, а не по цвету.
     */
    private fun render(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(
            maxOf(1, view.width),
            maxOf(1, view.height),
            Bitmap.Config.ARGB_8888,
        )
        bitmap.eraseColor(Color.WHITE)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun write(name: String, bitmap: Bitmap) {
        File(outDir, name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private companion object {
        const val TAG = "PROBE"

        /** Хватает на разметку и на доигрывание переходов у эталонных виджетов. */
        const val CAPTURE_DELAY_MS = 1200L

        /** Столько же — уже после доводки состояния, на её собственную анимацию. */
        const val SETTLE_DELAY_MS = 800L
    }
}
