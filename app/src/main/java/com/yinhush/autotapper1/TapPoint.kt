package com.yinhush.autotapper1

data class TapPoint(
    val x: Int,
    val y: Int,
    /** 0 means use the global interval. */
    val delayMs: Long = 0L,
    val repeatCount: Int = 1,
    val holdDurationMs: Long = DEFAULT_HOLD_DURATION_MS,
    /** 动作类型：点击 / 长按 / 滑动 / 双击。 */
    val actionType: String = TYPE_TAP,
    /** 滑动终点；仅 actionType 为 TYPE_SWIPE 时有效。 */
    val endX: Int = -1,
    val endY: Int = -1,
    /** 滑动持续时间，即从起点滑到终点所需毫秒数。 */
    val swipeDurationMs: Long = DEFAULT_SWIPE_DURATION_MS,
    /** 双击两次按下之间的间隔，单位毫秒。 */
    val doubleGapMs: Long = DEFAULT_DOUBLE_GAP_MS
) {
    companion object {
        const val TYPE_TAP = "tap"
        const val TYPE_HOLD = "hold"
        const val TYPE_SWIPE = "swipe"
        const val TYPE_DOUBLE = "double"

        /** 所有时间参数的统一最小下限；不再设置上限。 */
        const val MIN_TIME_MS = 5L
        const val MAX_TIME_MS = 2_147_483_647L

        const val DEFAULT_HOLD_DURATION_MS = 40L
        /** Android 系统长按阈值约 400ms，常见点击器 500ms；留余量用 600ms。 */
        const val HOLD_DURATION_MS = 600L
        /** 滑动持续时间建议 300ms 以上，默认 400ms。 */
        const val DEFAULT_SWIPE_DURATION_MS = 400L
        const val MIN_SWIPE_DURATION_MS = MIN_TIME_MS
        const val MAX_SWIPE_DURATION_MS = MAX_TIME_MS

        /**
         * 双击参数严格照抄 Android 无障碍社区验证过的实现（DslAccessibilityGesture）：
         * 每一笔按压必须很短（16ms），否则下层把它当成两次长按而非双击；
         * 首笔延迟 16ms；每笔附带 5~10px 微移产生 MOVE 事件才被识别为双击。
         */
        const val DOUBLE_TAP_DURATION_MS = 16L
        const val DOUBLE_TAP_START_MS = 16L
        /** 两笔之间的间隔，默认 60ms（权威值），可调但下限 5ms。 */
        const val DEFAULT_DOUBLE_GAP_MS = 60L
        const val MIN_DOUBLE_GAP_MS = MIN_TIME_MS
        const val MAX_DOUBLE_GAP_MS = MAX_TIME_MS

        /** 双击每笔附带的微小位移，GestureDetector 需要 MOVE 事件才识别为双击。 */
        const val DOUBLE_TAP_SLOP_PX = 6L

        fun normalizeType(type: String?): String = when (type) {
            TYPE_HOLD -> TYPE_HOLD
            TYPE_SWIPE -> TYPE_SWIPE
            TYPE_DOUBLE -> TYPE_DOUBLE
            else -> TYPE_TAP
        }
    }
}
