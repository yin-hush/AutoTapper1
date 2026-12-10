package com.yinhush.autotapper1

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.random.Random

class AutoClickService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var receiverRegistered = false
    private var isClicking = false
    private var isPaused = false
    private var gestureInFlight = false
    /** 双击第一拍标记：为 true 时这笔完成后不推进点位，而是延迟派发第二拍。 */
    private var doubleFirstStroke = false
    private var pendingAction = AutoTapperConfig.PENDING_NONE
    private var sessionGeneration = 0
    private var roundsCompleted = 0
    private var pointIndex = 0
    private var pointRepeatProgress = 0

    private var points: List<TapPoint> = emptyList()
    private var intervalMs = 400L
    private var randomExtraMs = 80L
    private var repeatCount = 0

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AutoTapperConfig.ACTION_START_CLICKING -> startClicking()
                AutoTapperConfig.ACTION_PAUSE_CLICKING -> pauseClicking()
                AutoTapperConfig.ACTION_RESUME_CLICKING -> resumeClicking()
                AutoTapperConfig.ACTION_STOP_CLICKING -> {
                    if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) {
                        requestStop()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        registerControlReceiver()
        broadcastClickState()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        finishStop(showToast = false, message = null)
    }

    override fun onDestroy() {
        finishStop(showToast = false, message = null)
        unregisterControlReceiver()
        super.onDestroy()
    }

    /** 手势结束；触碰悬浮窗即停由 OverlayService 在触摸层直接处理。 */
    private fun releaseGesture() {
        gestureInFlight = false
    }

    /** secondStroke=true 表示这是双击的第二拍。 */
    private fun performClick(secondStroke: Boolean = false) {
        if (!isClicking) {
            return
        }

        if (points.isEmpty()) {
            finishStop(showToast = true, message = getString(R.string.point_required))
            return
        }

        if (repeatCount > 0 && roundsCompleted >= repeatCount) {
            finishStop(showToast = false, message = null)
            return
        }

        val point = points[pointIndex]
        broadcastClickState()
        val generation = sessionGeneration

        // 每次只派发【一笔独立手势】：
        // - 点击/长按：同一点按下并保持 holdDurationMs
        // - 滑动：起点到终点，duration 即滑动耗时
        // - 双击：不在同一手势里放两笔（系统当成多指），而是先发一笔 25ms 短点击，
        //   完成后再单独派发第二笔，两次按下间隔稳定落在系统 300ms 双击窗口内（Assists 方案）。
        val type = TapPoint.normalizeType(point.actionType)
        val isDouble = type == TapPoint.TYPE_DOUBLE
        val isSwipe = type == TapPoint.TYPE_SWIPE &&
            point.endX >= 0 && point.endY >= 0
        val duration = when {
            isDouble -> TapPoint.DOUBLE_TAP_DURATION_MS
            isSwipe -> point.swipeDurationMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
            else -> point.holdDurationMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
        }
        val path = Path().apply {
            moveTo(point.x.toFloat(), point.y.toFloat())
            if (isSwipe) lineTo(point.endX.toFloat(), point.endY.toFloat())
        }
        val gesture: GestureDescription = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

        // 双击第一拍：完成后延迟派发第二拍；第二拍及非双击正常推进点位。
        doubleFirstStroke = isDouble && !secondStroke
        gestureInFlight = true
        val dispatched: Boolean = try {
            dispatchGesture(
                gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    super.onCompleted(gestureDescription)
                    releaseGesture()
                    if (generation != sessionGeneration) {
                        if (isClicking) performClick()
                        return
                    }
                    if (!isClicking && !isPaused &&
                        pendingAction == AutoTapperConfig.PENDING_NONE
                    ) {
                        return
                    }

                    if (pendingAction == AutoTapperConfig.PENDING_STOP) {
                        finishStop(showToast = false, message = null)
                        return
                    }

                    // 双击第一拍完成：不推进点位，间隔 doubleGapMs 后单独派发第二拍。
                    // 两次是独立的 dispatchGesture，下层才会识别为真正的双击。
                    if (doubleFirstStroke) {
                        doubleFirstStroke = false
                        val gap = point.doubleGapMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
                        handler.postDelayed({
                            if (generation != sessionGeneration || !isClicking || isPaused) return@postDelayed
                            if (pendingAction != AutoTapperConfig.PENDING_NONE) return@postDelayed
                            performClick(secondStroke = true)
                        }, gap)
                        return
                    }

                    pointRepeatProgress++
                    if (pointRepeatProgress >= point.repeatCount) {
                        pointRepeatProgress = 0
                        pointIndex++
                        if (pointIndex >= points.size) {
                            pointIndex = 0
                            roundsCompleted++
                        }
                    }
                    broadcastClickState()

                    if (repeatCount > 0 && roundsCompleted >= repeatCount) {
                        finishStop(showToast = false, message = null)
                        return
                    }

                    if (pendingAction == AutoTapperConfig.PENDING_PAUSE) {
                        pendingAction = AutoTapperConfig.PENDING_NONE
                        isPaused = true
                        broadcastClickState()
                        return
                    }

                    if (isPaused) return

                    val randomDelay: Long = if (randomExtraMs > 0) {
                        Random.nextLong(randomExtraMs + 1)
                    } else {
                        0L
                    }
                    val pointDelay = point.delayMs.takeIf { it > 0L } ?: intervalMs
                    scheduleNextClick(pointDelay + randomDelay)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    super.onCancelled(gestureDescription)
                    releaseGesture()
                    if (generation != sessionGeneration) return
                    if (pendingAction == AutoTapperConfig.PENDING_STOP) {
                        finishStop(showToast = false, message = null)
                    } else if (pendingAction == AutoTapperConfig.PENDING_PAUSE) {
                        pendingAction = AutoTapperConfig.PENDING_NONE
                        isPaused = true
                        broadcastClickState()
                    } else {
                        finishStop(
                            showToast = true,
                            message = getString(R.string.click_cancelled)
                        )
                    }
                }
            },
                null
            )
        } catch (t: Throwable) {
            false
        }

        if (!dispatched) {
            releaseGesture()
            finishStop(showToast = true, message = getString(R.string.click_dispatch_failed))
        }
    }

    private fun startClicking() {
        if (pendingAction == AutoTapperConfig.PENDING_STOP) return
        if (pendingAction == AutoTapperConfig.PENDING_PAUSE) {
            resumeClicking()
            return
        }
        if (isPaused) {
            resumeClicking()
            return
        }
        points = AutoTapperConfig.loadPoints(this)
        intervalMs = AutoTapperConfig.prefs(this)
            .getLong(AutoTapperConfig.KEY_INTERVAL_MS, 400L)
            .coerceAtLeast(TapPoint.MIN_TIME_MS)
        randomExtraMs = AutoTapperConfig.prefs(this)
            .getLong(AutoTapperConfig.KEY_RANDOM_EXTRA_MS, 80L)
            .coerceAtLeast(TapPoint.MIN_TIME_MS)
        repeatCount = AutoTapperConfig.prefs(this)
            .getInt(AutoTapperConfig.KEY_REPEAT_COUNT, 0).coerceAtLeast(0)

        if (points.isEmpty()) {
            Toast.makeText(this, R.string.point_required, Toast.LENGTH_SHORT).show()
            return
        }

        roundsCompleted = 0
        pointIndex = 0
        pointRepeatProgress = 0
        doubleFirstStroke = false
        sessionGeneration++
        pendingAction = AutoTapperConfig.PENDING_NONE
        isClicking = true
        isPaused = false
        PointWriteGuard.locked = true
        broadcastClickState()
        clearPendingClicks()
        if (!gestureInFlight) performClick()
    }

    private fun pauseClicking() {
        if (!isClicking) return
        isClicking = false
        clearPendingClicks()
        if (gestureInFlight) {
            pendingAction = AutoTapperConfig.PENDING_PAUSE
            isPaused = false
            broadcastClickState()
        } else {
            pendingAction = AutoTapperConfig.PENDING_NONE
            isPaused = true
            broadcastClickState()
        }
    }

    private fun resumeClicking() {
        if (pendingAction == AutoTapperConfig.PENDING_STOP) return
        if (pendingAction == AutoTapperConfig.PENDING_PAUSE) {
            pendingAction = AutoTapperConfig.PENDING_NONE
            isPaused = false
            isClicking = true
            broadcastClickState()
            return
        }
        if (!isPaused) return
        isPaused = false
        isClicking = true
        broadcastClickState()
        if (!gestureInFlight) performClick()
    }

    private fun requestStop() {
        clearPendingClicks()
        if (gestureInFlight) {
            isClicking = false
            isPaused = false
            pendingAction = AutoTapperConfig.PENDING_STOP
            broadcastClickState()
        } else {
            finishStop(showToast = false, message = null)
        }
    }

    private fun finishStop(showToast: Boolean, message: String?) {
        val wasActive = isClicking || isPaused ||
            pendingAction != AutoTapperConfig.PENDING_NONE
        isClicking = false
        isPaused = false
        pendingAction = AutoTapperConfig.PENDING_NONE
        sessionGeneration++
        clearPendingClicks()
        pointRepeatProgress = 0
        doubleFirstStroke = false
        releaseGesture()
        PointWriteGuard.locked = false
        broadcastClickState()

        if (showToast && (wasActive || !message.isNullOrBlank())) {
            Toast.makeText(this, message ?: getString(R.string.click_stopped), Toast.LENGTH_SHORT)
                .show()
        }
    }

    private fun scheduleNextClick(delayMs: Long) {
        handler.postDelayed({ performClick() }, delayMs)
    }

    private fun clearPendingClicks() {
        handler.removeCallbacksAndMessages(null)
    }

    private fun broadcastClickState() {
        val isActive = isClicking || isPaused ||
            pendingAction != AutoTapperConfig.PENDING_NONE
        sendBroadcast(
            Intent(AutoTapperConfig.ACTION_CLICK_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(AutoTapperConfig.EXTRA_IS_CLICKING, isClicking)
                .putExtra(AutoTapperConfig.EXTRA_IS_PAUSED, isPaused)
                .putExtra(
                    AutoTapperConfig.EXTRA_CURRENT_POINT_INDEX,
                    if (isActive) pointIndex else -1
                )
                .putExtra(AutoTapperConfig.EXTRA_ROUNDS_COMPLETED, roundsCompleted)
                .putExtra(AutoTapperConfig.EXTRA_POINT_REPEAT_PROGRESS, pointRepeatProgress)
                .putExtra(AutoTapperConfig.EXTRA_PENDING_ACTION, pendingAction)
        )
    }

    private fun registerControlReceiver() {
        if (receiverRegistered) {
            return
        }

        val filter = IntentFilter().apply {
            addAction(AutoTapperConfig.ACTION_START_CLICKING)
            addAction(AutoTapperConfig.ACTION_PAUSE_CLICKING)
            addAction(AutoTapperConfig.ACTION_RESUME_CLICKING)
            addAction(AutoTapperConfig.ACTION_STOP_CLICKING)
        }
        ContextCompat.registerReceiver(
            this,
            controlReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterControlReceiver() {
        if (!receiverRegistered) {
            return
        }

        unregisterReceiver(controlReceiver)
        receiverRegistered = false
    }
}
