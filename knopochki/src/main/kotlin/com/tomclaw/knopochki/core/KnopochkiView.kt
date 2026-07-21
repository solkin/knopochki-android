package com.tomclaw.knopochki.core

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.tomclaw.knopochki.draw.Motion
import com.tomclaw.knopochki.theme.ColorMath
import com.tomclaw.knopochki.theme.Palette
import com.tomclaw.knopochki.theme.Role
import com.tomclaw.knopochki.theme.ThemeAnimator

/**
 * Хост всего интерфейса.
 *
 * Ни иерархии вьюх, ни рекомпозиции: measure/layout/draw идут по дереву
 * [Node], кадр — один аппаратно ускоренный [onDraw]. Двойной буфер,
 * который в TCUILite приходилось держать руками (`Screen.lCache` +
 * `drawImage`), не нужен — им занимается система.
 *
 * Это [ViewGroup], а не View, ровно по двум причинам, и обе — про
 * нативность: системный [EditText] для ввода текста и виртуальное дерево
 * доступности ([UiAccessibility]).
 */
class KnopochkiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    val ui = UiContext(context)

    private val accessibility = UiAccessibility(this, ui)

    private val focus = FocusManager()

    private val themeAnimator = ThemeAnimator { palette ->
        ui.setPalette(palette, isDark)
        invalidate()
    }

    private val imm =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    /** Единственный настоящий редактор, который подводится к полю в фокусе. */
    private val editor = EditText(context)
    private var editing: TextEditable? = null
    private var syncingEditor = false
    private val editorBounds = Rect()

    /** Каретка: прямоугольник со своим размером, иначе её не видно. */
    private val cursor = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }

    var root: Node? = null
        set(value) {
            field = value
            accessibility.root = value
            requestLayout()
            invalidate()
        }

    /** Тёмная схема. По умолчанию берётся из системной настройки. */
    var isDark: Boolean = readSystemDark(context)
        set(value) {
            if (field == value) return
            field = value
            ui.setPalette(themeAnimator.target, value)
            invalidate()
        }

    /** Текущий скин. */
    val palette: Palette get() = themeAnimator.target

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusableInTouchMode = true

        setupEditor()
        addView(editor)

        ui.onInvalidate = { invalidate() }
        ui.onRequestLayout = { requestLayout() }
        ui.onNodeStateChanged = { node -> accessibility.notifyStateChanged(node) }
        ui.onEditRequested = { target -> startEditing(target) }
        ui.onRefreshEditor = { refreshEditor() }
        ui.onPostDelayed = { delay, action -> postDelayed(action, delay) }
        ui.onRemoveCallback = { action -> removeCallbacks(action) }

        themeAnimator.jumpTo(Palette.BASELINE)
    }

    /**
     * Меняет скин. При [animated] палитра перетекает покадрово —
     * ровно тот эффект, ради которого всё и затевалось.
     */
    fun setSkin(
        palette: Palette,
        animated: Boolean = true,
        durationMs: Long = Motion.DURATION_LONG_4,
    ) {
        if (animated) {
            themeAnimator.animateTo(palette, durationMs)
        } else {
            themeAnimator.jumpTo(palette)
        }
    }

    // ------------------------------------------------------------------ ввод

    private fun setupEditor() {
        editor.visibility = GONE
        editor.background = null
        editor.setPadding(0, 0, 0, 0)
        editor.includeFontPadding = false
        editor.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        // Направление абзаца — по локали, а не по первому сильному символу.
        // Иначе латиница в RTL-вёрстке прижимается к левому краю только в
        // фокусе, и текст прыгает в момент входа в поле: рисуем-то мы его
        // справа, как и положено при зеркальной вёрстке.
        editor.textDirection = View.TEXT_DIRECTION_LOCALE
        editor.isSingleLine = true
        editor.setTextColor(Color.BLACK)
        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingEditor) return
                editing?.onEditorTextChanged(s?.toString().orEmpty())
                invalidate()
            }
        })
        editor.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && editing != null) startEditing(null)
        }
        editor.setOnEditorActionListener { _, _, event ->
            val target = editing ?: return@setOnEditorActionListener false
            // Аппаратный Enter зовёт слушатель дважды — на нажатие и отпускание.
            // Берём только нажатие, иначе действие сработает парой.
            if (event != null && event.action != KeyEvent.ACTION_DOWN) {
                return@setOnEditorActionListener false
            }
            val handled = target.onEditorAction()
            // Обработанное действие («Поиск», «Готово») завершает ввод.
            if (handled) startEditing(null)
            handled
        }
    }

    /**
     * Каретка и подсветка выделения красятся в акцент схемы.
     *
     * Своего цвета мы им не задавали вовсе, и они брались из темы окна —
     * то есть из чужой палитры, никак не связанной с текущим скином.
     * На светлой схеме такая каретка едва различима.
     */
    private fun applyEditorAccents() {
        val accent = ui[Role.PRIMARY]
        editor.highlightColor = ColorMath.withAlpha(accent, SELECTION_ALPHA)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        // Ширина каретки задаётся размером самой картинки: у сплошного
        // цвета собственного размера нет, и курсор либо исчезает, либо
        // разливается на всю строку.
        cursor.setSize(Math.round(ui.dp(CURSOR_WIDTH_DP)).coerceAtLeast(1), 0)
        cursor.setColor(accent)
        editor.textCursorDrawable = cursor
        editor.textSelectHandle?.setTint(accent)
        editor.textSelectHandleLeft?.setTint(accent)
        editor.textSelectHandleRight?.setTint(accent)
    }

    private fun startEditing(target: TextEditable?) {
        if (editing === target) return

        editing?.onEditorFocusChanged(false)
        editing = target

        if (target == null) {
            editor.visibility = GONE
            imm.hideSoftInputFromWindow(windowToken, 0)
            requestFocus()
            invalidate()
            return
        }

        target.prepareEditor(ui)

        syncingEditor = true
        editor.setText(target.text)
        editor.setSelection(editor.text.length)
        syncingEditor = false

        editor.setTextSize(TypedValue.COMPLEX_UNIT_PX, target.editorTextSizePx)
        editor.setTextColor(target.editorTextColor)
        applyEditorAccents()
        editor.typeface = target.editorTypeface
        applyEditorInput(target)
        editor.visibility = VISIBLE
        target.onEditorFocusChanged(true)

        requestLayout()
        // Фокус и клавиатуру запрашиваем после укладки: до неё у редактора
        // нулевые границы и запрос фокуса не проходит.
        post {
            if (editing === target) {
                editor.requestFocus()
                imm.showSoftInput(editor, 0)
            }
        }
        invalidate()
    }

    /** Тип ввода, многострочность и действие клавиатуры — по свойствам поля. */
    private fun applyEditorInput(target: TextEditable) {
        editor.isSingleLine = target.isSingleLine
        // Однострочный текст стоит по центру поля, многострочный — от верхней
        // кромки: иначе он рос бы из середины и первая строка не совпала бы с
        // тем местом, куда узел ставит подпись.
        editor.gravity = if (target.isSingleLine) {
            Gravity.CENTER_VERTICAL or Gravity.START
        } else {
            Gravity.TOP or Gravity.START
        }
        // Флаги ставим после isSingleLine — она их перетирает своими. Многострочность
        // разрешаем самим флагом MULTI_LINE, иначе Enter уходит на действие клавиатуры.
        var inputType = InputType.TYPE_CLASS_TEXT
        if (target.isPasswordField) inputType = inputType or InputType.TYPE_TEXT_VARIATION_PASSWORD
        if (!target.isSingleLine) inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        editor.inputType = inputType
        editor.imeOptions = target.imeAction.imeOptions
    }

    /**
     * Перечитывает тип ввода у поля, которое сейчас правят, — например когда
     * переключили видимость пароля. Смена `inputType` сбрасывает выделение и
     * каретку, поэтому их сохраняем и возвращаем; клавиатура при этом не
     * мигает — тип она подхватывает на лету.
     */
    private fun refreshEditor() {
        val target = editing ?: return
        val start = editor.selectionStart
        val end = editor.selectionEnd
        applyEditorInput(target)
        editor.setSelection(start.coerceIn(0, editor.text.length), end.coerceIn(0, editor.text.length))
    }

    // -------------------------------------------------------------- вставки

    /**
     * Содержимое отступает от системных панелей.
     *
     * С targetSdk 35+ приложение по умолчанию edge-to-edge, и без разбора
     * insets заголовок уезжает под часы — сразу видно, что интерфейс чужой.
     */
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            applyInsets(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            applyInsets(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom,
            )
        }
        return insets
    }

    private fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        if (ui.setInsets(left, top, right, bottom)) requestLayout()
    }

    // ------------------------------------------------------ measure / layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        // Вставки не съедаем: они лежат в UiContext, и каждый узел решает
        // сам, уходить ему под панель фоном или отступать содержимым.
        root?.measure(
            ui,
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST),
        )
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        root?.layout(0, 0, right - left, bottom - top)
        accessibility.invalidateTree()
        focus.validate(accessibility.orderedNodes)
        layoutEditor()
    }

    private fun layoutEditor() {
        val target = editing
        if (target == null) {
            editor.layout(0, 0, 0, 0)
            return
        }
        target.editorBounds(editorBounds)
        editor.measure(
            MeasureSpec.makeMeasureSpec(editorBounds.width(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(editorBounds.height(), MeasureSpec.EXACTLY),
        )
        editor.layout(
            editorBounds.left,
            editorBounds.top,
            editorBounds.right,
            editorBounds.bottom,
        )
    }

    // ----------------------------------------------------------------- кадр

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(ui[Role.BACKGROUND])
        ui.needsFrame = false
        root?.draw(canvas, ui)
        if (ui.needsFrame) {
            postInvalidateOnAnimation()
        }
    }

    /**
     * Клавиатура и D-pad. Пока открыт редактор текста, не вмешиваемся:
     * Tab и стрелки принадлежат ему.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (editing == null && event.action == KeyEvent.ACTION_DOWN &&
            focus.onKeyDown(event, accessibility.orderedNodes, ui)
        ) {
            invalidate()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Тап мимо редактируемого поля завершает правку — как в любом нативном экране.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Касание уводит из режима навигации: рамка фокуса при работе
            // пальцем только мешает — так же ведёт себя и сама платформа.
            focus.clear()
            val target = editing
            if (target is Node && !target.contains(event.x, event.y)) {
                startEditing(null)
            }
        }
        val handled = root?.onTouch(event, ui) ?: false
        if (handled) invalidate()
        return handled || super.onTouchEvent(event)
    }

    // --------------------------------------------------------- доступность

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = accessibility.provider

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    // ------------------------------------------------------------- прочее

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isDark = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        ui.isRtl = newConfig.layoutDirection == LAYOUT_DIRECTION_RTL
        // Перемер нужен при любой смене конфигурации, а не только при
        // развороте вёрстки: размер шрифта и плотность объявлены в манифесте
        // как обрабатываемые нами, значит активность не пересоздаётся и
        // попросить пересчёт больше некому. Кэши размеров внутри узлов
        // ключуются по итоговым пикселям и сбросятся сами.
        requestLayout()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        themeAnimator.cancel()
        // Дерево уходит из окна — узлы возвращают трекеры скорости в пул,
        // если жест оборвался без завершающего ACTION_UP/CANCEL.
        root?.onDetached()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val CURSOR_WIDTH_DP = 2f
        const val SELECTION_ALPHA = 0.30f

        fun readSystemDark(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }
}
