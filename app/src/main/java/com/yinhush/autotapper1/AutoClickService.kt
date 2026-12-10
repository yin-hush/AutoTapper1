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
    /** 双击第二拍：true 表示下一次 performClick 只派发第二下、完成后再推进点位。 */
    private var doubleSecondBeat = false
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

    private fun performClick() {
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

        // 每次只派发一个手势：
        // - 点击/长按：同一点按下并保持 holdDurationMs
        // - 滑动：起点到终点，duration 即滑动耗时
        // - 双击：拆成两次"独立"点击，间隔 doubleGapMs；第一下完成后延迟再发第二下，
        //   这样下层应用能识别成真正的双击（同一个 gesture 里的两笔会被当成一次连续手势）。
        val type = TapPoint.normalizeType(point.actionType)
        val builder = GestureDescription.Builder()
        val isSwipe = type == TapPoint.TYPE_SWIPE &&
            point.endX >= 0 && point.endY >= 0
        val path = Path().apply {
            moveTo(point.x.toFloat(), point.y.toFloat())
            if (isSwipe) lineTo(point.endX.toFloat(), point.endY.toFloat())
        }
        val duration = if (isSwipe) {
            point.swipeDurationMs.coerceIn(
                TapPoint.MIN_SWIPE_DURATION_MS,
                TapPoint.MAX_SWIPE_DURATION_MS
            )
        } else if (type == TapPoint.TYPE_DOUBLE) {
            point.holdDurationMs.coerceAtLeast(TapPoint.DEFAULT_HOLD_DURATION_MS)
        } else {
            point.holdDurationMs.coerceAtLeast(TapPoint.DEFAULT_HOLD_DURATION_MS)
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
        val gesture: GestureDescription = builder.build()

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

                    // 双击第一拍完成：间隔 doubleGapMs 后单独派发第二拍，本拍不推进点位。
                    if (type == TapPoint.TYPE_DOUBLE && !doubleSecondBeat) {
                        doubleSecondBeat = true
                        val gap = point.doubleGapMs.coerceIn(
                            TapPoint.MIN_DOUBLE_GAP_MS,
                            TapPoint.MAX_DOUBLE_GAP_MS
                        )
                        handler.postDelayed({ performClick() }, gap)
                        return
                    }
                    // 第二拍完成，清标志后按正常流程推进点位。
                    if (type == TapPoint.TYPE_DOUBLE && doubleSecondBeat) {
                        doubleSecondBeat = false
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
            .getLong(AutoTapperConfig.KEY_INTERVAL_MS, 400L).coerceAtLeast(100L)
        randomExtraMs = AutoTapperConfig.prefs(this)
            .getLong(AutoTapperConfig.KEY_RANDOM_EXTRA_MS, 80L).coerceAtLeast(0L)
        repeatCount = AutoTapperConfig.prefs(this)
            .getInt(AutoTapperConfig.KEY_REPEAT_COUNT, 0).coerceAtLeast(0)

        if (points.isEmpty()) {
            Toast.makeText(this, R.string.point_required, Toast.LENGTH_SHORT).show()
            return
        }

        roundsCompleted = 0
        pointIndex = 0
        pointRepeatProgress = 0
        doubleSecondBeat = false
        sessionGeneration++
        pendingAction = AutoTapperConfig.PENDING_NONE
        isClicking = true
        isPaused = false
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
        doubleSecondBeat = false
        releaseGesture()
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
