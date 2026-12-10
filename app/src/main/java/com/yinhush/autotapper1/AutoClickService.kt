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

        // 一个手势内完成一个点位：
        // - 点击/长按：同一点按下并保持 holdDurationMs
        // - 滑动：起点到终点，duration 即滑动耗时
        // - 双击：同一个 GestureDescription 内两笔，各带 6px 微移（下层 GestureDetector
        //   需要 MOVE 事件才识别双击），第二笔 startTime 用按压时长+间隔错开。
        val type = TapPoint.normalizeType(point.actionType)
        val builder = GestureDescription.Builder()
        val isSwipe = type == TapPoint.TYPE_SWIPE &&
            point.endX >= 0 && point.endY >= 0
        val duration = if (isSwipe) {
            point.swipeDurationMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
        } else {
            point.holdDurationMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
        }
        if (type == TapPoint.TYPE_DOUBLE) {
            // 严格照抄 DslAccessibilityGesture.double()：每笔短按压 16ms + 反向微移，
            // 第二笔的 startTime = 起始(16) + 按压(16) + 间隔(gap)，两笔时间完全错开，
            // 这样下层 GestureDetector 才会识别成一次双击而不是一次长按/多指。
            val slop = TapPoint.DOUBLE_TAP_SLOP_PX.toFloat()
            val press = TapPoint.DOUBLE_TAP_DURATION_MS
            val start = TapPoint.DOUBLE_TAP_START_MS
            val gap = point.doubleGapMs.coerceAtLeast(TapPoint.MIN_TIME_MS)
            val first = Path().apply {
                moveTo(point.x.toFloat(), point.y.toFloat())
                lineTo(point.x - slop, point.y + slop)
            }
            val second = Path().apply {
                moveTo(point.x.toFloat(), point.y.toFloat())
                lineTo(point.x + slop, point.y - slop)
            }
            builder.addStroke(GestureDescription.StrokeDescription(first, start, press))
            builder.addStroke(
                GestureDescription.StrokeDescription(second, start + press + gap, press)
            )
        } else {
            val path = Path().apply {
                moveTo(point.x.toFloat(), point.y.toFloat())
                if (isSwipe) lineTo(point.endX.toFloat(), point.endY.toFloat())
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
        }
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
