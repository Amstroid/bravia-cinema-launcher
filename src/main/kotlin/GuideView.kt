package local.cinema.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The guide grid: channels down the left, programmes laid out along a time axis, a line at the
 * current time. Drawn in one view and driven by the D-pad: Up/Down change channel, Left/Right step
 * through that channel's programmes (scrolling the time axis), OK picks the channel, holding OK
 * offers the focused programme (to follow the series).
 */
class GuideView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Called when the focused channel or programme changes (programme null: none known). */
    var onFocus: (GuideChannel, Programme?) -> Unit = { _, _ -> }

    /** Called on OK (on release, so that holding OK doesn't pick too). */
    var onPick: (GuideChannel) -> Unit = {}

    /** Called when OK is held on a programme. */
    var onHold: (GuideChannel, Programme) -> Unit = { _, _ -> }

    /** OK is being held and [onHold] has been called: its release doesn't pick. */
    private var held = false

    /** Shown in a channel's row while it has no programmes (loading, or none in the guide). */
    var emptyLabel: String = ""
        set(value) {
            field = value
            invalidate()
        }

    private var channels: List<GuideChannel> = emptyList()
    private var guide: Map<String, List<Programme>> = emptyMap()

    /** What can be scrolled to: the loaded part of the guide. */
    private var dataStart = 0L
    private var dataEnd = 0L

    /** Left edge of the time axis. */
    private var windowStart = 0L
    private var row = 0
    private var firstRow = 0

    /** The time the focus follows when moving between channels. */
    private var anchor = 0L

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val nameWidth = dp(116f)
    private val nameGap = dp(4f)
    private val headerHeight = dp(28f)
    private val rowHeight = dp(34f)
    private val rowGap = dp(3f)
    private val cellGap = dp(3f)
    private val radius = dp(5f)
    private val textPad = dp(9f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(13f) }
    private val bold = TextPaint(text).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(12f) }
    private val rect = RectF()
    private val marker = Path()
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val accent = ContextCompat.getColor(context, R.color.accent)
    private val textColor = ContextCompat.getColor(context, R.color.text)
    private val textSoft = ContextCompat.getColor(context, R.color.text_soft)
    private val textFaint = ContextCompat.getColor(context, R.color.text_faint)
    private val onAccent = 0xFF0B0D11.toInt()
    private val cellPast = 0xFF111318.toInt()
    private val cellNow = 0xFF242831.toInt()
    private val cellLater = 0xFF1A1D23.toInt()
    private val nameCell = 0xFF15181D.toInt()
    private val nameCellFocused = 0xFF2A2F38.toInt()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Refresh the now line (and the programme marked as on now) every half minute.
        tick()
    }

    private fun tick() {
        postDelayed({
            invalidate()
            notifyFocus()
            tick()
        }, 30_000L)
    }

    /** Shows [channels] with the programmes in [guide], from [from] to [until]. */
    fun show(channels: List<GuideChannel>, guide: Map<String, List<Programme>>, from: Long, until: Long) {
        val first = this.channels.isEmpty()
        this.channels = channels
        this.guide = guide
        dataStart = from
        dataEnd = until
        if (first) {
            val now = System.currentTimeMillis()
            windowStart = (floorHalfHour(now) - HALF_HOUR).coerceAtLeast(dataStart)
            anchor = now
            row = 0
            firstRow = 0
        }
        notifyFocus()
        invalidate()
    }

    private fun programmes(r: Int): List<Programme> = channels[r].guideId?.let { guide[it] }.orEmpty()

    /** The programme on row [r] at [time]: the one running then, else the next, else the last. */
    private fun programmeAt(r: Int, time: Long): Programme? {
        val list = programmes(r)
        return list.firstOrNull { time >= it.start && time < it.end }
            ?: list.firstOrNull { it.start >= time }
            ?: list.lastOrNull()
    }

    private fun focused(): Programme? = if (channels.isEmpty()) null else programmeAt(row, anchor)

    private fun notifyFocus() {
        if (channels.isNotEmpty()) onFocus(channels[row], focused())
    }

    /** Tells [onFocus] about the focused programme again (after something about it changed). */
    fun refocus() = notifyFocus()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (channels.isEmpty()) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) moveRow(row - 1) else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> moveRow((row + 1).coerceAtMost(channels.lastIndex))
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> moveRow((row - visibleRows()).coerceAtLeast(0))
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN ->
                moveRow((row + visibleRows()).coerceAtMost(channels.lastIndex))
            KeyEvent.KEYCODE_DPAD_LEFT -> step(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> step(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) {
                    held = false
                    event.startTracking() // for onKeyLongPress
                }
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOk(keyCode) || channels.isEmpty()) return super.onKeyLongPress(keyCode, event)
        held = true
        focused()?.let { onHold(channels[row], it) }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOk(keyCode) || channels.isEmpty()) return super.onKeyUp(keyCode, event)
        if (!held && event.isTracking && !event.isCanceled) onPick(channels[row])
        held = false
        return true
    }

    private fun isOk(keyCode: Int) = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
        keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A

    private fun moveRow(to: Int) {
        row = to
        val visible = visibleRows()
        if (row < firstRow) firstRow = row
        if (row >= firstRow + visible) firstRow = row - visible + 1
        notifyFocus()
        invalidate()
    }

    /** Left/Right: to the previous or next programme; without one, scroll the time axis. */
    private fun step(direction: Int) {
        val current = focused()
        val list = programmes(row)
        val index = list.indexOf(current)
        val target = if (current == null || index < 0) null else list.getOrNull(index + direction)
            ?.takeIf { it.end > dataStart && it.start < dataEnd }
        if (target == null) {
            scrollWindow(direction * HALF_HOUR)
            if (current == null) anchor = windowStart + HALF_HOUR
        } else {
            reveal(target)
            anchor = maxOf(target.start, windowStart)
        }
        notifyFocus()
        invalidate()
    }

    private fun scrollWindow(by: Long) {
        windowStart = (windowStart + by).coerceIn(dataStart, maxOf(dataStart, dataEnd - windowLength()))
    }

    /** Scrolls the time axis so [p]'s start is on screen, with half an hour before it where possible. */
    private fun reveal(p: Programme) {
        val end = windowStart + windowLength()
        if (p.start < windowStart || p.start >= end - HALF_HOUR) {
            windowStart = (floorHalfHour(p.start) - HALF_HOUR)
                .coerceIn(dataStart, maxOf(dataStart, dataEnd - windowLength()))
        }
    }

    private fun gridLeft() = paddingLeft + nameWidth + nameGap
    private fun gridRight() = (width - paddingRight).toFloat()
    private fun windowLength(): Long = WINDOW_MS
    private fun xOf(time: Long): Float =
        gridLeft() + (time - windowStart).toFloat() / windowLength() * (gridRight() - gridLeft())

    private fun visibleRows(): Int =
        ((height - paddingTop - paddingBottom - headerHeight) / (rowHeight + rowGap)).toInt().coerceAtLeast(1)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (channels.isNotEmpty()) moveRow(row)
    }

    override fun onDraw(canvas: Canvas) {
        if (channels.isEmpty()) return
        val now = System.currentTimeMillis()
        val left = gridLeft()
        val right = gridRight()
        val windowEnd = windowStart + windowLength()
        val top = paddingTop + headerHeight

        // Time axis: a label every half hour.
        small.color = textSoft
        fill.color = 0x33FFFFFF
        var t = floorHalfHour(windowStart)
        while (t < windowEnd) {
            if (t >= windowStart) {
                val x = xOf(t)
                canvas.drawRect(x, paddingTop + dp(4f), x + dp(1f), top - dp(6f), fill)
                canvas.drawText(clock.format(t), x + dp(6f), paddingTop + dp(17f), small)
            }
            t += HALF_HOUR
        }

        canvas.save()
        canvas.clipRect(paddingLeft.toFloat(), top, right, (height - paddingBottom).toFloat())
        val lastRow = minOf(channels.lastIndex, firstRow + visibleRows() - 1) // whole rows only
        val bottom = top + (lastRow - firstRow + 1) * (rowHeight + rowGap) - rowGap
        for (r in firstRow..lastRow) {
            val y = top + (r - firstRow) * (rowHeight + rowGap)
            drawChannel(canvas, r, y)
            canvas.save()
            canvas.clipRect(left, y, right, y + rowHeight)
            val list = programmes(r)
            if (list.isEmpty()) {
                drawCell(canvas, left, right, y, emptyLabel, r == row, cellLater, textFaint)
            } else {
                val focus = if (r == row) focused() else null
                for (p in list) {
                    if (p.end <= windowStart || p.start >= windowEnd) continue
                    val (bg, fg) = when {
                        p.end <= now -> cellPast to textFaint
                        p.start <= now -> cellNow to textColor
                        else -> cellLater to textSoft
                    }
                    drawCell(canvas, xOf(maxOf(p.start, windowStart)), xOf(minOf(p.end, windowEnd)), y, p.title, p == focus, bg, fg)
                }
            }
            canvas.restore()
        }
        canvas.restore()

        // The current time: a line down the grid with a marker on the axis.
        if (now in windowStart until windowEnd) {
            val x = xOf(now)
            fill.color = accent
            canvas.drawRect(x - dp(1f), top - dp(4f), x + dp(1f), bottom, fill)
            marker.reset()
            marker.moveTo(x - dp(5f), top - dp(10f))
            marker.lineTo(x + dp(5f), top - dp(10f))
            marker.lineTo(x, top - dp(3f))
            marker.close()
            canvas.drawPath(marker, fill)
        }
    }

    private fun drawChannel(canvas: Canvas, r: Int, y: Float) {
        val channel = channels[r]
        val x = paddingLeft.toFloat()
        rect.set(x, y, x + nameWidth, y + rowHeight)
        fill.color = if (r == row) nameCellFocused else nameCell
        canvas.drawRoundRect(rect, radius, radius, fill)
        fill.color = channel.color
        rect.set(x, y + dp(8f), x + dp(3f), y + rowHeight - dp(8f))
        canvas.drawRoundRect(rect, dp(1.5f), dp(1.5f), fill)
        bold.color = if (r == row) textColor else textSoft
        val name = TextUtils.ellipsize(channel.name, bold, nameWidth - dp(14f) - textPad, TextUtils.TruncateAt.END)
        canvas.drawText(name, 0, name.length, x + dp(14f), baseline(y, bold), bold)
    }

    private fun drawCell(canvas: Canvas, x0: Float, x1: Float, y: Float, title: String, focus: Boolean, bg: Int, fg: Int) {
        val end = x1 - cellGap
        if (end <= x0) return
        rect.set(x0, y, end, y + rowHeight)
        fill.color = if (focus) accent else bg
        canvas.drawRoundRect(rect, radius, radius, fill)
        val room = end - x0 - 2 * textPad
        if (room < dp(10f)) return
        val paint = if (focus) bold else text
        paint.color = if (focus) onAccent else fg
        val shown = TextUtils.ellipsize(title, paint, room, TextUtils.TruncateAt.END)
        canvas.drawText(shown, 0, shown.length, x0 + textPad, baseline(y, paint), paint)
    }

    private fun baseline(y: Float, paint: Paint): Float = y + rowHeight / 2 - (paint.descent() + paint.ascent()) / 2

    private fun floorHalfHour(time: Long): Long = time - time % HALF_HOUR

    private companion object {
        const val HALF_HOUR = 30 * 60_000L
        const val WINDOW_MS = 150 * 60_000L // two and a half hours across the screen
    }
}
