package com.nodaysidle.reverseuno.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import com.nodaysidle.reverseuno.ui.BubbleState
import com.nodaysidle.reverseuno.ui.WAVEFORM_BARS
import kotlin.math.abs

/**
 * Accessibility-overlay window hosting the pure-Canvas [FloatingPillView].
 *
 * Uses fixed discrete window sizes per state (44dp×44dp resting dot, 124dp×52dp active pill,
 * 148dp×52dp error/setup) so recording → processing → done performs zero WindowManager relayouts
 * and zero SurfaceFlinger buffer reallocations. Hidden windows set [View.GONE] to drop the
 * SurfaceFlinger layer completely.
 */
class FloatingMicOverlay(
    context: Context,
    private val windowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    private val onTap: () -> Unit,
    private val onHoldStart: () -> Unit,
    private val onHoldEnd: () -> Unit,
    private val onHoldCancel: () -> Unit,
    private val onDismiss: () -> Unit = {},
) : FrameLayout(context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = context.getSharedPreferences("reverseuno", Context.MODE_PRIVATE)
    private val pillView = FloatingPillView(context)

    var state: BubbleState = BubbleState.IDLE
        private set
    /** See [setState]. */
    private var sticky = false
    var expanded: Boolean = false
        private set
    /** Set after a dictation: the pill rests as the dot until the user taps it again. */
    private var latchedClosed = false
    private var message: String = ""
    private val levels = FloatArray(WAVEFORM_BARS)

    private val params: WindowManager.LayoutParams
    private var isAttached = false
    private var initialY = 0
    /** params.x is the distance from this edge, so wider states grow away from it and stay on screen. */
    private var dockedRight = prefs.getBoolean(PREF_DOCKED_RIGHT, true)
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var dragStartScreenX = 0
    private var dragStartScreenY = 0
    private var isDragging = false
    private var isHoldRecording = false
    private val touchSlop = dp(14)
    private var velocityTracker: VelocityTracker? = null
    private var snapAnimator: ValueAnimator? = null

    private var visibleRequested = false
    /** Keyguard showing: hidden whatever the state, as Typeless does. */
    private var locked = false
    /** Top of the keyboard in screen pixels while one is showing. */
    private var keyboardTop: Int? = null
    private val dismissTarget by lazy { DismissTarget(context, windowType) }
    private var overDismiss = false
    private var revealed = false
    private var windowHidden = true
    private var yAnimator: ValueAnimator? = null
    private val concealRunnable = Runnable { conceal() }
    private val holdRunnable = Runnable {
        if (!isDragging) {
            isHoldRecording = true
            onHoldStart()
        }
    }

    init {
        // Dock v2: the idle pill lives at a screen edge, never above the keyboard. The y saved by
        // the old always-above-keyboard build would put it right back there, so drop it once.
        if (prefs.getInt(PREF_DOCK_VERSION, 0) < DOCK_VERSION) {
            prefs.edit().remove(PREF_EDGE_Y).putInt(PREF_DOCK_VERSION, DOCK_VERSION).apply()
        }
        isClickable = true
        clipChildren = false
        visibility = View.GONE

        pillView.alpha = 0f
        pillView.scaleX = HIDDEN_SCALE
        pillView.scaleY = HIDDEN_SCALE
        addView(
            pillView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        val initialSize = pillWindowSizeDp(state)
        params = WindowManager.LayoutParams(
            dp(initialSize.widthDp),
            dp(initialSize.heightDp),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = edgeGravity()
            // Screen coordinates, so y lines up with the IME window bounds.
            fitInsetsTypes = 0
            // Otherwise the window is kept out of the camera cutout band and lands that much lower than y says.
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // First run: tucked against the right edge, away from the keyboard and the field's buttons.
            x = prefs.getInt(PREF_EDGE_OFFSET, dp(12))
            y = prefs.getInt(PREF_EDGE_Y, (screenHeight() * DOCK_Y_FRACTION).toInt())
        }
        updateContentDescription()
    }

    fun show() {
        if (isAttached) return
        runCatching {
            setWindowHidden(!revealed, applyNow = false)
            windowManager.addView(this, params)
            isAttached = true
            post {
                clampToScreen()
                updateLayout()
                if (revealed) {
                    animatePillReveal()
                }
            }
        }
    }

    /** Detaches the window entirely; used only when the bubble is switched off in settings. */
    fun hide() {
        if (!isAttached) return
        removeCallbacks(concealRunnable)
        removeCallbacks(holdRunnable)
        pillView.animate().cancel()
        yAnimator?.cancel()
        snapAnimator?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        dismissTarget.remove()
        runCatching { windowManager.removeView(this) }
        isAttached = false
        revealed = false
        windowHidden = true
        visibility = View.GONE
    }

    /** Carries the visible state over when the window moves to another host (accessibility overlay <-> app overlay). */
    fun adoptFrom(other: FloatingMicOverlay) {
        visibleRequested = other.visibleRequested
        locked = other.locked
        keyboardTop = other.keyboardTop
        latchedClosed = other.latchedClosed
        expanded = other.expanded
        setState(other.state, other.message, other.sticky)
    }

    /** Re-docks at the default spot after [clearSavedPosition]. */
    fun resetPosition() {
        dockedRight = true
        params.gravity = edgeGravity()
        params.x = dp(12)
        moveToY(dockY(), animate = true)
        updateLayout()
    }

    fun setLocked(value: Boolean) {
        if (locked == value) return
        locked = value
        applyVisibility()
    }

    fun setKeyboardTop(top: Int?) {
        if (keyboardTop == top) return
        keyboardTop = top
        applyDock(animate = true)
    }

    /** Requested visibility; a non-idle dictation state keeps the bubble visible regardless. */
    fun setVisible(visible: Boolean) {
        if (visibleRequested == visible) return
        visibleRequested = visible
        applyVisibility()
    }

    /** Kept for BubbleRuntime compatibility; idle always renders as the compact edge dot. */
    fun expand(value: Boolean) {
        if (value) {
            if (latchedClosed) return
        } else {
            latchedClosed = false
        }
        applyExpanded(value)
    }

    /** A tap on the resting dot: open the pill again, since the field is still there. */
    fun openFromDot() {
        latchedClosed = false
        applyExpanded(true)
    }

    private fun applyExpanded(value: Boolean) {
        if (expanded == value) return
        expanded = value
        updateContentDescription()
        applyVisibility()
    }

    /** After a dictation the control goes back to the small dot, at its corner. */
    private fun collapseToDot() {
        latchedClosed = true
        applyExpanded(false)
    }

    /**
     * [stickyState] keeps a state up with no timer (a failed dictation waiting for a retry), but
     * unlike other non-idle states it does not force the pill on screen outside text fields.
     */
    fun setState(newState: BubbleState, text: String = "", stickyState: Boolean = false) {
        val previous = state
        state = newState
        message = text
        sticky = stickyState
        if (newState != BubbleState.RECORDING) levels.fill(0f)

        pillView.updateState(newState, text)

        val targetSize = pillWindowSizeDp(newState)
        val targetW = dp(targetSize.widthDp)
        val targetH = dp(targetSize.heightDp)
        val sizeChanged = params.width != targetW || params.height != targetH
        if (sizeChanged) {
            params.width = targetW
            params.height = targetH
            params.y = dockY()
            clampToScreen()
            updateLayout()
        }

        if (revealed) {
            pillView.animate()
                .alpha(restingAlpha())
                .setDuration(FADE_IN_MS)
                .start()
        }

        updateContentDescription()
        applyVisibility()
        if (!sizeChanged) {
            applyDock(animate = true)
        }
        if (newState == BubbleState.IDLE && previous != BubbleState.IDLE) collapseToDot()
    }

    /** Mic level 0..1 from the recorder; feeds the 30 fps Canvas waveform with zero layout churn. */
    fun pushLevel(normalized: Float) {
        if (state != BubbleState.RECORDING) return
        System.arraycopy(levels, 1, levels, 0, WAVEFORM_BARS - 1)
        levels[WAVEFORM_BARS - 1] = normalized.coerceIn(0f, 1f)
        pillView.updateLevels(levels)
    }

    fun haptic() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun restingAlpha(): Float = if (state != BubbleState.IDLE) 1f else DOT_ALPHA

    private fun applyVisibility() {
        val want = !locked && (visibleRequested || (state != BubbleState.IDLE && !sticky))
        removeCallbacks(concealRunnable)
        when {
            !isAttached -> revealed = want
            want -> reveal()
            revealed -> postDelayed(concealRunnable, HIDE_GRACE_MS)
        }
    }

    private fun reveal() {
        if (revealed) return
        revealed = true
        val wasGone = visibility != View.VISIBLE
        setWindowHidden(false, applyNow = true)
        if (wasGone) {
            // Fresh SurfaceFlinger layer on Android 12/MIUI: set final alpha/scale directly so a
            // pre-surface ViewPropertyAnimator can never leave the pill stuck invisible at alpha 0.
            pillView.animate().cancel()
            pillView.alpha = restingAlpha()
            pillView.scaleX = 1f
            pillView.scaleY = 1f
            pillView.invalidate()
        } else {
            animatePillReveal()
        }
    }

    private fun animatePillReveal() {
        pillView.animate().cancel()
        pillView.animate()
            .alpha(restingAlpha())
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(FADE_IN_MS)
            .withEndAction(null)
            .start()
    }

    private fun conceal() {
        if (!revealed) return
        revealed = false
        pillView.animate().cancel()
        pillView.animate()
            .alpha(0f)
            .scaleX(HIDDEN_SCALE)
            .scaleY(HIDDEN_SCALE)
            .setDuration(FADE_OUT_MS)
            .withEndAction {
                if (!revealed) setWindowHidden(true, applyNow = true)
            }
            .start()
    }

    private fun setWindowHidden(hidden: Boolean, applyNow: Boolean) {
        val targetVis = if (hidden) View.GONE else View.VISIBLE
        val targetAlpha = if (hidden) 0f else 1f
        val targetFlags = if (hidden) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (applyNow && windowHidden == hidden && visibility == targetVis && params.alpha == targetAlpha && params.flags == targetFlags) {
            return
        }
        windowHidden = hidden
        visibility = targetVis
        params.alpha = targetAlpha
        params.flags = targetFlags
        if (applyNow && isAttached) updateLayout()
    }

    private fun applyDock(animate: Boolean) {
        if (isDragging) return
        moveToY(dockY(), animate)
    }

    /** Resting place: the edge y the user dragged it to (default upper third), lifted above a covering keyboard. */
    private fun dockY(): Int {
        val saved = prefs.getInt(PREF_EDGE_Y, (screenHeight() * DOCK_Y_FRACTION).toInt())
        val height = currentWindowHeight()
        return dockedY(saved, minY(), maxY(), height, keyboardTop, dp(KEYBOARD_GAP_DP))
    }

    private fun moveToY(y: Int, animate: Boolean) {
        if (params.y == y) return
        yAnimator?.cancel()
        snapAnimator?.cancel()
        if (!animate || !isAttached) {
            params.y = y
            if (isAttached) updateLayout()
            return
        }
        yAnimator = ValueAnimator.ofInt(params.y, y).apply {
            duration = MOVE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                params.y = it.animatedValue as Int
                updateLayout()
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                yAnimator?.cancel()
                snapAnimator?.cancel()
                isDragging = false
                isHoldRecording = false
                initialY = params.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                animatePressed(true)

                val screenW = screenWidth()
                val bubbleW = currentWindowWidth()
                dragStartScreenX = if (dockedRight) screenW - params.x - bubbleW else params.x
                dragStartScreenY = params.y

                // A sticky retry message still lets you hold to start a new dictation; tap retries.
                if (shouldArmHold(state, sticky)) postDelayed(holdRunnable, HOLD_THRESHOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY
                if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    isDragging = true
                    removeCallbacks(holdRunnable)
                    if (isHoldRecording) {
                        isHoldRecording = false
                        onHoldCancel()
                    }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    overDismiss = false
                    dismissTarget.show()
                }
                if (isDragging) {
                    val screenW = screenWidth()
                    val bubbleW = currentWindowWidth()
                    val bubbleH = currentWindowHeight()
                    val edgeMargin = dp(10)

                    params.gravity = Gravity.TOP or Gravity.START
                    params.x = (dragStartScreenX + dx.toInt()).coerceIn(edgeMargin, screenW - bubbleW - edgeMargin)
                    params.y = (dragStartScreenY + dy.toInt()).coerceIn(minY(), screenHeight() - bubbleH)
                    updateLayout()
                    val over = inDismissZone(params.x + bubbleW / 2, params.y + bubbleH / 2, screenW, screenHeight(), dismissTarget.zoneHeightPx)
                    if (over != overDismiss) {
                        overDismiss = over
                        dismissTarget.setHot(over)
                        if (over) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(holdRunnable)
                animatePressed(false)
                if (isDragging) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val xVel = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    dismissTarget.remove()
                    if (overDismiss) dismissDrop() else endDragWithFling(xVel)
                } else {
                    velocityTracker?.recycle()
                    velocityTracker = null
                    if (isHoldRecording) {
                        isHoldRecording = false
                        onHoldEnd()
                    } else {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onTap()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdRunnable)
                animatePressed(false)
                velocityTracker?.recycle()
                velocityTracker = null
                if (isHoldRecording) {
                    isHoldRecording = false
                    onHoldCancel()
                }
                dismissTarget.remove()
                if (isDragging) {
                    if (overDismiss) dismissDrop() else endDragWithFling(0f)
                }
            }
        }
        return true
    }

    private fun animatePressed(pressed: Boolean) {
        if (!revealed) return
        val target = if (pressed) PRESSED_SCALE else 1f
        pillView.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(if (pressed) 80L else 120L)
            .start()
    }

    /** Dropped on the target: fade out and go back to the saved edge position (not where it was dropped). */
    private fun dismissDrop() {
        isDragging = false
        overDismiss = false
        params.gravity = edgeGravity()
        params.x = dp(10)
        visibleRequested = false
        onDismiss()
        conceal()
        params.y = dockY()
        updateLayout()
    }

    private fun endDragWithFling(xVel: Float) {
        isDragging = false
        val screenW = screenWidth()
        val bubbleW = currentWindowWidth()
        val edgeMargin = dp(10)
        val currentLeft = params.x
        val centerX = currentLeft + bubbleW / 2
        val flingThreshold = dp(350).toFloat()

        dockedRight = when {
            xVel > flingThreshold -> true
            xVel < -flingThreshold -> false
            else -> centerX >= screenW / 2
        }

        val targetScreenX = if (dockedRight) screenW - bubbleW - edgeMargin else edgeMargin
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetScreenX).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                params.x = it.animatedValue as Int
                updateLayout()
            }
            doOnEnd {
                params.gravity = edgeGravity()
                params.x = edgeMargin
                updateLayout()
                prefs.edit()
                    .putInt(PREF_EDGE_Y, params.y)
                    .putInt(PREF_EDGE_OFFSET, edgeMargin)
                    .putBoolean(PREF_DOCKED_RIGHT, dockedRight)
                    .apply()
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                // Dropped over the keyboard: the saved spot is kept for when it closes, but it rests above it now.
                moveToY(dockY(), animate = true)
            }
            start()
        }
    }

    private fun currentWindowWidth(): Int = params.width.takeIf { it > 0 } ?: dp(44)
    private fun currentWindowHeight(): Int = params.height.takeIf { it > 0 } ?: dp(44)

    private fun minY(): Int = dp(44)
    private fun maxY(): Int {
        val bubbleH = currentWindowHeight()
        return (screenHeight() - bubbleH - dp(70)).coerceAtLeast(dp(44))
    }

    private fun edgeGravity(): Int = Gravity.TOP or if (dockedRight) Gravity.END else Gravity.START

    private fun clampToScreen() {
        val margin = dp(10)
        params.x = margin
        params.y = params.y.coerceIn(minY(), maxY())
    }

    private fun updateLayout() {
        if (isAttached) runCatching { windowManager.updateViewLayout(this, params) }
    }

    private fun updateContentDescription() {
        val next = when (state) {
            BubbleState.IDLE -> "Start dictation. Hold to talk."
            BubbleState.RECORDING -> "Stop dictation"
            BubbleState.PROCESSING -> "Transcribing"
            BubbleState.SUCCESS -> "Text inserted"
            BubbleState.COPIED, BubbleState.ERROR, BubbleState.SETUP -> message
        }
        if (contentDescription != next) {
            contentDescription = next
        }
    }

    private fun screenWidth(): Int = windowManager.currentWindowMetrics.bounds.width()
    private fun screenHeight(): Int = windowManager.currentWindowMetrics.bounds.height()
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** Forgets where the user dragged the bubble. */
        fun clearSavedPosition(context: Context) {
            context.getSharedPreferences("reverseuno", Context.MODE_PRIVATE).edit()
                .remove(PREF_EDGE_Y).remove(PREF_EDGE_OFFSET).remove(PREF_DOCKED_RIGHT).apply()
        }

        private const val PREF_EDGE_OFFSET = "floating_bubble_edge_offset"
        private const val PREF_EDGE_Y = "floating_bubble_y"
        private const val PREF_DOCKED_RIGHT = "floating_bubble_docked_right"
        private const val PREF_DOCK_VERSION = "floating_bubble_dock_version"
        private const val HIDE_GRACE_MS = 150L
        private const val FADE_IN_MS = 140L
        private const val FADE_OUT_MS = 110L
        private const val MOVE_MS = 180L
        private const val HOLD_THRESHOLD_MS = 300L
        private const val DOT_ALPHA = 0.85f
        private const val DOCK_Y_FRACTION = 0.28f
        private const val DOCK_VERSION = 2
        private const val KEYBOARD_GAP_DP = 12
        private const val HIDDEN_SCALE = 0.9f
        private const val PRESSED_SCALE = 0.94f
    }
}

/** A press arms hold-to-talk on the resting pill, and on a sticky retry message (hold starts a new dictation). */
internal fun shouldArmHold(state: BubbleState, sticky: Boolean): Boolean = state == BubbleState.IDLE || sticky
