package com.tomclaw.knopochki.widget

import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils
import com.tomclaw.knopochki.core.Node
import com.tomclaw.knopochki.core.UiContext
import com.tomclaw.knopochki.draw.Elevation
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.draw.Shape
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Role

/**
 * Модальный диалог M3.
 *
 * Своего окна у него нет: всё рисуется в тот же Canvas, поэтому диалог —
 * обычный узел, растянутый на всю выданную площадь. Отсюда две обязанности,
 * которые во View-системе брало на себя окно. Пока диалог виден, он съедает
 * все касания без разбора — иначе палец достаёт до того, что лежит под
 * затемнением, и «модальность» оказывается нарисованной. А спрятанный
 * диалог обязан мерить себя в ноль, иначе он навсегда занимает экран.
 *
 * Площадь ему должен кто-то выдать: либо он корень [com.tomclaw.knopochki.core.KnopochkiView],
 * либо стоит в `Column.addFilling` — от родителя, который меряет детей
 * с UNSPECIFIED-высотой, диалогу достанется ноль.
 */
class Dialog(
    title: CharSequence,
    message: CharSequence = "",
    var onDismiss: (() -> Unit)? = null,
) : Node() {

    private val titleNode = Text(title, TextStyle.HEADLINE_SMALL, Role.ON_SURFACE)
    private val messageNode = Text(message, TextStyle.BODY_MEDIUM, Role.ON_SURFACE_VARIANT)
    private val actions = ArrayList<Button>()

    private val scrim = RectF()
    private val card = RectF()

    /** Контекст с последнего measure — сеттерам нужно чем-то просить кадр. */
    private var host: UiContext? = null

    private var touchTarget: Node? = null
    private var dismissArmed = false

    /** Направление вёрстки с последнего measure. */
    private var rtl = false

    private var paddingPx = 0
    private var titleGapPx = 0
    private var actionsGapPx = 0
    private var actionSpacingPx = 0
    private var cardWidthPx = 0
    private var cardHeightPx = 0
    private var actionsHeightPx = 0

    /** Момент начала перелёта и доля, с которой он стартовал. */
    private var animStart = 0L
    private var animFrom = 0f

    var visible: Boolean = false
        set(value) {
            if (field == value) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // Отсчёт ведём от того, что сейчас на экране: диалог, закрытый на
            // середине появления, обязан уехать оттуда, где его застали.
            animFrom = progressAt(now)
            animStart = now
            field = value
            // Видимость меняет занимаемую высоту с нуля на весь экран и
            // обратно, поэтому одной перерисовкой не обойтись.
            host?.requestLayout()
            host?.invalidate()
            host?.notifyStateChanged(this)
        }

    var title: CharSequence
        get() = titleNode.text
        set(value) {
            if (titleNode.text == value) return
            titleNode.text = value
            contentChanged()
        }

    var message: CharSequence
        get() = messageNode.text
        set(value) {
            if (messageNode.text == value) return
            messageNode.text = value
            contentChanged()
        }

    /**
     * Кнопка нижнего ряда. Своей кнопки диалог не рисует — берётся готовый
     * [Button] в текстовом стиле, как и предписывает M3.
     *
     * Диалог закрывается до вызова обработчика: почти всегда именно этого от
     * кнопки и ждут, а обработчик, который откроет диалог заново, своё
     * открытие так не потеряет.
     */
    fun addAction(text: String, onClick: (() -> Unit)? = null): Dialog {
        actions.add(
            Button(text, ButtonStyle.TEXT) {
                visible = false
                onClick?.invoke()
            }
        )
        host?.requestLayout()
        return this
    }

    override fun measure(ui: UiContext, widthSpec: Int, heightSpec: Int) {
        host = ui
        val width = maxOf(0, View.MeasureSpec.getSize(widthSpec))
        if (!isOnScreen) {
            setMeasured(width, 0)
            return
        }

        rtl = ui.isRtl
        // Текст карточки прижат к началу строки, и в RTL это правый край:
        // перенесённое сообщение обязано идти оттуда же.
        val align = if (rtl) TextAlign.END else TextAlign.START
        titleNode.align = align
        messageNode.align = align

        paddingPx = ui.dp(PADDING_DP).toInt()
        titleGapPx = ui.dp(TITLE_GAP_DP).toInt()
        actionsGapPx = ui.dp(ACTIONS_GAP_DP).toInt()
        actionSpacingPx = ui.dp(ACTION_SPACING_DP).toInt()
        cardWidthPx = minOf(
            width - ui.dp(MARGIN_DP).toInt() * 2,
            ui.dp(MAX_WIDTH_DP).toInt(),
        ).coerceAtLeast(0)

        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val contentSpec = View.MeasureSpec.makeMeasureSpec(
            maxOf(0, cardWidthPx - paddingPx * 2),
            View.MeasureSpec.AT_MOST,
        )

        titleNode.measure(ui, contentSpec, free)
        var content = titleNode.measuredHeight
        if (hasMessage) {
            messageNode.measure(ui, contentSpec, free)
            content += titleGapPx + messageNode.measuredHeight
        }

        actionsHeightPx = 0
        for (action in actions) {
            action.measure(ui, contentSpec, free)
            actionsHeightPx = maxOf(actionsHeightPx, action.measuredHeight)
        }
        if (actions.isNotEmpty()) content += actionsGapPx + actionsHeightPx

        cardHeightPx = content + paddingPx * 2
        setMeasured(width, maxOf(0, View.MeasureSpec.getSize(heightSpec)))
    }

    override fun layout(l: Int, t: Int, r: Int, b: Int) {
        super.layout(l, t, r, b)
        scrim.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        if (!isOnScreen) return

        val cardLeft = (l + r - cardWidthPx) / 2
        val cardTop = (t + b - cardHeightPx) / 2
        card.set(
            cardLeft.toFloat(),
            cardTop.toFloat(),
            (cardLeft + cardWidthPx).toFloat(),
            (cardTop + cardHeightPx).toFloat(),
        )

        // Отступ от края тот же, край другой: в RTL текст идёт от правого.
        val textEnd = cardLeft + cardWidthPx - paddingPx
        var y = cardTop + paddingPx
        val titleX = if (rtl) textEnd - titleNode.measuredWidth else cardLeft + paddingPx
        titleNode.layout(titleX, y, titleX + titleNode.measuredWidth, y + titleNode.measuredHeight)
        y += titleNode.measuredHeight
        if (hasMessage) {
            y += titleGapPx
            val messageX = if (rtl) textEnd - messageNode.measuredWidth else cardLeft + paddingPx
            messageNode.layout(
                messageX, y,
                messageX + messageNode.measuredWidth,
                y + messageNode.measuredHeight,
            )
            y += messageNode.measuredHeight
        }
        if (actions.isEmpty()) return

        // Ряд прижат к концу строки и укладывается с конца списка: в M3
        // последним стоит подтверждающее действие, и именно оно должно быть
        // у края. В RTL конец строки — левый край, поэтому ряд растёт вправо.
        y += actionsGapPx
        if (rtl) {
            var left = cardLeft + paddingPx
            for (index in actions.size - 1 downTo 0) {
                val action = actions[index]
                action.layout(left, y, left + action.measuredWidth, y + action.measuredHeight)
                left += action.measuredWidth + actionSpacingPx
            }
            return
        }
        var right = textEnd
        for (index in actions.size - 1 downTo 0) {
            val action = actions[index]
            action.layout(right - action.measuredWidth, y, right, y + action.measuredHeight)
            right -= action.measuredWidth + actionSpacingPx
        }
    }

    override fun draw(canvas: Canvas, ui: UiContext) {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val animating = isAnimating(now)
        if (!visible && !animating) {
            // Диалог доиграл уход, но разметка всё ещё держит под него весь
            // экран — узнать о нуле она может только следующим проходом.
            if (measuredHeight > 0) ui.requestLayout()
            return
        }
        val progress = progressAt(now)
        if (animating) ui.requestFrame()

        canvas.drawRect(
            scrim,
            ui.fill(ColorMath.withAlpha(ui[Role.SCRIM], SCRIM_ALPHA * progress)),
        )

        // Карточка не выплывает, а подрастает из 90%: сдвиг привязал бы её к
        // краю экрана, а диалог приходит ниоткуда — он и есть центр внимания.
        val scale = SCALE_FROM + (1f - SCALE_FROM) * progress
        val corner = Shape.resolve(Shape.EXTRA_LARGE, card.height(), ui.density)
        val save = canvas.save()
        canvas.scale(scale, scale, card.centerX(), card.centerY())

        // Карточка не только подрастает, но и проявляется. Одного масштаба
        // мало: он идёт от 90% до 100%, и в конце ухода на экране остаётся
        // непрозрачная карточка чуть меньше обычной — она не доигрывает, а
        // пропадает. Слой берётся только на время перелёта, в покое диалог
        // рисуется прямо в кадр.
        if (progress < 1f) {
            val pad = ui.dp(SHADOW_PAD_DP)
            canvas.saveLayerAlpha(
                card.left - pad,
                card.top - pad,
                card.right + pad,
                card.bottom + pad,
                (progress * 255f).toInt().coerceIn(0, 255),
            )
        }

        Elevation.draw(
            canvas = canvas,
            bounds = card,
            cornerPx = corner,
            level = Elevation.LEVEL_3,
            shadowColor = ui[Role.SHADOW],
            density = ui.density,
            paint = ui.paint,
        )
        canvas.drawRoundRect(card, corner, corner, ui.fillRole(Role.SURFACE_CONTAINER_HIGH))

        titleNode.draw(canvas, ui)
        if (hasMessage) messageNode.draw(canvas, ui)
        // Обход по индексу, а не for-in: итератор списка — это объект,
        // а здесь кадр, который рисуется по шестьдесят раз в секунду.
        for (index in actions.indices) actions[index].draw(canvas, ui)
        canvas.restoreToCount(save)
    }

    override fun onTouch(event: MotionEvent, ui: UiContext): Boolean {
        if (!isOnScreen) return false
        // Уходящий диалог уже ни на что не отвечает, но касания сквозь себя
        // не пропускает: за три сотни миллисекунд палец успел бы нажать на
        // то, что диалог только что закрывал.
        if (!visible) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTarget = actions.lastOrNull { it.contains(event.x, event.y) }
                val target = touchTarget
                if (target != null) {
                    target.onTouch(event, ui)
                } else {
                    // Закрытие взводится на нажатии: жест, начавшийся на
                    // карточке и уехавший за неё, диалог закрывать не должен.
                    dismissArmed = !card.contains(event.x, event.y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                touchTarget?.onTouch(event, ui)
            }
            MotionEvent.ACTION_UP -> {
                val target = touchTarget
                if (target != null) {
                    target.onTouch(event, ui)
                } else if (dismissArmed && !card.contains(event.x, event.y)) {
                    visible = false
                    onDismiss?.invoke()
                }
                touchTarget = null
                dismissArmed = false
            }
            MotionEvent.ACTION_CANCEL -> {
                touchTarget?.onTouch(event, ui)
                touchTarget = null
                dismissArmed = false
            }
        }
        // Модальность: промах по карточке — тоже обработанное событие,
        // ниже оно уйти не должно.
        return true
    }

    /**
     * В обход отдаются только кнопки. Заголовок и текст диалог озвучивает
     * сам, целиком — так его и воспринимают, а два отдельных узла заставили
     * бы искать кнопки свайпом через всё содержимое.
     */
    override fun forEachChild(action: (Node) -> Unit) {
        if (!isOnScreen) return
        for (button in actions) action(button)
    }

    // ------------------------------------------------------------ доступность

    /** Пока диалог на экране, подложку читать нельзя. */
    override val isAccessibilityModal: Boolean get() = isOnScreen

    /** Спрятанный диалог для сервисов доступности не существует. */
    override val accessibilityLabel: CharSequence?
        get() = when {
            !isOnScreen -> null
            hasMessage -> "$title, $message"
            else -> title
        }

    // ------------------------------------------------------------ внутреннее

    /**
     * Уход вдвое короче появления.
     *
     * Появление объясняет, откуда взялся диалог, и его стоит показать
     * целиком — на нём стоит длительность M3 для входа. Закрытие ничего не
     * объясняет: решение уже принято, и всё, что делает долгий уход, это
     * задерживает возврат к экрану, поэтому оно отмерено по платформе
     * (см. [EXIT_MS]).
     *
     * Сама платформа входу и выходу отводит поровну, но её вход короче
     * нашего, и уравнивать пришлось бы оба конца сразу. Здесь укорочен
     * только тот, который читается затянутым.
     */
    private val currentDuration: Long
        get() = if (visible) ENTER_MS else EXIT_MS

    private val hasMessage: Boolean get() = messageNode.text.isNotEmpty()

    /**
     * Диалог занимает место, пока виден или пока не доиграл уход.
     *
     * Считается по часам, а не по доле перелёта. Доля к концу ухода подходит
     * к нулю вплотную, и «не на экране» включалось бы раньше времени: measure
     * тут же выдаёт нулевую высоту, layout перестаёт считать карточку, и
     * остаток движения теряется. Часы такой обратной связи не создают.
     */
    private val isOnScreen: Boolean
        get() = visible || isAnimating(AnimationUtils.currentAnimationTimeMillis())

    private fun isAnimating(now: Long): Boolean =
        animStart != 0L && now - animStart < currentDuration

    /** Доля появления: 0 — диалога нет, 1 — стоит на месте. */
    private fun progressAt(now: Long): Float {
        val target = if (visible) 1f else 0f
        if (animStart == 0L) return target
        val fraction = ((now - animStart).toFloat() / currentDuration).coerceIn(0f, 1f)
        // Появление тормозит у конца, уход разгоняется — так M3 разводит вход
        // и выход. Одной кривой торможения на оба конца уход выдыхается за
        // первые полсотни миллисекунд: карточка успевает сесть на 90% и потом
        // четверть секунды стоит неподвижно, пока доля ползёт к нулю.
        val curve = if (visible) Motion.emphasizedDecelerate else Motion.emphasizedAccelerate
        return animFrom + (target - animFrom) * curve.getInterpolation(fraction)
    }

    /** Текст меняет и высоту карточки, и её озвучку — нужен полный круг. */
    private fun contentChanged() {
        host?.requestLayout()
        host?.invalidate()
        host?.notifyStateChanged(this)
    }

    private companion object {
        /** Отступ карточки от края экрана с каждой стороны. */
        const val MARGIN_DP = 24f
        const val MAX_WIDTH_DP = 560f
        val ENTER_MS = Motion.DURATION_MEDIUM_2

        /**
         * Уход отмерен по платформе, а не по вкусу.
         *
         * `@android:anim/dialog_exit` гасит карточку двумя дорожками разной
         * длины: масштаб 1.0 → 0.9 за `config_activityDefaultDur` (220 мс), а
         * прозрачность за `config_activityShortDur` (150 мс). Видно при этом
         * прозрачность — к 150 мс диалога уже нет, и остаток хода масштаба
         * никто не наблюдает. Равняться поэтому надо на неё: одна доля у нас
         * ведёт обе дорожки сразу, и взять от платформы стоит ту, что решает.
         */
        val EXIT_MS = Motion.DURATION_SHORT_3

        const val PADDING_DP = 24f
        const val TITLE_GAP_DP = 16f
        const val ACTIONS_GAP_DP = 24f
        const val ACTION_SPACING_DP = 8f

        const val SCRIM_ALPHA = 0.32f
        const val SCALE_FROM = 0.9f

        /** Запас слоя под тень: она выходит за карточку на размытие со сдвигом. */
        const val SHADOW_PAD_DP = 24f
    }
}
