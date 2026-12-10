package com.yinhush.autotapper1

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 点位写入硬闸。脚本运行期间锁定，任何坐标变更（拖动、编辑、配置、方案切换）
 * 都会被拒绝，从数据层杜绝“脚本启动后点位被写坏”。
 */
object PointWriteGuard {
    @Volatile
    var locked: Boolean = false
}

object AutoTapperConfig {
    const val PREFS_NAME = "autotapper_prefs"

    const val KEY_TAP_POINTS = "tap_points"
    const val KEY_INTERVAL_MS = "interval_ms"
    const val KEY_RANDOM_EXTRA_MS = "random_extra_ms"
    const val KEY_REPEAT_COUNT = "repeat_count"
    const val KEY_CONTROLLER_ALPHA = "controller_alpha"
    const val KEY_PROFILES = "automation_profiles"
    const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    const val KEY_THEME_MODE = "theme_mode"
    const val KEY_LANGUAGE_MODE = "language_mode"
    const val KEY_DEFAULT_HOLD_DURATION_MS = "default_hold_duration_ms"
    const val KEY_DEFAULT_POINT_REPEAT = "default_point_repeat"
    const val KEY_DEFAULT_HOLD_ACTION_MS = "default_hold_action_ms"
    const val KEY_DEFAULT_SWIPE_MS = "default_swipe_ms"
    const val KEY_DEFAULT_DOUBLE_GAP_MS = "default_double_gap_ms"

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val LANGUAGE_SYSTEM = "system"
    const val LANGUAGE_CHINESE = "zh-CN"
    const val LANGUAGE_ENGLISH = "en"

    const val KEY_UPDATE_IGNORED_VERSION = "update_ignored_version"
    const val KEY_OVERLAY_MORE_EXPANDED = "overlay_more_expanded"
    const val KEY_MARKERS_HIDDEN = "markers_hidden"

    // Legacy single-point fields, retained only for one-time migration.
    const val KEY_TAP_X = "tap_x"
    const val KEY_TAP_Y = "tap_y"

    const val ACTION_POINT_SELECTED = "com.yinhush.autotapper1.action.POINT_SELECTED"
    const val ACTION_START_CLICKING = "com.yinhush.autotapper1.action.START_CLICKING"
    const val ACTION_PAUSE_CLICKING = "com.yinhush.autotapper1.action.PAUSE_CLICKING"
    const val ACTION_RESUME_CLICKING = "com.yinhush.autotapper1.action.RESUME_CLICKING"
    const val ACTION_STOP_CLICKING = "com.yinhush.autotapper1.action.STOP_CLICKING"
    const val ACTION_SHOW_CONTROLLER = "com.yinhush.autotapper1.action.SHOW_CONTROLLER"
    const val ACTION_START_PICKING = "com.yinhush.autotapper1.action.START_PICKING"
    const val ACTION_STOP_CONTROLLER = "com.yinhush.autotapper1.action.STOP_CONTROLLER"
    const val ACTION_CLICK_STATE_CHANGED = "com.yinhush.autotapper1.action.CLICK_STATE_CHANGED"
    const val ACTION_CONTROLLER_ALPHA_CHANGED = "com.yinhush.autotapper1.action.CONTROLLER_ALPHA_CHANGED"
    const val ACTION_EDIT_POINT = "com.yinhush.autotapper1.action.EDIT_POINT"

    const val EXTRA_TAP_X = "extra_tap_x"
    const val EXTRA_TAP_Y = "extra_tap_y"
    const val EXTRA_IS_CLICKING = "extra_is_clicking"
    const val EXTRA_IS_PAUSED = "extra_is_paused"
    const val EXTRA_START_PICKING = "extra_start_picking"
    const val EXTRA_CURRENT_POINT_INDEX = "extra_current_point_index"
    const val EXTRA_ROUNDS_COMPLETED = "extra_rounds_completed"
    const val EXTRA_POINT_REPEAT_PROGRESS = "extra_point_repeat_progress"
    const val EXTRA_PENDING_ACTION = "extra_pending_action"
    const val EXTRA_POINT_INDEX = "extra_point_index"

    const val PENDING_NONE = 0
    const val PENDING_PAUSE = 1
    const val PENDING_STOP = 2

    fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadPoints(context: Context): List<TapPoint> {
        val prefs = prefs(context)
        val raw = prefs.getString(KEY_TAP_POINTS, null)
        if (raw != null) {
            return parsePoints(raw)
        }

        val legacyX = prefs.getInt(KEY_TAP_X, -1)
        val legacyY = prefs.getInt(KEY_TAP_Y, -1)
        if (legacyX >= 0 && legacyY >= 0) {
            val points = listOf(TapPoint(legacyX, legacyY))
            savePoints(context, points)
            return points
        }
        return emptyList()
    }

    fun savePoints(context: Context, points: List<TapPoint>) {
        if (PointWriteGuard.locked) return
        prefs(context).edit().putString(KEY_TAP_POINTS, pointsToJson(points).toString()).apply()
    }

    fun addPoint(context: Context, x: Int, y: Int): List<TapPoint> =
        addPoint(context, x, y, TapPoint.TYPE_TAP, -1, -1, TapPoint.DEFAULT_SWIPE_DURATION_MS)

    /** 新增点位；动作类型在取点时选择，长按用 600ms，滑动记录起终点与耗时，双击用默认间隔。 */
    fun addPoint(
        context: Context,
        x: Int,
        y: Int,
        actionType: String,
        endX: Int,
        endY: Int,
        swipeDurationMs: Long
    ): List<TapPoint> {
        val type = TapPoint.normalizeType(actionType)
        val hold = if (type == TapPoint.TYPE_HOLD) {
            getDefaultHoldActionMs(context)
        } else {
            getDefaultHoldDuration(context)
        }
        val point = TapPoint(
            x = x,
            y = y,
            repeatCount = getDefaultPointRepeat(context),
            holdDurationMs = hold,
            actionType = type,
            endX = if (type == TapPoint.TYPE_SWIPE) endX else -1,
            endY = if (type == TapPoint.TYPE_SWIPE) endY else -1,
            swipeDurationMs = if (type == TapPoint.TYPE_SWIPE) {
                swipeDurationMs.coerceIn(
                    TapPoint.MIN_SWIPE_DURATION_MS,
                    TapPoint.MAX_SWIPE_DURATION_MS
                )
            } else {
                getDefaultSwipeMs(context)
            },
            doubleGapMs = if (type == TapPoint.TYPE_DOUBLE) {
                getDefaultDoubleGapMs(context)
            } else {
                TapPoint.DEFAULT_DOUBLE_GAP_MS
            }
        )
        val points = loadPoints(context) + point
        savePoints(context, points)
        return points
    }

    fun updatePointAt(context: Context, index: Int, point: TapPoint): List<TapPoint> {
        val points = loadPoints(context)
        if (index !in points.indices) return points
        val updated = points.toMutableList().apply { this[index] = point }
        savePoints(context, updated)
        return updated
    }

    fun removeLastPoint(context: Context): List<TapPoint> {
        val points = loadPoints(context)
        val updated = if (points.isEmpty()) points else points.dropLast(1)
        savePoints(context, updated)
        return updated
    }

    fun clearPoints(context: Context) {
        savePoints(context, emptyList())
    }

    fun removePointAt(context: Context, index: Int): List<TapPoint> {
        val points = loadPoints(context)
        val updated = if (index in points.indices) {
            points.toMutableList().apply { removeAt(index) }
        } else {
            points
        }
        savePoints(context, updated)
        return updated
    }

    fun hasPoints(context: Context): Boolean = loadPoints(context).isNotEmpty()

    fun saveBaseConfig(
        context: Context,
        intervalMs: Long,
        randomExtraMs: Long,
        repeatCount: Int
    ) {
        prefs(context).edit()
            .putLong(KEY_INTERVAL_MS, intervalMs.coerceAtLeast(TapPoint.MIN_TIME_MS))
            .putLong(KEY_RANDOM_EXTRA_MS, randomExtraMs.coerceAtLeast(TapPoint.MIN_TIME_MS))
            .putInt(KEY_REPEAT_COUNT, repeatCount.coerceAtLeast(0))
            .apply()
    }

    /** 恢复全部参数为默认值；不触碰点位数据。 */
    fun resetAllSettings(context: Context) {
        prefs(context).edit()
            .putLong(KEY_INTERVAL_MS, 400L)
            .putLong(KEY_RANDOM_EXTRA_MS, 80L)
            .putInt(KEY_REPEAT_COUNT, 0)
            .putLong(KEY_DEFAULT_HOLD_DURATION_MS, TapPoint.DEFAULT_HOLD_DURATION_MS)
            .putLong(KEY_DEFAULT_HOLD_ACTION_MS, TapPoint.HOLD_DURATION_MS)
            .putLong(KEY_DEFAULT_SWIPE_MS, TapPoint.DEFAULT_SWIPE_DURATION_MS)
            .putLong(KEY_DEFAULT_DOUBLE_GAP_MS, TapPoint.DEFAULT_DOUBLE_GAP_MS)
            .putInt(KEY_DEFAULT_POINT_REPEAT, 1)
            .putFloat(KEY_CONTROLLER_ALPHA, 0.9f)
            .apply()
    }

    fun saveControllerAlpha(context: Context, alpha: Float) {
        prefs(context).edit().putFloat(KEY_CONTROLLER_ALPHA, alpha.coerceIn(0.3f, 1f)).apply()
    }

    fun getControllerAlpha(context: Context): Float =
        prefs(context).getFloat(KEY_CONTROLLER_ALPHA, 0.9f).coerceIn(0.3f, 1f)

    /** 悬浮竖直条是否展开“设置 / 方案 / 保存方案”这一组按钮，默认折叠。 */
    fun getOverlayMoreExpanded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_OVERLAY_MORE_EXPANDED, false)

    fun saveOverlayMoreExpanded(context: Context, expanded: Boolean) {
        prefs(context).edit().putBoolean(KEY_OVERLAY_MORE_EXPANDED, expanded).apply()
    }

    /** 点位标记是否已通过眼睛按钮隐藏；只影响显示，不影响点位数据。 */
    fun areMarkersHidden(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MARKERS_HIDDEN, false)

    fun saveMarkersHidden(context: Context, hidden: Boolean) {
        prefs(context).edit().putBoolean(KEY_MARKERS_HIDDEN, hidden).apply()
    }

    fun getThemeMode(context: Context): String =
        prefs(context).getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM

    fun saveThemeMode(context: Context, mode: String) {
        val safeMode = mode.takeIf {
            it == THEME_SYSTEM || it == THEME_LIGHT || it == THEME_DARK
        } ?: THEME_SYSTEM
        prefs(context).edit().putString(KEY_THEME_MODE, safeMode).apply()
    }

    fun getLanguageMode(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE_MODE, LANGUAGE_SYSTEM) ?: LANGUAGE_SYSTEM

    fun saveLanguageMode(context: Context, mode: String) {
        val safeMode = mode.takeIf {
            it == LANGUAGE_SYSTEM || it == LANGUAGE_CHINESE || it == LANGUAGE_ENGLISH
        } ?: LANGUAGE_SYSTEM
        prefs(context).edit().putString(KEY_LANGUAGE_MODE, safeMode).apply()
    }

    fun getDefaultHoldDuration(context: Context): Long =
        prefs(context).getLong(
            KEY_DEFAULT_HOLD_DURATION_MS,
            TapPoint.DEFAULT_HOLD_DURATION_MS
        ).coerceIn(MIN_HOLD_DURATION_MS, MAX_HOLD_DURATION_MS)

    fun getDefaultPointRepeat(context: Context): Int =
        prefs(context).getInt(KEY_DEFAULT_POINT_REPEAT, 1).coerceIn(1, MAX_POINT_REPEAT)

    fun saveDefaultPointSettings(context: Context, holdDurationMs: Long, repeatCount: Int) {
        prefs(context).edit()
            .putLong(
                KEY_DEFAULT_HOLD_DURATION_MS,
                holdDurationMs.coerceIn(MIN_HOLD_DURATION_MS, MAX_HOLD_DURATION_MS)
            )
            .putInt(KEY_DEFAULT_POINT_REPEAT, repeatCount.coerceIn(1, MAX_POINT_REPEAT))
            .apply()
    }

    fun getDefaultHoldActionMs(context: Context): Long =
        prefs(context).getLong(KEY_DEFAULT_HOLD_ACTION_MS, TapPoint.HOLD_DURATION_MS)
            .coerceIn(MIN_HOLD_DURATION_MS, MAX_HOLD_DURATION_MS)

    fun getDefaultSwipeMs(context: Context): Long =
        prefs(context).getLong(KEY_DEFAULT_SWIPE_MS, TapPoint.DEFAULT_SWIPE_DURATION_MS)
            .coerceIn(TapPoint.MIN_SWIPE_DURATION_MS, TapPoint.MAX_SWIPE_DURATION_MS)

    fun getDefaultDoubleGapMs(context: Context): Long =
        prefs(context).getLong(KEY_DEFAULT_DOUBLE_GAP_MS, TapPoint.DEFAULT_DOUBLE_GAP_MS)
            .coerceIn(TapPoint.MIN_DOUBLE_GAP_MS, TapPoint.MAX_DOUBLE_GAP_MS)

    /**
     * 把默认参数套用到点位：只更新普通点击点位的按压时长，
     * 长按、滑动、双击使用各自独立时长，不被通用按压值覆盖。
     */
    fun applyDefaultPointSettingsToAll(context: Context) {
        val hold = getDefaultHoldDuration(context)
        val repeats = getDefaultPointRepeat(context)
        savePoints(
            context,
            loadPoints(context).map { point ->
                when (TapPoint.normalizeType(point.actionType)) {
                    TapPoint.TYPE_HOLD -> point.copy(repeatCount = repeats)
                    TapPoint.TYPE_SWIPE -> point.copy(repeatCount = repeats)
                    TapPoint.TYPE_DOUBLE -> point.copy(repeatCount = repeats)
                    else -> point.copy(holdDurationMs = hold, repeatCount = repeats)
                }
            }
        )
    }

    fun loadProfiles(context: Context): List<AutomationProfile> {
        val raw = prefs(context).getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    profileFromJson(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun getActiveProfile(context: Context): AutomationProfile? {
        val id = prefs(context).getString(KEY_ACTIVE_PROFILE_ID, null) ?: return null
        return loadProfiles(context).firstOrNull { it.id == id }
    }

    fun isActiveProfileModified(context: Context): Boolean {
        val active = getActiveProfile(context) ?: return false
        val currentPrefs = prefs(context)
        return active.points != loadPoints(context) ||
            active.intervalMs != currentPrefs.getLong(KEY_INTERVAL_MS, 400L).coerceAtLeast(TapPoint.MIN_TIME_MS) ||
            active.randomExtraMs != currentPrefs.getLong(
                KEY_RANDOM_EXTRA_MS,
                80L
            ).coerceAtLeast(0L) ||
            active.repeatCount != currentPrefs.getInt(KEY_REPEAT_COUNT, 0).coerceAtLeast(0)
    }

    fun saveCurrentProfile(context: Context, requestedName: String): AutomationProfile {
        val name = requestedName.trim().take(MAX_PROFILE_NAME_LENGTH).ifBlank { "Profile" }
        val profiles = loadProfiles(context).toMutableList()
        val existingIndex = profiles.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        val existingId = profiles.getOrNull(existingIndex)?.id
        val currentPrefs = prefs(context)
        val profile = AutomationProfile(
            id = existingId ?: UUID.randomUUID().toString(),
            name = name,
            points = loadPoints(context),
            intervalMs = currentPrefs.getLong(KEY_INTERVAL_MS, 400L).coerceAtLeast(TapPoint.MIN_TIME_MS),
            randomExtraMs = currentPrefs.getLong(KEY_RANDOM_EXTRA_MS, 80L)
                .coerceAtLeast(TapPoint.MIN_TIME_MS),
            repeatCount = currentPrefs.getInt(KEY_REPEAT_COUNT, 0).coerceAtLeast(0)
        )
        if (existingIndex >= 0) profiles[existingIndex] = profile else profiles.add(profile)
        saveProfiles(context, profiles)
        currentPrefs.edit().putString(KEY_ACTIVE_PROFILE_ID, profile.id).apply()
        return profile
    }

    fun activateProfile(context: Context, profileId: String): AutomationProfile? {
        val profile = loadProfiles(context).firstOrNull { it.id == profileId } ?: return null
        savePoints(context, profile.points)
        prefs(context).edit()
            .putLong(KEY_INTERVAL_MS, profile.intervalMs)
            .putLong(KEY_RANDOM_EXTRA_MS, profile.randomExtraMs)
            .putInt(KEY_REPEAT_COUNT, profile.repeatCount)
            .putString(KEY_ACTIVE_PROFILE_ID, profile.id)
            .apply()
        return profile
    }

    fun deleteProfile(context: Context, profileId: String): Boolean {
        val profiles = loadProfiles(context)
        val updated = profiles.filterNot { it.id == profileId }
        if (updated.size == profiles.size) return false
        saveProfiles(context, updated)
        val prefs = prefs(context)
        if (prefs.getString(KEY_ACTIVE_PROFILE_ID, null) == profileId) {
            prefs.edit().remove(KEY_ACTIVE_PROFILE_ID).apply()
        }
        return true
    }

    private fun saveProfiles(context: Context, profiles: List<AutomationProfile>) {
        val array = JSONArray().apply { profiles.forEach { put(profileToJson(it)) } }
        prefs(context).edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    private fun profileToJson(profile: AutomationProfile) = JSONObject()
        .put("id", profile.id)
        .put("name", profile.name)
        .put("points", pointsToJson(profile.points))
        .put("intervalMs", profile.intervalMs)
        .put("randomExtraMs", profile.randomExtraMs)
        .put("repeatCount", profile.repeatCount)

    private fun profileFromJson(obj: JSONObject): AutomationProfile? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
        return AutomationProfile(
            id = id,
            name = name,
            points = parsePoints(obj.optJSONArray("points") ?: JSONArray()),
            intervalMs = obj.optLong("intervalMs", 400L).coerceAtLeast(TapPoint.MIN_TIME_MS),
            randomExtraMs = obj.optLong("randomExtraMs", 80L)
                .coerceAtLeast(TapPoint.MIN_TIME_MS),
            repeatCount = obj.optInt("repeatCount", 0).coerceAtLeast(0)
        )
    }

    private fun pointsToJson(points: List<TapPoint>) = JSONArray().apply {
        points.forEach { point ->
            put(
                JSONObject()
                    .put("x", point.x)
                    .put("y", point.y)
                    .put("delayMs", point.delayMs)
                    .put("repeatCount", point.repeatCount)
                    .put("holdDurationMs", point.holdDurationMs)
                    .put("actionType", point.actionType)
                    .put("endX", point.endX)
                    .put("endY", point.endY)
                    .put("swipeDurationMs", point.swipeDurationMs)
                    .put("doubleGapMs", point.doubleGapMs)
            )
        }
    }

    private fun parsePoints(raw: String): List<TapPoint> =
        runCatching { parsePoints(JSONArray(raw)) }.getOrDefault(emptyList())

    private fun parsePoints(array: JSONArray): List<TapPoint> = buildList {
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val x = obj.optInt("x", -1)
            val y = obj.optInt("y", -1)
            if (x >= 0 && y >= 0) {
                add(
                    TapPoint(
                        x = x,
                        y = y,
                        delayMs = obj.optLong("delayMs", 0L).coerceAtLeast(0L),
                        repeatCount = obj.optInt("repeatCount", 1).coerceIn(1, MAX_POINT_REPEAT),
                        holdDurationMs = obj.optLong(
                            "holdDurationMs",
                            TapPoint.DEFAULT_HOLD_DURATION_MS
                        ).coerceIn(MIN_HOLD_DURATION_MS, MAX_HOLD_DURATION_MS),
                        actionType = TapPoint.normalizeType(obj.optString("actionType", null)),
                        endX = obj.optInt("endX", -1),
                        endY = obj.optInt("endY", -1),
                        swipeDurationMs = obj.optLong(
                            "swipeDurationMs",
                            TapPoint.DEFAULT_SWIPE_DURATION_MS
                        ).coerceIn(
                            TapPoint.MIN_SWIPE_DURATION_MS,
                            TapPoint.MAX_SWIPE_DURATION_MS
                        ),
                        doubleGapMs = obj.optLong(
                            "doubleGapMs",
                            TapPoint.DEFAULT_DOUBLE_GAP_MS
                        ).coerceIn(
                            TapPoint.MIN_DOUBLE_GAP_MS,
                            TapPoint.MAX_DOUBLE_GAP_MS
                        )
                    )
                )
            }
        }
    }

    const val MIN_HOLD_DURATION_MS = TapPoint.MIN_TIME_MS
    const val MAX_HOLD_DURATION_MS = TapPoint.MAX_TIME_MS
    const val MAX_POINT_REPEAT = 9_999
    const val MAX_PROFILE_NAME_LENGTH = 32
}
