package com.sonix21.nodex

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.*
import kotlin.math.abs
import org.json.JSONObject

/** Native terminal surface. xterm supplies positioned character runs from the PTY screen. */
internal class TerminalGrid(
    context: Context,
    private val send: (String) -> Unit,
    private val resize: (Int, Int) -> Unit,
    private val scroll: (Int) -> Unit,
) : View(context) {
    private val backgroundColor = 0xff081218.toInt()
    private val foregroundColor = 0xffeaf4f3.toInt()
    private val ink =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f * resources.displayMetrics.scaledDensity
        }
    private val cellWidth = ink.measureText("M")
    private val cellHeight = kotlin.math.ceil(ink.fontSpacing)
    private val baseline = -ink.fontMetrics.ascent
    private val inset = 7f * resources.displayMetrics.density
    private val palette =
        intArrayOf(
            0x172128,
            0xe87979,
            0x81c995,
            0xe5c07b,
            0x73a9ed,
            0xc49eea,
            0x67cabb,
            0xd8e2e7,
            0x637681,
            0xff9690,
            0xaae7ac,
            0xffda92,
            0x9bc6ff,
            0xddb6ff,
            0x99efdf,
            0xffffff,
        )
    private var model: JSONObject? = null
    private var downY = 0f
    private var lastY = 0f
    private var dragged = false
    private var pendingComposition = ""

    init {
        defaultFocusHighlightEnabled = false
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun display(screen: JSONObject) {
        model = screen
        postInvalidateOnAnimation()
    }

    fun reportSize() {
        if (width > inset * 2 && height > inset * 2)
            resize(
                ((width - inset * 2) / cellWidth).toInt().coerceIn(8, 500),
                ((height - inset * 2) / cellHeight).toInt().coerceIn(2, 200),
            )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = reportSize()

    private fun color(value: Int, fallback: Int): Int {
        if (value == -1) return fallback
        val n = -2 - value
        val rgb =
            when {
                value >= 0 -> value
                n in 0..15 -> palette[n]
                n in 16..231 -> {
                    val i = n - 16
                    fun component(k: Int) = if (k == 0) 0 else 55 + 40 * k
                    (component(i / 36) shl 16) or (component(i / 6 % 6) shl 8) or component(i % 6)
                }
                else -> (8 + 10 * (n - 232).coerceIn(0, 23)) * 0x010101
            }
        return 0xff000000.toInt() or rgb
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backgroundColor)
        val screen = model ?: return
        val lines = screen.getJSONArray("lines")
        for (y in 0 until lines.length()) {
            val runs = lines.getJSONArray(y)
            val top = inset + y * cellHeight
            for (i in 0 until runs.length()) {
                val r = runs.getJSONArray(i)
                val left = inset + r.getInt(0) * cellWidth
                var fg = color(r.getInt(2), foregroundColor)
                var bg = color(r.getInt(3), backgroundColor)
                val flags = r.getInt(4)
                if (flags and 4 != 0) {
                    val swap = fg
                    fg = bg
                    bg = swap
                }
                if (bg != backgroundColor) {
                    ink.color = bg
                    canvas.drawRect(
                        left,
                        top,
                        left + r.getInt(1) * cellWidth,
                        top + cellHeight,
                        ink,
                    )
                }
                ink.color = fg
                if (flags and 16 != 0) ink.alpha = 155
                ink.isFakeBoldText = flags and 1 != 0
                ink.isUnderlineText = flags and 2 != 0
                ink.textSkewX = if (flags and 8 != 0) -.17f else 0f
                canvas.drawText(r.getString(5), left, top + baseline, ink)
            }
        }
        if (screen.optInt("y", -1) >= 0) {
            ink.color = 0xff9ce6d7.toInt()
            val x = inset + screen.getInt("x") * cellWidth
            val y = inset + (screen.getInt("y") + 1) * cellHeight
            canvas.drawRect(x, y - 2 * resources.displayMetrics.density, x + cellWidth, y, ink)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.EditText"
        info.isEditable = true
        info.contentDescription = "SSH terminal"
        val lines = model?.optJSONArray("lines") ?: return
        info.text =
            buildString {
                for (y in 0 until lines.length()) {
                    val runs = lines.getJSONArray(y)
                    for (i in 0 until runs.length()) append(
                        runs.getJSONArray(i).getString(5).trimEnd(),
                    )
                    append('\n')
                }
            }
                .trimEnd()
    }

    override fun performClick(): Boolean {
        super.performClick()
        requestFocusFromTouch()
        context
            .getSystemService(InputMethodManager::class.java)
            .showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                lastY = event.y
                dragged = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.y - downY) > ViewConfiguration.get(context).scaledTouchSlop)
                    dragged = true
                val rows = ((event.y - lastY) / cellHeight).toInt()
                if (dragged && rows != 0) {
                    scroll(rows)
                    lastY += rows * cellHeight
                }
            }
            MotionEvent.ACTION_UP -> if (!dragged) performClick()
        }
        return true
    }

    fun paste(text: String) {
        if (text.isEmpty()) return
        send(if (model?.optBoolean("paste") == true) "\u001b[200~" + text + "\u001b[201~" else text)
    }

    fun arrow(final: Char) =
        send((if (model?.optBoolean("app") == true) "\u001bO" else "\u001b[") + final)

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        out.inputType =
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        out.imeOptions =
            EditorInfo.IME_ACTION_NONE or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        pendingComposition = ""
        return object : BaseInputConnection(this, false) {
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                pendingComposition = text?.toString().orEmpty()
                return true
            }

            override fun finishComposingText(): Boolean {
                if (pendingComposition.isNotEmpty()) {
                    send(pendingComposition)
                    pendingComposition = ""
                }
                return true
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                pendingComposition = ""
                if (!text.isNullOrEmpty()) send(text.toString().replace('\n', '\r'))
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val composing = minOf(beforeLength.coerceAtLeast(0), pendingComposition.length)
                pendingComposition = pendingComposition.dropLast(composing)
                send(
                    "\u007f".repeat((beforeLength - composing).coerceIn(0, 256)) +
                        "\u001b[3~".repeat(afterLength.coerceIn(0, 256)),
                )
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                finishComposingText()
                send("\r")
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean =
                this@TerminalGrid.dispatchKeyEvent(event)
        }
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val value =
            when (code) {
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
                KeyEvent.KEYCODE_DEL -> "\u007f"
                KeyEvent.KEYCODE_FORWARD_DEL -> "\u001b[3~"
                KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) "\u001b[Z" else "\t"
                KeyEvent.KEYCODE_ESCAPE -> "\u001b"
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    arrow(
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_UP -> 'A'
                            KeyEvent.KEYCODE_DPAD_DOWN -> 'B'
                            KeyEvent.KEYCODE_DPAD_LEFT -> 'D'
                            else -> 'C'
                        },
                    )
                    return true
                }
                KeyEvent.KEYCODE_MOVE_HOME -> "\u001b[H"
                KeyEvent.KEYCODE_MOVE_END -> "\u001b[F"
                KeyEvent.KEYCODE_PAGE_UP -> "\u001b[5~"
                KeyEvent.KEYCODE_PAGE_DOWN -> "\u001b[6~"
                else -> {
                    val c =
                        event.getUnicodeChar(
                            event.metaState and
                                KeyEvent.META_CTRL_MASK.inv() and
                                KeyEvent.META_ALT_MASK.inv(),
                        )
                    if (c <= 0 || !Character.isValidCodePoint(c))
                        return super.onKeyDown(code, event)
                    if (event.isCtrlPressed && c in 32..127) (c and 31).toChar().toString()
                    else String(Character.toChars(c))
                }
            }
        send(if (event.isAltPressed) "\u001b" + value else value)
        return true
    }
}
