package com.yinhush.autotapper1

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity() {

    private lateinit var dotOverlay: View
    private lateinit var dotAccessibility: View
    private lateinit var tvOverlayState: TextView
    private lateinit var tvAccessibilityState: TextView
    private lateinit var rvPoints: RecyclerView
    private lateinit var tvPointsEmpty: TextView
    private lateinit var tvPointsCount: TextView
    private lateinit var tvConfigSummary: TextView
    private lateinit var tvVersion: TextView
    private lateinit var etIntervalMs: EditText
    private lateinit var etRandomExtraMs: EditText
    private lateinit var etRepeatCount: EditText
    private lateinit var etDefaultHoldMs: EditText
    private lateinit var etDefaultPointRepeat: EditText
    private lateinit var etDefaultDoubleGap: EditText
    private lateinit var etDefaultHoldAction: EditText
    private lateinit var etDefaultSwipe: EditText
    private lateinit var sliderControllerAlpha: Slider
    private lateinit var tvControllerAlphaValue: TextView
    private lateinit var tvProfileName: TextView
    private lateinit var btnProfileSave: MaterialButton
    private lateinit var rvProfiles: RecyclerView
    private lateinit var tvProfilesEmpty: TextView
    private lateinit var configContent: View
    private lateinit var profilesContent: View
    private lateinit var configArrow: ImageView
    private lateinit var profilesArrow: ImageView
    private lateinit var permissionCard: View
    private lateinit var overlayPermissionRow: View
    private lateinit var accessibilityPermissionRow: View

    private var pointReceiverRegistered = false
    private var isCheckingUpdate = false
    private var isLoadingConfig = false
    private var points: List<TapPoint> = emptyList()
    private lateinit var pointsAdapter: PointListAdapter
    private lateinit var profilesAdapter: ProfileListAdapter
    private var configExpanded = false
    private var profilesExpanded = false

    private val pointReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AutoTapperConfig.ACTION_POINT_SELECTED -> loadAndShowPoints()
                AutoTapperConfig.ACTION_CONTROLLER_ALPHA_CHANGED -> refreshControllerAlpha()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyLanguagePreference()
        applyThemePreference()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dotOverlay = findViewById(R.id.dot_overlay)
        dotAccessibility = findViewById(R.id.dot_accessibility)
        tvOverlayState = findViewById(R.id.tv_overlay_state)
        tvAccessibilityState = findViewById(R.id.tv_accessibility_state)
        rvPoints = findViewById(R.id.rv_points)
        tvPointsEmpty = findViewById(R.id.tv_points_empty)
        tvPointsCount = findViewById(R.id.tv_points_count)
        tvConfigSummary = findViewById(R.id.tv_config_summary)
        tvVersion = findViewById(R.id.tv_version)
        etIntervalMs = findViewById(R.id.et_interval_ms)
        etRandomExtraMs = findViewById(R.id.et_random_extra_ms)
        etRepeatCount = findViewById(R.id.et_repeat_count)
        etDefaultHoldMs = findViewById(R.id.et_default_hold_ms)
        etDefaultPointRepeat = findViewById(R.id.et_default_point_repeat)
        etDefaultDoubleGap = findViewById(R.id.et_default_double_gap)
        etDefaultHoldAction = findViewById(R.id.et_default_hold_action_ms)
        etDefaultSwipe = findViewById(R.id.et_default_swipe_ms)
        sliderControllerAlpha = findViewById(R.id.slider_controller_alpha)
        tvControllerAlphaValue = findViewById(R.id.tv_controller_alpha_value)
        tvProfileName = findViewById(R.id.tv_profile_name)
        btnProfileSave = findViewById(R.id.btn_profile_save)
        rvProfiles = findViewById(R.id.rv_profiles)
        tvProfilesEmpty = findViewById(R.id.tv_profiles_empty)
        configContent = findViewById(R.id.group_config_content)
        profilesContent = findViewById(R.id.group_profiles_content)
        configArrow = findViewById(R.id.arrow_config)
        profilesArrow = findViewById(R.id.arrow_profiles)
        permissionCard = findViewById(R.id.card_permissions)
        overlayPermissionRow = findViewById(R.id.row_overlay_permission)
        accessibilityPermissionRow = findViewById(R.id.row_accessibility_permission)

        pointsAdapter = PointListAdapter(
            onEdit = { index -> showPointEditor(index) },
            onDelete = { index -> deletePoint(index) }
        )
        rvPoints.layoutManager = LinearLayoutManager(this)
        rvPoints.adapter = pointsAdapter
        rvPoints.itemAnimator = DefaultItemAnimator()
        profilesAdapter = ProfileListAdapter(
            onLoad = { profile -> activateProfile(profile.id) },
            onEdit = { profile ->
                activateProfile(profile.id)
                if (!configExpanded) toggleConfigDrawer()
            },
            onDelete = { profile -> confirmDeleteProfile(profile) }
        )
        rvProfiles.layoutManager = LinearLayoutManager(this)
        rvProfiles.adapter = profilesAdapter
        rvProfiles.itemAnimator = DefaultItemAnimator()

        findViewById<View>(R.id.btn_grant_overlay).setOnClickListener {
            PermissionUtils.requestOverlayPermission(this)
        }
        findViewById<View>(R.id.btn_grant_accessibility).setOnClickListener {
            PermissionUtils.requestAccessibilityPermission(this)
        }
        findViewById<View>(R.id.btn_open_controller).setOnClickListener {
            openFloatingController()
        }
        findViewById<View>(R.id.btn_check_update).setOnClickListener {
            startUpdateCheck()
        }
        findViewById<View>(R.id.btn_theme).setOnClickListener { showThemeDialog() }
        findViewById<View>(R.id.btn_language).setOnClickListener { showLanguageDialog() }
        findViewById<View>(R.id.btn_tutorial).setOnClickListener {
            startActivity(Intent(this, TutorialActivity::class.java))
        }
        btnProfileSave.setOnClickListener {
            showSaveProfileDialog()
        }
        findViewById<View>(R.id.btn_toggle_config).setOnClickListener {
            toggleConfigDrawer()
        }
        findViewById<View>(R.id.btn_toggle_profiles).setOnClickListener {
            toggleProfilesDrawer()
        }
        findViewById<View>(R.id.btn_apply_point_defaults).setOnClickListener {
            applyPointDefaults()
        }
        findViewById<View>(R.id.btn_reset_settings).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.reset_settings)
                .setMessage(R.string.reset_settings_confirm)
                .setPositiveButton(R.string.reset_settings) { _, _ ->
                    AutoTapperConfig.resetAllSettings(this)
                    loadSavedConfig()
                    Toast.makeText(this, R.string.reset_settings_done, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        sliderControllerAlpha.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                AutoTapperConfig.saveControllerAlpha(this, value)
                tvControllerAlphaValue.text = getString(R.string.controller_alpha_value, value * 100)
                sendBroadcast(
                    Intent(AutoTapperConfig.ACTION_CONTROLLER_ALPHA_CHANGED).setPackage(packageName)
                )
            }
        }

        tvVersion.text = getString(R.string.version_label, BuildConfig.VERSION_NAME)

        etIntervalMs.doAfterTextChanged { onBaseConfigChanged() }
        etRandomExtraMs.doAfterTextChanged { onBaseConfigChanged() }
        etRepeatCount.doAfterTextChanged { onBaseConfigChanged() }

        loadSavedConfig()
        updateStatus()
    }

    override fun onStart() {
        super.onStart()
        registerPointReceiver()
    }

    override fun onResume() {
        super.onResume()
        loadSavedConfig()
        updateStatus()
    }

    override fun onStop() {
        super.onStop()
        unregisterPointReceiver()
    }

    private fun loadSavedConfig() {
        isLoadingConfig = true
        val prefs = AutoTapperConfig.prefs(this)
        etIntervalMs.setText(prefs.getLong(AutoTapperConfig.KEY_INTERVAL_MS, 400L).toString())
        etRandomExtraMs.setText(
            prefs.getLong(AutoTapperConfig.KEY_RANDOM_EXTRA_MS, 80L).toString()
        )
        etRepeatCount.setText(prefs.getInt(AutoTapperConfig.KEY_REPEAT_COUNT, 0).toString())
        etDefaultHoldMs.setText(AutoTapperConfig.getDefaultHoldDuration(this).toString())
        etDefaultPointRepeat.setText(AutoTapperConfig.getDefaultPointRepeat(this).toString())
        etDefaultDoubleGap.setText(AutoTapperConfig.getDefaultDoubleGapMs(this).toString())
        etDefaultHoldAction.setText(AutoTapperConfig.getDefaultHoldActionMs(this).toString())
        etDefaultSwipe.setText(AutoTapperConfig.getDefaultSwipeMs(this).toString())

        val alpha = AutoTapperConfig.getControllerAlpha(this)
        sliderControllerAlpha.value = alpha
        tvControllerAlphaValue.text = getString(R.string.controller_alpha_value, alpha * 100)
        isLoadingConfig = false
        updateConfigSummary()
        refreshActiveProfile()
    }

    private fun refreshControllerAlpha() {
        val alpha = AutoTapperConfig.getControllerAlpha(this)
        sliderControllerAlpha.value = alpha
        tvControllerAlphaValue.text = getString(R.string.controller_alpha_value, alpha * 100)
    }

    private fun updateStatus() {
        val overlayGranted = PermissionUtils.isOverlayPermissionGranted(this)
        val accessibilityGranted = PermissionUtils.isAccessibilityServiceEnabled(
            this,
            AutoClickService::class.java
        )
        overlayPermissionRow.visibility = if (overlayGranted) View.GONE else View.VISIBLE
        accessibilityPermissionRow.visibility =
            if (accessibilityGranted) View.GONE else View.VISIBLE
        permissionCard.visibility =
            if (overlayGranted && accessibilityGranted) View.GONE else View.VISIBLE
        updatePermissionRow(
            dotOverlay,
            tvOverlayState,
            R.string.overlay_permission_state,
            overlayGranted
        )
        updatePermissionRow(
            dotAccessibility,
            tvAccessibilityState,
            R.string.accessibility_permission_state,
            accessibilityGranted
        )
        loadAndShowPoints()
        refreshActiveProfile()
    }

    private fun onBaseConfigChanged() {
        updateConfigSummary()
        if (isLoadingConfig) return
        val interval = etIntervalMs.text.toString().toLongOrNull() ?: return
        val randomExtra = etRandomExtraMs.text.toString().toLongOrNull() ?: return
        val rounds = etRepeatCount.text.toString().toIntOrNull() ?: return
        AutoTapperConfig.saveBaseConfig(this, interval, randomExtra, rounds)
        refreshActiveProfile()
    }

    private fun applyPointDefaults() {
        val hold = etDefaultHoldMs.text.toString().toLongOrNull()
        val repeats = etDefaultPointRepeat.text.toString().toIntOrNull()
        val gap = etDefaultDoubleGap.text.toString().toLongOrNull()
        val holdAction = etDefaultHoldAction.text.toString().toLongOrNull()
        val swipe = etDefaultSwipe.text.toString().toLongOrNull()
        val valid = hold != null && hold in AutoTapperConfig.MIN_HOLD_DURATION_MS..
            AutoTapperConfig.MAX_HOLD_DURATION_MS && repeats != null &&
            repeats in 1..AutoTapperConfig.MAX_POINT_REPEAT &&
            gap != null && gap in TapPoint.MIN_DOUBLE_GAP_MS..TapPoint.MAX_DOUBLE_GAP_MS &&
            holdAction != null && holdAction in AutoTapperConfig.MIN_HOLD_DURATION_MS..
            AutoTapperConfig.MAX_HOLD_DURATION_MS &&
            swipe != null && swipe in TapPoint.MIN_SWIPE_DURATION_MS..TapPoint.MAX_SWIPE_DURATION_MS
        if (!valid) {
            Toast.makeText(this, R.string.point_defaults_invalid, Toast.LENGTH_LONG).show()
            return
        }
        AutoTapperConfig.saveDefaultPointSettings(this, hold!!, repeats!!)
        AutoTapperConfig.prefs(this).edit()
            .putLong(AutoTapperConfig.KEY_DEFAULT_DOUBLE_GAP_MS, gap!!)
            .putLong(AutoTapperConfig.KEY_DEFAULT_HOLD_ACTION_MS, holdAction!!)
            .putLong(AutoTapperConfig.KEY_DEFAULT_SWIPE_MS, swipe!!)
            .apply()
        AutoTapperConfig.applyDefaultPointSettingsToAll(this)
        loadAndShowPoints()
        sendBroadcast(Intent(AutoTapperConfig.ACTION_POINT_SELECTED).setPackage(packageName))
    }

    private fun toggleConfigDrawer() {
        configExpanded = !configExpanded
        animateDrawer(configContent, configArrow, configExpanded)
    }

    private fun toggleProfilesDrawer() {
        profilesExpanded = !profilesExpanded
        if (profilesExpanded) refreshProfilesList()
        animateDrawer(profilesContent, profilesArrow, profilesExpanded)
    }

    private fun animateDrawer(content: View, arrow: ImageView, expanded: Boolean) {
        arrow.animate().rotation(if (expanded) 180f else 0f).setDuration(180L).start()
        if (expanded) {
            content.visibility = View.VISIBLE
            content.alpha = 0f
            content.translationY = -8f
            content.animate().alpha(1f).translationY(0f).setDuration(200L).start()
        } else {
            content.animate()
                .alpha(0f)
                .translationY(-8f)
                .setDuration(160L)
                .withEndAction { content.visibility = View.GONE }
                .start()
        }
    }

    private fun refreshActiveProfile() {
        val active = AutoTapperConfig.getActiveProfile(this)
        tvProfileName.text = when {
            active == null -> getString(R.string.profile_none)
            AutoTapperConfig.isActiveProfileModified(this) ->
                getString(R.string.profile_modified, active.name)
            else -> active.name
        }
        btnProfileSave.setText(
            if (active != null && AutoTapperConfig.isActiveProfileModified(this)) {
                R.string.profile_update
            } else {
                R.string.profile_save
            }
        )
        refreshProfilesList()
    }

    private fun refreshProfilesList() {
        val profiles = AutoTapperConfig.loadProfiles(this)
        val activeId = AutoTapperConfig.getActiveProfile(this)?.id
        profilesAdapter.submitProfiles(profiles, activeId)
        val empty = profiles.isEmpty()
        tvProfilesEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        rvProfiles.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun updatePermissionRow(dot: View, textView: TextView, templateRes: Int, granted: Boolean) {
        textView.text = getString(
            templateRes,
            getString(if (granted) R.string.permission_granted else R.string.permission_missing)
        )
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (granted) R.color.success else R.color.danger
                )
            )
        }
    }

    private fun loadAndShowPoints() {
        points = AutoTapperConfig.loadPoints(this)
        pointsAdapter.submitPoints(points)
        val empty = points.isEmpty()
        tvPointsEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        rvPoints.visibility = if (empty) View.GONE else View.VISIBLE
        tvPointsCount.text = getString(R.string.points_count_badge, points.size)
        updateConfigSummary()
        refreshActiveProfile()
    }

    private fun deletePoint(index: Int) {
        val current = AutoTapperConfig.loadPoints(this)
        if (index !in current.indices) {
            return
        }
        sendBroadcast(Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName))
        AutoTapperConfig.removePointAt(this, index)
        points = AutoTapperConfig.loadPoints(this)
        pointsAdapter.removeItem(index)
        tvPointsEmpty.visibility = if (points.isEmpty()) View.VISIBLE else View.GONE
        rvPoints.visibility = if (points.isEmpty()) View.GONE else View.VISIBLE
        tvPointsCount.text = getString(R.string.points_count_badge, points.size)
        updateConfigSummary()
    }

    private fun showPointEditor(index: Int) {
        val point = AutoTapperConfig.loadPoints(this).getOrNull(index) ?: return
        sendBroadcast(Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName))
        val view = layoutInflater.inflate(R.layout.dialog_point_settings, null)
        val delayInput = view.findViewById<EditText>(R.id.et_point_delay)
        val repeatInput = view.findViewById<EditText>(R.id.et_point_repeat)
        val holdInput = view.findViewById<EditText>(R.id.et_point_hold)
        val actionGroup = view.findViewById<RadioGroup>(R.id.rg_point_action)
        val swipeSettings = view.findViewById<View>(R.id.group_swipe_settings)
        val endXInput = view.findViewById<EditText>(R.id.et_point_end_x)
        val endYInput = view.findViewById<EditText>(R.id.et_point_end_y)
        val swipeDurationInput = view.findViewById<EditText>(R.id.et_point_swipe_duration)
        val doubleGapInput = view.findViewById<EditText>(R.id.et_point_double_gap)
        delayInput.setText(point.delayMs.toString())
        repeatInput.setText(point.repeatCount.toString())
        holdInput.setText(point.holdDurationMs.toString())
        actionGroup.check(
            when (TapPoint.normalizeType(point.actionType)) {
                TapPoint.TYPE_HOLD -> R.id.rb_point_hold
                TapPoint.TYPE_SWIPE -> R.id.rb_point_swipe
                TapPoint.TYPE_DOUBLE -> R.id.rb_point_double
                else -> R.id.rb_point_tap
            }
        )
        endXInput.setText(if (point.endX >= 0) point.endX.toString() else "")
        endYInput.setText(if (point.endY >= 0) point.endY.toString() else "")
        swipeDurationInput.setText(point.swipeDurationMs.toString())
        doubleGapInput.setText(point.doubleGapMs.toString())
        fun selectedType(): String = when (actionGroup.checkedRadioButtonId) {
            R.id.rb_point_hold -> TapPoint.TYPE_HOLD
            R.id.rb_point_swipe -> TapPoint.TYPE_SWIPE
            R.id.rb_point_double -> TapPoint.TYPE_DOUBLE
            else -> TapPoint.TYPE_TAP
        }
        fun syncSwipeFields() {
            swipeSettings.visibility = if (selectedType() == TapPoint.TYPE_SWIPE) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        syncSwipeFields()
        actionGroup.setOnCheckedChangeListener { _, _ -> syncSwipeFields() }

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_point_title, index + 1, point.x, point.y))
            .setView(view)
            .setPositiveButton(R.string.save_changes, null)
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val delay = delayInput.text.toString().toLongOrNull()
                val repeat = repeatInput.text.toString().toIntOrNull()
                val hold = holdInput.text.toString().toLongOrNull()
                val type = selectedType()
                val endX = endXInput.text.toString().toIntOrNull()
                val endY = endYInput.text.toString().toIntOrNull()
                val swipeDuration = swipeDurationInput.text.toString().toLongOrNull()
                val doubleGap = doubleGapInput.text.toString().toLongOrNull()
                val swipeValid = type != TapPoint.TYPE_SWIPE || (
                    endX != null && endX >= 0 && endY != null && endY >= 0 &&
                        swipeDuration != null &&
                        swipeDuration in TapPoint.MIN_SWIPE_DURATION_MS..TapPoint.MAX_SWIPE_DURATION_MS
                    )
                val doubleValid = type != TapPoint.TYPE_DOUBLE ||
                    (doubleGap != null &&
                        doubleGap in TapPoint.MIN_DOUBLE_GAP_MS..TapPoint.MAX_DOUBLE_GAP_MS)
                val valid = delay != null && delay >= 0L &&
                    repeat != null && repeat in 1..AutoTapperConfig.MAX_POINT_REPEAT &&
                    hold != null && hold in (
                        AutoTapperConfig.MIN_HOLD_DURATION_MS..
                            AutoTapperConfig.MAX_HOLD_DURATION_MS
                        ) && swipeValid && doubleValid
                if (!valid) {
                    val messageRes = if (!swipeValid) {
                        R.string.point_swipe_invalid
                    } else if (!doubleValid) {
                        R.string.point_double_invalid
                    } else {
                        R.string.point_settings_invalid
                    }
                    Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                AutoTapperConfig.updatePointAt(
                    this,
                    index,
                    point.copy(
                        delayMs = delay!!,
                        repeatCount = repeat!!,
                        holdDurationMs = hold!!,
                        actionType = type,
                        endX = if (type == TapPoint.TYPE_SWIPE) endX!! else -1,
                        endY = if (type == TapPoint.TYPE_SWIPE) endY!! else -1,
                        swipeDurationMs = if (type == TapPoint.TYPE_SWIPE) {
                            swipeDuration!!
                        } else {
                            TapPoint.DEFAULT_SWIPE_DURATION_MS
                        },
                        doubleGapMs = if (type == TapPoint.TYPE_DOUBLE) {
                            doubleGap!!
                        } else {
                            TapPoint.DEFAULT_DOUBLE_GAP_MS
                        }
                    )
                )
                loadAndShowPoints()
                sendBroadcast(
                    Intent(AutoTapperConfig.ACTION_POINT_SELECTED).setPackage(packageName)
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showSaveProfileDialog(onSaved: (() -> Unit)? = null) {
        onBaseConfigChanged()
        val view = layoutInflater.inflate(R.layout.dialog_profile_name, null)
        val nameInput = view.findViewById<EditText>(R.id.et_profile_name)
        nameInput.setText(AutoTapperConfig.getActiveProfile(this)?.name.orEmpty())
        nameInput.setSelection(nameInput.text.length)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.profile_save_title)
            .setView(view)
            .setPositiveButton(R.string.profile_save, null)
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) {
                    nameInput.error = getString(R.string.profile_name_hint)
                    return@setOnClickListener
                }
                val existing = AutoTapperConfig.loadProfiles(this)
                    .firstOrNull { it.name.equals(name, ignoreCase = true) }
                val activeId = AutoTapperConfig.getActiveProfile(this)?.id
                if (existing != null && existing.id != activeId) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.profile_overwrite_title)
                        .setMessage(getString(R.string.profile_overwrite_message, existing.name))
                        .setPositiveButton(R.string.profile_update) { _, _ ->
                            saveProfileNow(name)
                            onSaved?.invoke()
                            dialog.dismiss()
                        }
                        .setNegativeButton(R.string.cancel_capture, null)
                        .show()
                } else {
                    saveProfileNow(name)
                    onSaved?.invoke()
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun showProfileSelector() {
        val profiles = AutoTapperConfig.loadProfiles(this)
        if (profiles.isEmpty()) {
            Toast.makeText(this, R.string.profile_list_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val names = profiles.map { it.name }.toTypedArray()
        val activeId = AutoTapperConfig.getActiveProfile(this)?.id
        val checked = profiles.indexOfFirst { it.id == activeId }
        AlertDialog.Builder(this)
            .setTitle(R.string.profile_select_title)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                val target = profiles[which]
                val active = AutoTapperConfig.getActiveProfile(this)
                dialog.dismiss()
                if (active?.id == target.id) return@setSingleChoiceItems
                activateProfile(target.id)
            }
            .setNegativeButton(R.string.cancel_capture, null)
            .show()
    }

    private fun saveProfileNow(name: String) {
        AutoTapperConfig.saveCurrentProfile(this, name)
        refreshActiveProfile()
        refreshProfilesList()
    }

    private fun activateProfile(profileId: String) {
        sendBroadcast(Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName))
        AutoTapperConfig.activateProfile(this, profileId) ?: return
        loadSavedConfig()
        loadAndShowPoints()
        sendBroadcast(Intent(AutoTapperConfig.ACTION_POINT_SELECTED).setPackage(packageName))
    }

    private fun confirmDeleteProfile(profile: AutomationProfile) {
        AlertDialog.Builder(this)
            .setTitle(R.string.profile_delete_title)
            .setMessage(getString(R.string.profile_delete_message, profile.name))
            .setPositiveButton(R.string.profile_delete) { _, _ ->
                AutoTapperConfig.deleteProfile(this, profile.id)
                refreshActiveProfile()
                refreshProfilesList()
            }
            .setNegativeButton(R.string.cancel_capture, null)
            .show()
    }

    private fun openFloatingController() {
        onBaseConfigChanged()
        if (!PermissionUtils.isOverlayPermissionGranted(this)) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_SHORT).show()
            PermissionUtils.requestOverlayPermission(this)
            return
        }

        val intent = Intent(this, OverlayService::class.java).apply {
            action = AutoTapperConfig.ACTION_SHOW_CONTROLLER
            putExtra(AutoTapperConfig.EXTRA_START_PICKING, false)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun applyThemePreference() {
        val mode = when (AutoTapperConfig.getThemeMode(this)) {
            AutoTapperConfig.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AutoTapperConfig.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun showThemeDialog() {
        val modes = arrayOf(
            AutoTapperConfig.THEME_SYSTEM,
            AutoTapperConfig.THEME_LIGHT,
            AutoTapperConfig.THEME_DARK
        )
        val labels = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        val checked = modes.indexOf(AutoTapperConfig.getThemeMode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.theme_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AutoTapperConfig.saveThemeMode(this, modes[which])
                dialog.dismiss()
                applyThemePreference()
            }
            .setNegativeButton(R.string.cancel_capture, null)
            .show()
    }

    private fun applyLanguagePreference() {
        val tags = when (AutoTapperConfig.getLanguageMode(this)) {
            AutoTapperConfig.LANGUAGE_CHINESE -> AutoTapperConfig.LANGUAGE_CHINESE
            AutoTapperConfig.LANGUAGE_ENGLISH -> AutoTapperConfig.LANGUAGE_ENGLISH
            else -> ""
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
    }

    private fun showLanguageDialog() {
        val modes = arrayOf(
            AutoTapperConfig.LANGUAGE_SYSTEM,
            AutoTapperConfig.LANGUAGE_CHINESE,
            AutoTapperConfig.LANGUAGE_ENGLISH
        )
        val labels = arrayOf(
            getString(R.string.language_system),
            getString(R.string.language_chinese),
            getString(R.string.language_english)
        )
        val checked = modes.indexOf(AutoTapperConfig.getLanguageMode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.language_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AutoTapperConfig.saveLanguageMode(this, modes[which])
                dialog.dismiss()
                applyLanguagePreference()
            }
            .setNegativeButton(R.string.cancel_capture, null)
            .show()
    }

    // 仅在用户点击“检查更新”时检查；不再随应用启动自动检查，也不再发系统通知。
    private fun startUpdateCheck() {
        if (isCheckingUpdate) {
            return
        }
        isCheckingUpdate = true
        Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
        UpdateChecker.checkForUpdate { info ->
            runOnUiThread {
                isCheckingUpdate = false
                handleUpdateResult(info)
            }
        }
    }

    private fun handleUpdateResult(info: UpdateChecker.UpdateInfo?) {
        if (info == null) {
            Toast.makeText(this, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
            return
        }

        if (!UpdateChecker.isNewer(info.latestVersion, BuildConfig.VERSION_NAME)) {
            Toast.makeText(this, R.string.update_latest, Toast.LENGTH_SHORT).show()
            return
        }

        val prefs = AutoTapperConfig.prefs(this)
        if (prefs.getString(AutoTapperConfig.KEY_UPDATE_IGNORED_VERSION, null) ==
            info.latestVersion
        ) {
            Toast.makeText(this, R.string.update_latest, Toast.LENGTH_SHORT).show()
            return
        }

        if (!isFinishing && !isDestroyed) {
            showUpdateDialog(info)
        }
    }

    private fun showUpdateDialog(info: UpdateChecker.UpdateInfo) {
        val message = buildString {
            append(
                getString(
                    R.string.update_dialog_message,
                    BuildConfig.VERSION_NAME,
                    info.latestVersion
                )
            )
            val notes = info.notes?.lineSequence()
                ?.filter { it.isNotBlank() }
                ?.joinToString("\n")
                ?.take(400)
            if (!notes.isNullOrBlank()) {
                append("\n\n").append(getString(R.string.update_dialog_notes_title))
                    .append("\n").append(notes)
            }
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.update_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.update_download) { _, _ ->
                openUrl(info.downloadUrl)
            }
            .setNeutralButton(R.string.update_ignore) { _, _ ->
                AutoTapperConfig.prefs(this).edit()
                    .putString(AutoTapperConfig.KEY_UPDATE_IGNORED_VERSION, info.latestVersion)
                    .apply()
            }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun openUrl(url: String) {
        if (!UpdateChecker.isSafeServerUrl(url)) {
            Toast.makeText(this, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateConfigSummary() {
        val intervalInput = etIntervalMs.text.toString().toLongOrNull()
        val randomExtraInput = etRandomExtraMs.text.toString().toLongOrNull()
        val repeatCountInput = etRepeatCount.text.toString().toIntOrNull()

        if (intervalInput == null || randomExtraInput == null || repeatCountInput == null) {
            tvConfigSummary.text = getString(R.string.config_summary_invalid)
            return
        }

        val intervalMs = intervalInput.coerceAtLeast(TapPoint.MIN_TIME_MS)
        val randomExtraMs = randomExtraInput.coerceAtLeast(TapPoint.MIN_TIME_MS)
        val repeatCount = repeatCountInput.coerceAtLeast(0)

        val repeatSummary = if (repeatCount == 0) {
            getString(R.string.config_summary_repeat_infinite)
        } else {
            getString(R.string.config_summary_repeat_finite, repeatCount)
        }

        val summaryText = getString(
            R.string.config_summary_template,
            points.size,
            intervalMs,
            intervalMs + randomExtraMs,
            repeatSummary
        ) + "\n" + getString(
            R.string.config_summary_point_defaults,
            etDefaultHoldMs.text.toString().toLongOrNull()
                ?: AutoTapperConfig.getDefaultHoldDuration(this),
            etDefaultPointRepeat.text.toString().toIntOrNull()
                ?: AutoTapperConfig.getDefaultPointRepeat(this)
        ) + "\n" + getString(
            R.string.config_summary_action_defaults,
            etDefaultHoldAction.text.toString().toLongOrNull()
                ?: AutoTapperConfig.getDefaultHoldActionMs(this),
            etDefaultSwipe.text.toString().toLongOrNull()
                ?: AutoTapperConfig.getDefaultSwipeMs(this),
            etDefaultDoubleGap.text.toString().toLongOrNull()
                ?: AutoTapperConfig.getDefaultDoubleGapMs(this)
        )

        tvConfigSummary.text = if (intervalInput < 100L) {
            "$summaryText\n${getString(R.string.interval_adjusted_note)}"
        } else {
            summaryText
        }
    }

    private fun registerPointReceiver() {
        if (pointReceiverRegistered) {
            return
        }

        val filter = IntentFilter().apply {
            addAction(AutoTapperConfig.ACTION_POINT_SELECTED)
            addAction(AutoTapperConfig.ACTION_CONTROLLER_ALPHA_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            pointReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        pointReceiverRegistered = true
    }

    private fun unregisterPointReceiver() {
        if (!pointReceiverRegistered) {
            return
        }

        unregisterReceiver(pointReceiver)
        pointReceiverRegistered = false
    }
}
