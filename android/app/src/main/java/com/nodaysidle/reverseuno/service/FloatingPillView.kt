package com.nodaysidle.reverseuno.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.View
import com.nodaysidle.reverseuno.ui.BubbleState
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Fixed discrete overlay window dimensions in dp so transitions never resize during dictation. */
internal data class PillWindowSizeDp(val widthDp: Int, val heightDp: Int)

internal fun pillWindowSizeDp(state: BubbleState): PillWindowSizeDp = when (state) {
    BubbleState.IDLE -> PillWindowSizeDp(44, 44)
    BubbleState.RECORDING,
    BubbleState.PROCESSING,
    BubbleState.SUCCESS,
    BubbleState.COPIED -> PillWindowSizeDp(124, 52)
    BubbleState.ERROR,
    BubbleState.SETUP -> PillWindowSizeDp(148, 52)
}

/**
 * Lightweight pure-Canvas floating pill view with zero Compose runtime overhead.
 *
 * Animations run via a single [Choreographer.FrameCallback] throttled to 30 fps strictly while
 * visible in [BubbleState.RECORDING] or [BubbleState.PROCESSING]. All other states (and hidden
 * windows) render statically at 0 fps.
 */
internal class FloatingPillView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private var state: BubbleState = BubbleState.IDLE
    private var rawMessage: String = ""
    private var displayLabel: String = ""

    private val targetLevels = FloatArray(BAR_COUNT)
    private val smoothedLevels = FloatArray(BAR_COUNT) { MIN_BAR_LEVEL }
    private var pulsePhase = 0f
    private var ripplePhase = 0f

    private var animating = false
    private var lastFrameNanos = 0L

    private val bodyRect = RectF()
    private val shadowRect = RectF()
    private val barRect = RectF()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x38000000
        style = Paint.Style.FILL
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_BODY
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_ACCENT
        style = Paint.Style.FILL
    }
    private val accentHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_ACCENT
        style = Paint.Style.FILL
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_FOREGROUND
        style = Paint.Style.FILL
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_FOREGROUND
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * density
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_FOREGROUND
        textSize = 13f * scaledDensity
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animating) return
            Choreographer.getInstance().postFrameCallback(this)

            if (lastFrameNanos != 0L && frameTimeNanos - lastFrameNanos < FRAME_INTERVAL_NS) {
                return
            }
            val dtSec = if (lastFrameNanos == 0L) {
                1f / 30f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.008f, 0.1f)
            }
            lastFrameNanos = frameTimeNanos

            when (state) {
                BubbleState.RECORDING -> {
                    pulsePhase = (pulsePhase + dtSec * PULSE_RAD_PER_SEC) % TWO_PI
                    val blend = 1f - exp(-dtSec / SMOOTH_TAU_SEC)
                    for (i in 0 until BAR_COUNT) {
                        smoothedLevels[i] += (targetLevels[i] - smoothedLevels[i]) * blend
                    }
                    invalidate()
                }
                BubbleState.PROCESSING -> {
                    ripplePhase = (ripplePhase + dtSec * RIPPLE_RAD_PER_SEC) % TWO_PI
                    invalidate()
                }
                else -> stopAnimation()
            }
        }
    }

    fun updateState(newState: BubbleState, message: String) {
        val stateChanged = state != newState
        val msgChanged = rawMessage != message
        if (!stateChanged && !msgChanged) return

        state = newState
        rawMessage = message
        if (newState != BubbleState.RECORDING) {
            targetLevels.fill(MIN_BAR_LEVEL)
            smoothedLevels.fill(MIN_BAR_LEVEL)
            pulsePhase = 0f
        }
        if (newState != BubbleState.PROCESSING) {
            ripplePhase = 0f
        }
        rebuildLabel()
        syncAnimation()
        invalidate()
    }

    fun updateLevels(source: FloatArray) {
        if (state != BubbleState.RECORDING) return
        // Map the trailing BAR_COUNT samples from the 12-slot rolling level buffer.
        val offset = (source.size - BAR_COUNT).coerceAtLeast(0)
        for (i in 0 until BAR_COUNT) {
            val idx = offset + i
            targetLevels[i] = if (idx < source.size) {
                source[idx].coerceIn(MIN_BAR_LEVEL, 1f)
            } else {
                MIN_BAR_LEVEL
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val pad = PADDING_DP * density
        if (state == BubbleState.IDLE) {
            val d = DOT_DIAMETER_DP * density
            val left = (w - d) / 2f
            val top = (h - d) / 2f
            bodyRect.set(left, top, left + d, top + d)
        } else {
            bodyRect.set(pad, pad, w - pad, h - pad)
        }
        shadowRect.set(
            bodyRect.left - 1f * density,
            bodyRect.top + 2f * density,
            bodyRect.right + 1f * density,
            bodyRect.bottom + 3f * density,
        )
        rimPaint.shader = LinearGradient(
            bodyRect.left,
            bodyRect.top,
            bodyRect.left,
            bodyRect.bottom,
            intArrayOf(0x40FFFFFF, 0x18FFFFFF, 0x06FFFFFF),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        rebuildLabel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnimation()
    }

    private fun syncAnimation() {
        val shouldRun = isAttachedToWindow &&
            isShown &&
            (state == BubbleState.RECORDING || state == BubbleState.PROCESSING)
        if (shouldRun) startAnimation() else stopAnimation()
    }

    private fun startAnimation() {
        if (animating) return
        animating = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopAnimation() {
        if (!animating) return
        animating = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun rebuildLabel() {
        val label = when (state) {
            BubbleState.SUCCESS -> "Pasted"
            BubbleState.COPIED -> "Copied"
            BubbleState.ERROR -> rawMessage.ifBlank { "Tap to retry" }
            BubbleState.SETUP -> rawMessage.ifBlank { "Setup needed" }
            else -> ""
        }
        if (label.isEmpty()) {
            displayLabel = ""
            return
        }
        val availWidth = (bodyRect.width() - 24f * density).coerceAtLeast(40f * density)
        displayLabel = TextUtils.ellipsize(label, textPaint, availWidth, TextUtils.TruncateAt.END).toString()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return

        val radius = bodyRect.height() / 2f
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        canvas.drawRoundRect(bodyRect, radius, radius, bodyPaint)
        canvas.drawRoundRect(bodyRect, radius, radius, rimPaint)

        when (state) {
            BubbleState.IDLE -> drawIdleDot(canvas)
            BubbleState.RECORDING -> drawRecording(canvas)
            BubbleState.PROCESSING -> drawProcessing(canvas)
            BubbleState.SUCCESS, BubbleState.COPIED -> drawDone(canvas)
            BubbleState.ERROR -> drawStatusText(canvas, COLOR_ALERT)
            BubbleState.SETUP -> drawStatusText(canvas, COLOR_FOREGROUND)
        }
    }

    private fun drawIdleDot(canvas: Canvas) {
        val cx = bodyRect.centerX()
        val cy = bodyRect.centerY()
        accentHaloPaint.alpha = 56
        canvas.drawCircle(cx, cy, 8f * density, accentHaloPaint)
        canvas.drawCircle(cx, cy, 4f * density, accentPaint)
    }

    private fun drawRecording(canvas: Canvas) {
        val cy = bodyRect.centerY()
        val dotCenterX = bodyRect.left + 19f * density
        val pulse = 0.5f + 0.5f * sin(pulsePhase)
        val haloRadius = (5.2f + 1.8f * pulse) * density
        accentHaloPaint.alpha = (42 + (58 * pulse).toInt()).coerceIn(0, 255)
        canvas.drawCircle(dotCenterX, cy, haloRadius, accentHaloPaint)
        canvas.drawCircle(dotCenterX, cy, 3.2f * density, accentPaint)

        val barsLeft = bodyRect.left + 34f * density
        val barsWidth = bodyRect.right - 14f * density - barsLeft
        val barsHeight = 18f * density
        drawBars(canvas, barsLeft, cy, barsWidth, barsHeight, isRipple = false)
    }

    private fun drawProcessing(canvas: Canvas) {
        val cy = bodyRect.centerY()
        val barsWidth = 66f * density
        val barsLeft = bodyRect.centerX() - barsWidth / 2f
        val barsHeight = 18f * density
        drawBars(canvas, barsLeft, cy, barsWidth, barsHeight, isRipple = true)
    }

    private fun drawBars(
        canvas: Canvas,
        left: Float,
        centerY: Float,
        totalWidth: Float,
        maxHeight: Float,
        isRipple: Boolean,
    ) {
        val gap = 3.2f * density
        val barWidth = ((totalWidth - gap * (BAR_COUNT - 1)) / BAR_COUNT).coerceAtLeast(2f * density)
        val halfBar = barWidth / 2f
        val centerIndex = BAR_COUNT / 2
        for (i in 0 until BAR_COUNT) {
            val level = if (isRipple) {
                (0.32f + 0.34f * (1f + sin(ripplePhase - i * 0.85f)) / 2f).coerceIn(0.15f, 1f)
            } else {
                smoothedLevels[i].coerceIn(MIN_BAR_LEVEL, 1f)
            }
            val barH = (maxHeight * level).coerceAtLeast(barWidth)
            val x = left + i * (barWidth + gap)
            val top = centerY - barH / 2f
            barRect.set(x, top, x + barWidth, top + barH)
            canvas.drawRoundRect(
                barRect,
                halfBar,
                halfBar,
                if (i == centerIndex) accentPaint else barPaint,
            )
        }
    }

    private fun drawDone(canvas: Canvas) {
        textPaint.color = COLOR_FOREGROUND
        val textW = textPaint.measureText(displayLabel)
        val iconSize = 11f * density
        val gap = 6f * density
        val totalW = iconSize + gap + textW
        val startX = bodyRect.centerX() - totalW / 2f
        val cy = bodyRect.centerY()

        // Crisp 2-segment checkmark
        val x1 = startX
        val y1 = cy + 0.5f * density
        val x2 = startX + iconSize * 0.36f
        val y2 = cy + iconSize * 0.36f
        val x3 = startX + iconSize
        val y3 = cy - iconSize * 0.32f
        canvas.drawLine(x1, y1, x2, y2, checkPaint)
        canvas.drawLine(x2, y2, x3, y3, checkPaint)

        val baseline = cy - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(displayLabel, startX + iconSize + gap, baseline, textPaint)
    }

    private fun drawStatusText(canvas: Canvas, color: Int) {
        textPaint.color = color
        val textW = textPaint.measureText(displayLabel)
        val x = bodyRect.centerX() - textW / 2f
        val baseline = bodyRect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(displayLabel, x, baseline, textPaint)
    }

    private companion object {
        const val BAR_COUNT = 8
        const val MIN_BAR_LEVEL = 0.14f
        const val PADDING_DP = 6f
        const val DOT_DIAMETER_DP = 30f
        const val FRAME_INTERVAL_NS = 33_333_333L // 30 fps cap
        const val SMOOTH_TAU_SEC = 0.085f
        const val TWO_PI = (2.0 * PI).toFloat()
        const val PULSE_RAD_PER_SEC = TWO_PI / 1.1f
        const val RIPPLE_RAD_PER_SEC = TWO_PI / 0.9f
        const val COLOR_BODY = 0xE8131317.toInt()
        const val COLOR_FOREGROUND = 0xFFF5F5F7.toInt()
        const val COLOR_ALERT = 0xFFFF6961.toInt()
        const val COLOR_ACCENT = 0xFFF45B36.toInt()
    }
}
