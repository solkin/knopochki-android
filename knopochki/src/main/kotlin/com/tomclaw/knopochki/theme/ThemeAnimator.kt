package com.tomclaw.knopochki.theme

import android.animation.ValueAnimator
import android.view.animation.Interpolator
import com.tomclaw.knopochki.draw.Motion

/**
 * Морфинг темы: плавный переход между двумя палитрами.
 *
 * То самое, чего нет ни во View-системе, ни в Compose — там тема это
 * скомпилированные ресурсы, и «перетечь» из одной в другую нечем.
 *
 * В отличие от `Theme.startThemeChange` из TCUILite здесь:
 *  * нет своего потока и `sleep(25)` — кадры даёт [ValueAnimator];
 *  * исходная палитра не портится (там `System.arraycopy` писал в аргумент);
 *  * на кадр не выделяется ни одного объекта.
 */
class ThemeAnimator(private val onFrame: (Palette) -> Unit) {

    private val current = Palette(IntArray(Palette.SIZE))
    private var animator: ValueAnimator? = null

    /** Палитра, к которой идёт (или пришёл) переход. */
    var target: Palette = Palette.BASELINE
        private set

    val isRunning: Boolean get() = animator?.isRunning == true

    fun jumpTo(palette: Palette) {
        cancel()
        target = palette
        palette.tones.copyInto(current.tones)
        onFrame(current)
    }

    /**
     * Перетекает из текущей отображаемой палитры в [to]. Вызов посреди
     * идущего морфинга подхватывает картинку с текущего кадра, а не прыгает
     * к прежней цели.
     */
    fun animateTo(
        to: Palette,
        durationMs: Long = Motion.DURATION_LONG_2,
        interpolator: Interpolator = Motion.emphasized,
    ) = animateTo(current, to, durationMs, interpolator)

    fun animateTo(
        from: Palette,
        to: Palette,
        durationMs: Long = Motion.DURATION_LONG_2,
        interpolator: Interpolator = Motion.emphasized,
    ) {
        cancel()
        target = to
        // Копируем источник: анимация не должна мутировать чужие палитры.
        val start = from.copy()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            this.interpolator = interpolator
            addUpdateListener { anim ->
                Palette.lerpInto(start, to, anim.animatedValue as Float, current)
                onFrame(current)
            }
            start()
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
    }
}
