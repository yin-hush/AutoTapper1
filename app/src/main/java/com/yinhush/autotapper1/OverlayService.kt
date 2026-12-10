package com.yinhush.autotapper1

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.RadioGroup
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.appcompat.widget.TooltipCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager

    private var controlHostView: FrameLayout? = null
    // 设置面板的独立窗口：固定在屏幕顶部
    private var sideHostView: FrameLayout? = null
    // 运行状态胶囊的独立窗口：固定在屏幕顶部居中，只由脚本状态控制显隐，
    // 与设置面板/悬浮条彻底分离，停止脚本时立即隐藏。
    private var statusHostView: FrameLayout? = null
    private var controllerView: View? = null
    private var controllerBarView: LinearLayout? = null
    private var collapsedPlayButtonView: ImageView? = null
    private var playButtonView: ImageView? = null
    private var addButtonView: ImageView? = null
    private var clearButtonView: ImageView? = null
    private var stopButtonView: ImageView? = null
    private var settingsButtonView: ImageView? = null
    private var settingsPanelView: View? = null
    private var foldButtonView: ImageView? = null
    private var profilesButtonView: ImageView? = null
    private var saveProfileButtonView: ImageView? = null
    private var statusWrapView: View? = null
    private var statusDotView: View? = null
    private var statusTextView: TextView? = null
    private var statusDetailView: TextView? = null
    private var statusDotAnimator: ObjectAnimator? = null
    private var statusDotPulsing = false
    private var statusDetailExpanded = false
    private var statusCapsuleVisible = false
    private var barMoreExpanded = false
    private var pickerView: View? = null
    private var pickerActive = false
    private val pointMarkers: MutableList<PointMarkerViews> = mutableListOf()
    private val markerAnimators: MutableMap<View, ObjectAnimator> = mutableMapOf()
    private val markerDragStart: MutableMap<View, IntArray> = mutableMapOf()
    private var swipeLayerView: SwipeLinesView? = null
    private var markersHidden = false
    private var expandedPointIndex = -1
    private var pickerActionType = TapPoint.TYPE_TAP
    /** 点了加号、正在选动作类型；选完即隐藏控制器进入取点。 */
    private var awaitingPickType = false
    private var pendingSwipeStart: Pair<Int, Int>? = null
    // 用户手动放下/拖动悬浮窗的位置锚点；脚本与内容变化都不改它
    private var userAnchorX = -1
    private var userAnchorY = -1

    private data class DragTarget(val index: Int, val isEnd: Boolean)

    private data class PointMarkerViews(
        val arrow: ImageView,
        val badge: TextView,
        val detail: TextView,
        val endArrow: ImageView?,
        val endBadge: TextView?
    )

    private var isControllerExpanded = false
    private var isClicking = false
    private var isPaused = false
    private var currentPointIndex = -1
    private var roundsCompleted = 0
    private var pointRepeatProgress = 0
    private var pendingAction = AutoTapperConfig.PENDING_NONE
    private var sessionStartCount = 0

    // 悬浮组件当前锚点位置（屏幕坐标，重力 TOP|START），拖动后随之更新
    private var floatX = -1
    private var floatY = -1

    // 收起状态下悬浮球应处的位置。展开后如未拖动控制器，收起时回到此位置。
    private var collapsedAnchorY = -1
    private var dockOnRight = true
    private var snapAnimator: ValueAnimator? = null
    private var settingsExpanded = false

    // 控制器透明度（0.3 ~ 1.0）
    private var controllerAlpha = 0.9f

    private var dragDownRawX = 0f
    private var dragDownRawY = 0f
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragActive = false
    private var ignoreDrag = false

    private val touchSlop: Int
        get() = ViewConfiguration.get(this).scaledTouchSlop

    private val dragTouchListener = View.OnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragBegin(event.rawX, event.rawY)
                true
            }

            MotionEvent.ACTION_MOVE -> {
                dragUpdate(event.rawX, event.rawY)
                true
            }

            MotionEvent.ACTION_UP -> {
                dragFinish()
                true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragFinish()
                true
            }

            else -> true
        }
    }

    private fun dragBegin(rawX: Float, rawY: Float) {
        snapAnimator?.cancel()
        dragDownRawX = rawX
        dragDownRawY = rawY
        dragStartX = floatX.coerceAtLeast(0)
        dragStartY = floatY.coerceAtLeast(0)
        dragActive = false
    }

    private fun dragUpdate(rawX: Float, rawY: Float) {
        val dx = (rawX - dragDownRawX).toInt()
        val dy = (rawY - dragDownRawY).toInt()
        if (!dragActive && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
            dragActive = true
        }
        if (!dragActive) return

        val windowView = controlHostView ?: return
        val params = windowView.layoutParams as WindowManager.LayoutParams
        params.x = (dragStartX + dx).coerceIn(
            0,
            maxOf(0, screenWidth - windowView.width)
        )
        params.y = (dragStartY + dy).coerceIn(
            0,
            maxOf(0, screenHeight - windowView.height)
        )
        windowManager.updateViewLayout(windowView, params)
        floatX = params.x
        floatY = params.y
        collapsedAnchorY = params.y
        userAnchorX = params.x
        userAnchorY = params.y
    }

    private fun dragFinish() {
        if (dragActive) {
            controlHostView?.let { snapToNearestEdge(it, animate = true) }
        }
        dragActive = false
    }

    /**
     * 悬浮控制器根布局。手指在任意按钮上滑动超过触摸阈值即视为拖动整个悬浮窗，
     * 否则事件仍交给按钮本身处理点击，因此竖直条整体可拖动。
     */
    private inner class DragAwareLinearLayout(context: Context) : LinearLayout(context) {

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 脚本运行期间碰到悬浮窗任意部分就停止，从根本上避免误触下层应用。
                    // 拦截 DOWN 后子按钮不会再收到点击，因此点任何按钮的效果都是停止。
                    if (sessionActive()) {
                        sendBroadcast(
                            Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName)
                        )
                        return true
                    }
                    dragBegin(event.rawX, event.rawY)
                    // 落点在输入框内时不接管拖动，保证设置面板里的数字可以正常选择和编辑
                    ignoreDrag = touchesTextInput(this, event.x.toInt(), event.y.toInt())
                }

                MotionEvent.ACTION_MOVE -> {
                    if (ignoreDrag) return false
                    val dx = (event.rawX - dragDownRawX).toInt()
                    val dy = (event.rawY - dragDownRawY).toInt()
                    if (!dragActive && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragActive = true
                        return true
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            dragTouchListener.onTouch(this, event)
            return true
        }
    }

    /** 判断坐标 (x, y) 是否落在 view 子树里的某个 EditText 上；坐标为 view 所在父布局的坐标系。 */
    private fun touchesTextInput(view: View, x: Int, y: Int): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val left = view.left + view.translationX
        val top = view.top + view.translationY
        if (x < left || x > left + view.width || y < top || y > top + view.height) return false
        if (view is EditText) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                val childX = (x - view.scrollX - child.left - child.translationX).toInt()
                val childY = (y - view.scrollY - child.top - child.translationY).toInt()
                if (touchesTextInput(child, childX, childY)) return true
            }
        }
        return false
    }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AutoTapperConfig.ACTION_CLICK_STATE_CHANGED -> {
                    isClicking = intent.getBooleanExtra(AutoTapperConfig.EXTRA_IS_CLICKING, false)
                    isPaused = intent.getBooleanExtra(AutoTapperConfig.EXTRA_IS_PAUSED, false)
                    currentPointIndex =
                        intent.getIntExtra(AutoTapperConfig.EXTRA_CURRENT_POINT_INDEX, -1)
                    roundsCompleted = intent.getIntExtra(
                        AutoTapperConfig.EXTRA_ROUNDS_COMPLETED,
                        0
                    )
                    pointRepeatProgress = intent.getIntExtra(
                        AutoTapperConfig.EXTRA_POINT_REPEAT_PROGRESS,
                        0
                    )
                    pendingAction = intent.getIntExtra(
                        AutoTapperConfig.EXTRA_PENDING_ACTION,
                        AutoTapperConfig.PENDING_NONE
                    )
                    refreshControllerState()
                    refreshMarkers()
                    refreshNotification()
                }

                AutoTapperConfig.ACTION_POINT_SELECTED -> {
                    refreshControllerState()
                    refreshMarkers()
                }

                AutoTapperConfig.ACTION_CONTROLLER_ALPHA_CHANGED -> {
                    refreshControllerAlpha()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        applyLanguagePreference()
        applyThemePreference()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        controllerAlpha = AutoTapperConfig.getControllerAlpha(this)
        barMoreExpanded = AutoTapperConfig.getOverlayMoreExpanded(this)
        markersHidden = AutoTapperConfig.areMarkersHidden(this)
        registerServiceReceiver()
        startAsForegroundService()
    }

    private fun applyThemePreference() {
        val mode = when (AutoTapperConfig.getThemeMode(this)) {
            AutoTapperConfig.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AutoTapperConfig.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun applyLanguagePreference() {
        val tags = when (AutoTapperConfig.getLanguageMode(this)) {
            AutoTapperConfig.LANGUAGE_CHINESE -> AutoTapperConfig.LANGUAGE_CHINESE
            AutoTapperConfig.LANGUAGE_ENGLISH -> AutoTapperConfig.LANGUAGE_ENGLISH
            else -> ""
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!PermissionUtils.isOverlayPermissionGranted(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            AutoTapperConfig.ACTION_STOP_CONTROLLER -> {
                closeController()
                return START_NOT_STICKY
            }

            AutoTapperConfig.ACTION_START_PICKING -> {
                showExpandedController()
                showPickerOverlay()
            }

            AutoTapperConfig.ACTION_SHOW_CONTROLLER -> {
                if (intent.getBooleanExtra(AutoTapperConfig.EXTRA_START_PICKING, false)) {
                    showExpandedController()
                    showPickerOverlay()
                } else {
                    showExpandedController()
                }
            }

            null -> showCollapsedHandle(animate = false)
        }

        return START_STICKY
    }

    override fun onDestroy() {
        snapAnimator?.cancel()
        stopClickingIfNeeded()
        dismissPickerOverlay()
        hideMarkers()
        removeSideHost()
        removeStatusHost()
        removeViewSafely(controlHostView)
        removeViewSafely(pickerView)
        removeViewSafely(swipeLayerView)
        swipeLayerView = null
        pointMarkers.clear()
        markerAnimators.clear()
        controlHostView = null
        pickerView = null
        pickerActive = false
        clearControllerRefs()
        runCatching { unregisterReceiver(serviceReceiver) }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildOverlayForTheme()
    }

    private fun rebuildOverlayForTheme() {
        val wasExpanded = isControllerExpanded
        val wasPicking = pickerActive
        hideMarkers()
        removeSideHost()
        removeStatusHost()
        removeViewSafely(controlHostView)
        removeViewSafely(pickerView)
        removeViewSafely(swipeLayerView)
        swipeLayerView = null
        controlHostView = null
        pickerView = null
        pickerActive = false
        clearControllerRefs()
        if (wasExpanded) showExpandedController(animate = false)
        else showCollapsedHandle(animate = false)
        if (wasPicking) showPickerOverlay()
    }

    /** 清空对当前悬浮视图各控件的引用，并停掉状态小圆点的闪烁动画。 */
    private fun clearControllerRefs() {
        statusDotAnimator?.cancel()
        statusDotAnimator = null
        statusDotPulsing = false
        statusCapsuleVisible = false
        controllerView = null
        controllerBarView = null
        playButtonView = null
        addButtonView = null
        clearButtonView = null
        stopButtonView = null
        settingsButtonView = null
        settingsPanelView = null
        foldButtonView = null
        profilesButtonView = null
        saveProfileButtonView = null
        statusWrapView = null
        statusDotView = null
        statusTextView = null
        statusDetailView = null
    }

    private fun registerServiceReceiver() {
        val filter = IntentFilter().apply {
            addAction(AutoTapperConfig.ACTION_CLICK_STATE_CHANGED)
            addAction(AutoTapperConfig.ACTION_POINT_SELECTED)
            addAction(AutoTapperConfig.ACTION_CONTROLLER_ALPHA_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            serviceReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun startAsForegroundService() {
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification() =
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_autotapper)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(
                when {
                    pendingAction == AutoTapperConfig.PENDING_STOP ->
                        getString(R.string.overlay_notification_stopping)
                    pendingAction == AutoTapperConfig.PENDING_PAUSE ->
                        getString(R.string.overlay_notification_pause_pending)
                    isClicking -> getString(R.string.overlay_notification_running)
                    isPaused -> getString(R.string.overlay_notification_paused)
                    else -> getString(R.string.overlay_notification_idle)
                }
            )
            .setOngoing(true)
            .setContentIntent(buildOpenAppPendingIntent())
            .addAction(
                0,
                getString(R.string.overlay_notification_stop),
                buildStopControllerPendingIntent()
            )
            .build()

    private fun refreshNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildOpenAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildStopControllerPendingIntent(): PendingIntent {
        val intent = Intent(this, OverlayService::class.java)
            .setAction(AutoTapperConfig.ACTION_STOP_CONTROLLER)
        return PendingIntent.getService(
            this,
            101,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.overlay_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun showCollapsedHandle(animate: Boolean = true) {
        isControllerExpanded = false
        if (settingsExpanded) setControllerFocusable(false)
        dismissPickerOverlay()
        clearControllerRefs()
        settingsExpanded = false
        // 收起不再销毁标记；点位显示只由小眼睛决定
        refreshMarkers()

        val x = if (userAnchorX >= 0) {
            userAnchorX
        } else if (dockOnRight) {
            screenWidth - dp(48) - dp(8)
        } else {
            dp(8)
        }
        val y = when {
            userAnchorY >= 0 -> userAnchorY
            collapsedAnchorY >= 0 -> collapsedAnchorY
            floatY >= 0 -> floatY
            else -> (screenHeight - dp(48)) / 2
        }
        floatX = x
        floatY = y

        val host = ensureControlHost(x, y)
        host.visibility = View.VISIBLE
        host.animate().cancel()
        host.clearAnimation()
        val view = buildControllerView(collapsed = true)
        host.removeAllViews()
        host.addView(view)
        controllerView = view
        updateControlHostPosition(host, x, y)
        view.post {
            if (controllerView === view) {
                keepWindowInPlace(host)
            }
        }

        refreshControllerState()
    }

    private fun showExpandedController(animate: Boolean = true) {
        val wasExpanded = isControllerExpanded
        isControllerExpanded = true

        val x = when {
            userAnchorX >= 0 -> userAnchorX
            wasExpanded && floatX >= 0 -> floatX
            dockOnRight -> (screenWidth - dp(56) - dp(8)).coerceAtLeast(0)
            else -> dp(8)
        }
        val y = when {
            userAnchorY >= 0 -> userAnchorY
            collapsedAnchorY >= 0 -> collapsedAnchorY
            floatY >= 0 -> floatY
            else -> (screenHeight - dp(320)) / 2
        }
        floatX = x
        floatY = y
        collapsedAnchorY = y

        val host = ensureControlHost(x, y)
        host.visibility = View.VISIBLE
        host.animate().cancel()
        host.clearAnimation()
        val view = buildControllerView(collapsed = false)
        host.removeAllViews()
        host.addView(view)
        controllerView = view
        updateControlHostPosition(host, x, y)

        view.post {
            if (controllerView !== view) {
                return@post
            }
            keepWindowInPlace(host)
        }

        refreshControllerState()
        refreshMarkers()
    }

    private fun ensureControlHost(x: Int, y: Int): FrameLayout {
        controlHostView?.let { return it }
        ensurePickerLayer()
        return FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            val params = floatLayoutParams(x, y)
            windowManager.addView(this, params)
            visibility = View.VISIBLE
            controlHostView = this
        }
    }

    private fun updateControlHostPosition(host: View, x: Int, y: Int) {
        val params = host.layoutParams as? WindowManager.LayoutParams ?: return
        params.x = x
        params.y = y
        runCatching { windowManager.updateViewLayout(host, params) }
    }

    private fun resolveWindowView(view: View): View {
        val host = controlHostView
        return if (host != null && (view === host || view.parent === host)) host else view
    }

    private fun updateFloatPosition(view: View) {
        val windowView = resolveWindowView(view)
        val params = windowView.layoutParams as WindowManager.LayoutParams
        params.x = floatX
        params.y = floatY
        windowManager.updateViewLayout(windowView, params)
    }

    /**
     * 内容变化后保持悬浮窗停在原处，只在越界时做最小平移。
     * 不做边缘吸附，也不播放动画；吸附只发生在用户手动拖动松手时。
     */
    private fun keepWindowInPlace(view: View) {
        val windowView = resolveWindowView(view)
        val params = windowView.layoutParams as? WindowManager.LayoutParams ?: return
        // 位置只由用户决定：内容变化后恢复到用户放下的锚点，不做边缘重算
        val newX = if (userAnchorX >= 0) userAnchorX else params.x
        val newY = if (userAnchorY >= 0) userAnchorY else params.y
        if (newX == params.x && newY == params.y) return
        params.x = newX
        params.y = newY
        floatX = newX
        floatY = newY
        runCatching { windowManager.updateViewLayout(windowView, params) }
    }

    private fun snapToNearestEdge(view: View, animate: Boolean) {
        val windowView = resolveWindowView(view)
        if (windowView.width <= 0 || windowView.height <= 0) return
        val params = windowView.layoutParams as WindowManager.LayoutParams
        // 自由悬浮：只有靠近边缘才磁吸，中间位置保持原样。
        val zone = dp(24)
        val nearLeft = params.x <= zone
        val nearRight = params.x + windowView.width >= screenWidth - zone
        dockOnRight = when {
            nearRight -> true
            nearLeft -> false
            else -> params.x + windowView.width / 2 >= screenWidth / 2
        }
        val targetX = when {
            nearRight -> (screenWidth - windowView.width - dp(8)).coerceAtLeast(0)
            nearLeft -> dp(8)
            else -> params.x.coerceIn(0, maxOf(0, screenWidth - windowView.width))
        }
        val targetY = params.y.coerceIn(
            dp(8),
            maxOf(dp(8), screenHeight - windowView.height - dp(8))
        )
        collapsedAnchorY = targetY
        userAnchorX = targetX
        userAnchorY = targetY
        snapAnimator?.cancel()
        if (targetX == params.x && targetY == params.y) return
        if (!animate) {
            floatX = targetX
            floatY = targetY
            updateFloatPosition(windowView)
            return
        }

        val startX = params.x
        val startY = params.y
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SNAP_DURATION
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val progress = animator.animatedValue as Float
                val currentParams = windowView.layoutParams as? WindowManager.LayoutParams
                    ?: return@addUpdateListener
                currentParams.x = (startX + (targetX - startX) * progress).toInt()
                currentParams.y = (startY + (targetY - startY) * progress).toInt()
                runCatching { windowManager.updateViewLayout(windowView, currentParams) }
                floatX = currentParams.x
                floatY = currentParams.y
            }
            start()
        }
    }

    /**
     * 构建悬浮控制器。
     *
     * 展开态：宽 56dp 的竖直条，按钮自上而下为 播放、取点、删除末点、停止/清空、折叠，
     * 折叠按钮下方依次是 设置、方案、保存方案（可整组收起），最后是 收起、关闭。
     * 收起态：屏幕边缘的悬浮球。
     *
     * 运行状态不放在竖直条里，而是以“状态胶囊”的形式贴在竖直条或悬浮球朝向屏幕内侧的一侧；
     * 设置面板也展开在同一侧。拖动和松手吸附由根布局统一处理。
     */
    private fun buildControllerView(collapsed: Boolean): View {
        val isPicking = pickerActive
        val root = DragAwareLinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = controllerAlpha
        }
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val sideColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (dockOnRight) Gravity.END else Gravity.START
        }

        val statusWrap = buildStatusWrap(collapsed)
        statusWrapView = statusWrap
        // 胶囊放进独立固定窗口，不再跟随悬浮条窗口的尺寸变化而漂移
        attachStatusWrap(statusWrap)

        val anchor: View
        if (collapsed) {
            // 精简模式：透明底，仅「开始/停止」在上、「＋」在下两个按钮。
            val compact = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = null
            }
            val play = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(9), dp(9), dp(9), dp(9))
                setImageResource(
                    if (isClicking) R.drawable.ic_overlay_pause else R.drawable.ic_overlay_play
                )
                setColorFilter(color(R.color.on_primary))
                background = ContextCompat.getDrawable(
                    this@OverlayService,
                    R.drawable.bg_overlay_primary_button
                )
                setOnClickListener {
                    if (!sessionActive()) toggleClicking()
                }
                TooltipCompat.setTooltipText(this, getString(R.string.overlay_play_button_desc))
                elevation = 8f
            }
            collapsedPlayButtonView = play
            val add = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    topMargin = dp(6)
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(9), dp(9), dp(9), dp(9))
                setImageResource(R.drawable.ic_overlay_add)
                setColorFilter(color(R.color.primary))
                background = roundedDrawable(
                    fillColor = android.graphics.Color.TRANSPARENT,
                    strokeColor = color(R.color.primary),
                    radiusDp = 20f,
                    shape = GradientDrawable.OVAL
                )
                // 收起态的「＋」是展开入口：点它回到完整动作条，不直接添加动作。
                setOnClickListener {
                    if (!sessionActive()) showExpandedController()
                }
                TooltipCompat.setTooltipText(this, getString(R.string.overlay_expand_button_desc))
                elevation = 8f
            }
            compact.addView(play)
            compact.addView(add)
            anchor = compact
            } else {
            val bar = LinearLayout(this).apply {
                controllerBarView = this
                layoutParams = LinearLayout.LayoutParams(
                    dp(48),
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = null
                setPadding(0, dp(4), 0, dp(4))
                elevation = resources.getDimension(R.dimen.overlay_elevation)
            }

            val collapseButton = buildActionButton(
                iconRes = R.drawable.ic_overlay_collapse,
                contentDescriptionRes = R.string.overlay_collapse_label
            ).apply {
                scaleX = if (dockOnRight) -1f else 1f
                isEnabled = !isPicking
                alpha = if (isPicking) 0.4f else 1f
                setOnClickListener { clicked ->
                    clicked.post {
                        if (isControllerExpanded) showCollapsedHandle()
                    }
                }
            }

            if (isPicking) {
                val cancelButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_close,
                    contentDescriptionRes = R.string.cancel_capture
                ).apply {
                    setOnClickListener { cancelPicking() }
                }
                val doneButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_done,
                    contentDescriptionRes = R.string.finish_capture,
                    primary = true
                ).apply {
                    setOnClickListener { finishPicking() }
                }
                bar.addView(doneButton)
                bar.addView(cancelButton)
                bar.addView(collapseButton)
            } else {
                val addButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_add,
                    contentDescriptionRes = R.string.overlay_add_button_desc
                ).apply {
                    setOnClickListener { showPickerTypeDialog() }
                }
                addButtonView = addButton

                val clearButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_remove,
                    contentDescriptionRes = R.string.overlay_clear_button_desc
                ).apply {
                    setOnClickListener { removeLastPoint() }
                }
                clearButtonView = clearButton

                val playButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_play,
                    contentDescriptionRes = R.string.overlay_play_button_desc,
                    primary = true
                ).apply {
                    setOnClickListener { toggleClicking() }
                }
                playButtonView = playButton

                val stopButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_stop,
                    contentDescriptionRes = R.string.overlay_stop_button_desc
                ).apply {
                    setColorFilter(color(R.color.danger))
                    setOnClickListener { handleStopOrClearAll() }
                }
                stopButtonView = stopButton

                val foldButton = buildActionButton(
                    iconRes = if (barMoreExpanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                    contentDescriptionRes = if (barMoreExpanded) {
                        R.string.overlay_more_collapse_desc
                    } else {
                        R.string.overlay_more_expand_desc
                    }
                ).apply {
                    setColorFilter(
                        color(if (barMoreExpanded) R.color.primary else R.color.text_primary)
                    )
                    setOnClickListener { toggleMoreSection() }
                }
                foldButtonView = foldButton

                val settingsButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_settings,
                    contentDescriptionRes = R.string.overlay_settings_button_desc
                ).apply {
                    setColorFilter(
                        color(if (settingsExpanded) R.color.primary else R.color.text_primary)
                    )
                    setOnClickListener { toggleSettingsPanel() }
                }
                settingsButtonView = settingsButton

                val profilesButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_profiles,
                    contentDescriptionRes = R.string.overlay_profiles_button_desc
                ).apply {
                    setOnClickListener { showOverlayProfileList() }
                }
                profilesButtonView = profilesButton

                val saveProfileButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_save,
                    contentDescriptionRes = R.string.overlay_profile_save_button_desc
                ).apply {
                    setOnClickListener { showOverlaySaveProfileDialog() }
                }
                saveProfileButtonView = saveProfileButton

                val hideMarkersButton = buildActionButton(
                    iconRes = if (markersHidden) {
                        R.drawable.ic_overlay_show_markers
                    } else {
                        R.drawable.ic_overlay_hide_markers
                    },
                    contentDescriptionRes = if (markersHidden) {
                        R.string.overlay_show_markers_desc
                    } else {
                        R.string.overlay_hide_markers_desc
                    }
                ).apply {
                    if (markersHidden) setColorFilter(color(R.color.text_secondary))
                    setOnClickListener { toggleMarkersHidden() }
                }

                val closeButton = buildActionButton(
                    iconRes = R.drawable.ic_overlay_close,
                    contentDescriptionRes = R.string.overlay_close_button_desc
                ).apply {
                    setOnClickListener { closeController() }
                }

                bar.addView(playButton)
                bar.addView(barDivider())
                bar.addView(addButton)
                bar.addView(clearButton)
                bar.addView(stopButton)
                bar.addView(foldButton)
                if (barMoreExpanded) {
                    bar.addView(barDivider())
                    bar.addView(profilesButton)
                    bar.addView(saveProfileButton)
                    bar.addView(hideMarkersButton)
                    bar.addView(settingsButton)
                }
                bar.addView(barDivider())
                bar.addView(collapseButton)
                bar.addView(closeButton)

                val settingsPanel = buildSettingsPanel()
                settingsPanel.visibility = if (settingsExpanded) View.VISIBLE else View.GONE
                settingsPanelView = settingsPanel
                sideColumn.addView(settingsPanel)
                if (awaitingPickType) {
                    sideColumn.addView(buildPickerTypePanel())
                }
            }
            anchor = bar
        }

        // 胶囊与面板挂到独立窗口，固定屏幕顶部；悬浮条只保留按钮，位置互不影响
        mainRow.addView(anchor)
        root.addView(mainRow)
        attachSideColumn(sideColumn)
        return root
    }

    /** 把状态胶囊/面板放进独立浮窗，位置固定在屏幕顶部居中，与悬浮条彻底分离。 */
    private fun attachSideColumn(sideColumn: LinearLayout) {
        val host = ensureSideHost()
        host.removeAllViews()
        host.addView(sideColumn)
    }

    private fun ensureSideHost(): FrameLayout {
        sideHostView?.let { return it }
        return FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = dp(56)
            }
            windowManager.addView(this, params)
            visibility = View.VISIBLE
            sideHostView = this
        }
    }

    private fun removeSideHost() {
        removeViewSafely(sideHostView)
        sideHostView = null
    }

    /** 把状态胶囊放进独立的固定窗口；窗口位置固定在屏幕顶部居中，不随悬浮条移动。 */
    private fun attachStatusWrap(wrap: View) {
        val host = ensureStatusHost()
        host.removeAllViews()
        host.addView(wrap)
    }

    private fun ensureStatusHost(): FrameLayout {
        statusHostView?.let { return it }
        return FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = dp(8)
            }
            visibility = View.GONE
            windowManager.addView(this, params)
            statusHostView = this
        }
    }

    /** 胶囊窗口整体隐藏/显示，并同步触摸开关（隐藏时不可触摸，显示时可点开详情）。 */
    private fun setStatusHostVisible(visible: Boolean, touchable: Boolean) {
        val host = statusHostView ?: return
        host.visibility = if (visible) View.VISIBLE else View.GONE
        val params = host.layoutParams as? WindowManager.LayoutParams ?: return
        params.flags = if (touchable && visible) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager.updateViewLayout(host, params) }
    }

    private fun removeStatusHost() {
        removeViewSafely(statusHostView)
        statusHostView = null
    }

    /**
     * 状态胶囊：贴在竖直条或悬浮球内侧的一枚小药丸，运行或取点时显示一行简短状态。
     * 点击胶囊可展开完整状态（等待时间、按压、轮数、点位进度和坐标）。
     */
    private fun buildStatusWrap(collapsed: Boolean): LinearLayout {
        val dot = View(this)
        statusDotView = dot

        val label = TextView(this).apply {
            setTextColor(color(R.color.text_primary))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statusTextView = label

        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = false
            contentDescription = getString(R.string.overlay_status_detail_desc)
            background = roundedDrawable(
                fillColor = color(R.color.surface_container_high),
                strokeColor = color(R.color.outline),
                radiusDp = 16f
            )
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            ).apply { topMargin = if (collapsed) dp(8) else dp(6) }
            setOnClickListener { toggleStatusDetail() }
            addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) })
            addView(label)
        }

        val detail = TextView(this).apply {
            setTextColor(color(R.color.text_secondary))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
            background = roundedDrawable(
                fillColor = color(R.color.surface_container_high),
                strokeColor = color(R.color.outline),
                radiusDp = 14f
            )
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(dp(236), LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(6) }
        }
        statusDetailView = detail

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (dockOnRight) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = if (dockOnRight) 0 else dp(6)
                marginEnd = if (dockOnRight) dp(6) else 0
            }
            visibility = View.GONE
            addView(capsule)
            addView(detail)
        }
    }

    private fun toggleStatusDetail() {
        if (!isClicking && !isPaused && pendingAction == AutoTapperConfig.PENDING_NONE) return
        statusDetailExpanded = !statusDetailExpanded
        refreshControllerState()
        controllerView?.post {
            controllerView?.let { keepWindowInPlace(it) }
        }
    }

    private fun barDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(22), dp(1)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
        setBackgroundColor(color(R.color.outline))
    }

    private fun buildActionButton(
        iconRes: Int,
        contentDescriptionRes: Int,
        primary: Boolean = false
    ) =
        ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            adjustViewBounds = true
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageResource(iconRes)
            setColorFilter(color(if (primary) R.color.on_primary else R.color.text_primary))
            this.contentDescription = getString(contentDescriptionRes)
            background = ContextCompat.getDrawable(
                this@OverlayService,
                if (primary) R.drawable.bg_overlay_primary_button
                else R.drawable.bg_circular_button
            )
            TooltipCompat.setTooltipText(this, getString(contentDescriptionRes))
        }

    private fun buildSettingsPanel(): LinearLayout {
        val prefs = AutoTapperConfig.prefs(this)
        val interval = buildSettingField(
            R.string.overlay_setting_interval,
            prefs.getLong(AutoTapperConfig.KEY_INTERVAL_MS, 400L).toString()
        )
        val random = buildSettingField(
            R.string.overlay_setting_random,
            prefs.getLong(AutoTapperConfig.KEY_RANDOM_EXTRA_MS, 80L).toString()
        )
        val rounds = buildSettingField(
            R.string.overlay_setting_rounds,
            prefs.getInt(AutoTapperConfig.KEY_REPEAT_COUNT, 0).toString()
        )
        val tapHold = buildSettingField(
            R.string.overlay_setting_hold,
            AutoTapperConfig.getDefaultHoldDuration(this).toString()
        )
        val holdAction = buildSettingField(
            R.string.overlay_setting_hold_action,
            AutoTapperConfig.getDefaultHoldActionMs(this).toString()
        )
        val swipeMs = buildSettingField(
            R.string.overlay_setting_swipe_ms,
            AutoTapperConfig.getDefaultSwipeMs(this).toString()
        )
        val pointRepeat = buildSettingField(
            R.string.overlay_setting_repeat,
            AutoTapperConfig.getDefaultPointRepeat(this).toString()
        )

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(
                fillColor = color(R.color.surface_variant),
                strokeColor = color(R.color.outline_variant),
                radiusDp = 14f
            )
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                dp(248),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun sectionTitle(res: Int) {
            panel.addView(TextView(this).apply {
                text = getString(res)
                setTextColor(color(R.color.primary))
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(2))
            })
        }
        panel.addView(TextView(this).apply {
            text = getString(R.string.overlay_settings_title)
            setTextColor(color(R.color.text_primary))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        })
        sectionTitle(R.string.overlay_section_rhythm)
        panel.addView(buildSettingRow(interval.first, random.first))
        panel.addView(buildSettingRow(rounds.first, pointRepeat.first))
        sectionTitle(R.string.overlay_section_actions)
        panel.addView(buildSettingRow(tapHold.first, holdAction.first))
        panel.addView(swipeMs.first)
        panel.addView(TextView(this).apply {
            text = getString(R.string.overlay_settings_apply_all)
            setTextColor(color(R.color.text_secondary))
            textSize = 11f
            setPadding(0, dp(8), 0, 0)
        })
        panel.addView(LinearLayout(this).apply {
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
            addView(
                buildActionButton(
                    R.drawable.ic_overlay_done,
                    R.string.overlay_settings_save_desc,
                    primary = true
                ).apply {
                    setOnClickListener {
                        saveOverlaySettings(
                            interval.second,
                            random.second,
                            rounds.second,
                            tapHold.second,
                            pointRepeat.second,
                            holdAction.second,
                            swipeMs.second
                        )
                    }
                }
            )
        })
        return panel
    }

    private fun buildSettingField(labelRes: Int, value: String): Pair<LinearLayout, EditText> {
        val input = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            )
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(value)
            setSelectAllOnFocus(true)
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_secondary))
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(
                fillColor = color(R.color.surface_container),
                strokeColor = color(R.color.outline),
                radiusDp = 10f
            )
            setPadding(dp(10), 0, dp(10), 0)
            setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.post {
                        val inputMethodManager =
                            getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                        inputMethodManager.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        }
        val field = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            addView(TextView(this@OverlayService).apply {
                text = getString(labelRes)
                setTextColor(color(R.color.text_secondary))
                textSize = 11f
                setPadding(0, 0, 0, dp(4))
            })
            addView(input)
        }
        return field to input
    }

    private fun buildSettingRow(first: View, second: View?): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
            addView(first)
            if (second != null) {
                addView(View(this@OverlayService).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(8), 1)
                })
                addView(second)
            } else {
                addView(View(this@OverlayService).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        1,
                        1f
                    )
                })
            }
        }

    private fun saveOverlaySettings(
        intervalInput: EditText,
        randomInput: EditText,
        roundsInput: EditText,
        holdInput: EditText,
        pointRepeatInput: EditText,
        holdActionInput: EditText,
        swipeInput: EditText
    ) {
        val interval = intervalInput.text.toString().toLongOrNull()
        val random = randomInput.text.toString().toLongOrNull()
        val rounds = roundsInput.text.toString().toIntOrNull()
        val hold = holdInput.text.toString().toLongOrNull()
        val repeats = pointRepeatInput.text.toString().toIntOrNull()
        val holdAction = holdActionInput.text.toString().toLongOrNull()
        val swipeMs = swipeInput.text.toString().toLongOrNull()
        val valid = interval != null && interval >= TapPoint.MIN_TIME_MS &&
            random != null && random >= 0L && rounds != null && rounds >= 0 &&
            hold != null && hold in AutoTapperConfig.MIN_HOLD_DURATION_MS..
            AutoTapperConfig.MAX_HOLD_DURATION_MS && repeats != null &&
            repeats in 1..AutoTapperConfig.MAX_POINT_REPEAT &&
            holdAction != null && holdAction in AutoTapperConfig.MIN_HOLD_DURATION_MS..
            AutoTapperConfig.MAX_HOLD_DURATION_MS &&
            swipeMs != null && swipeMs in TapPoint.MIN_SWIPE_DURATION_MS..
            TapPoint.MAX_SWIPE_DURATION_MS
        if (!valid) {
            Toast.makeText(this, R.string.overlay_settings_invalid, Toast.LENGTH_LONG).show()
            return
        }
        AutoTapperConfig.saveBaseConfig(this, interval!!, random!!, rounds!!)
        AutoTapperConfig.saveDefaultPointSettings(this, hold!!, repeats!!)
        AutoTapperConfig.prefs(this).edit()
            .putLong(AutoTapperConfig.KEY_DEFAULT_HOLD_ACTION_MS, holdAction!!)
            .putLong(AutoTapperConfig.KEY_DEFAULT_SWIPE_MS, swipeMs!!)
            .apply()
        AutoTapperConfig.applyDefaultPointSettingsToAll(this)
        broadcastPointsChanged()
        refreshControllerState()
        toggleSettingsPanel()
    }

    private fun toggleSettingsPanel() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) return
        val panel = settingsPanelView ?: return
        settingsExpanded = !settingsExpanded
        settingsButtonView?.setColorFilter(
            color(if (settingsExpanded) R.color.primary else R.color.text_primary)
        )
        if (settingsExpanded) {
            setControllerFocusable(true)
            panel.visibility = View.VISIBLE
            panel.alpha = 0f
            panel.translationY = -dp(8).toFloat()
            panel.animate().alpha(1f).translationY(0f).setDuration(200L).start()
            panel.post {
                controllerView?.let { keepWindowInPlace(it) }
            }
        } else {
            setControllerFocusable(false)
            panel.animate()
                .alpha(0f)
                .translationY((-dp(8)).toFloat())
                .setDuration(160L)
                .withEndAction {
                    panel.visibility = View.GONE
                    controllerView?.post {
                        controllerView?.let { keepWindowInPlace(it) }
                    }
                }
                .start()
        }
    }

    private fun setControllerFocusable(focusable: Boolean) {
        // 设置面板挂在 sideHost 独立窗口里；必须让它也能拿到焦点，否则里面
        // 的 EditText 点不出键盘、无法编辑。控制条窗口同步切换，保持一致。
        val views = listOfNotNull(controlHostView, sideHostView)
        if (views.isEmpty()) return
        views.forEach { view ->
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            params.flags = if (focusable) {
                (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            } else {
                (params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
            }
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            runCatching { windowManager.updateViewLayout(view, params) }
            if (!focusable) {
                view.clearFocus()
            }
        }
        if (!focusable) {
            val inputMethodManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            views.forEach { runCatching { inputMethodManager.hideSoftInputFromWindow(it.windowToken, 0) } }
        }
    }

    private fun showPickerOverlay() {
        if (pickerActive || sessionActive()) return

        sessionStartCount = AutoTapperConfig.loadPoints(this).size
        settingsExpanded = false
        pickerActive = true
        pendingSwipeStart = null
        awaitingPickType = false
        val view = ensurePickerLayer()
        // 进入真正取点，恢复蒙层背景（选类型阶段是透明的）
        view.findViewById<View>(R.id.capture_root)
            .setBackgroundResource(R.color.picker_scrim)
        view.visibility = View.VISIBLE
        setPickerTouchable(true)
        // 选完类型就隐藏整个控制条，取点区域完全不被遮挡
        controlHostView?.visibility = View.GONE
        refreshMarkers()
    }

    private fun ensurePickerLayer(): View {
        pickerView?.let { return it }
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_layout, null)
        view.findViewById<View>(R.id.capture_root).setOnTouchListener { _, event ->
            if (event.action != MotionEvent.ACTION_DOWN) {
                return@setOnTouchListener true
            }
            when {
                pickerActive -> addPickedPoint(event.rawX.toInt(), event.rawY.toInt())
                awaitingPickType -> cancelTypeSelection()
            }
            true
        }
        view.visibility = View.GONE
        windowManager.addView(view, fullscreenLayoutParams(active = false))
        pickerView = view
        return view
    }

    /** 取点层触摸开关：选类型阶段用于接收"点外部取消"，取点阶段用于落点。 */
    private fun setPickerTouchable(touchable: Boolean) {
        val view = pickerView ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        params.flags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    /** 选类型阶段：显示透明捕获层，点面板外任意处即取消，不改变屏幕外观。 */
    private fun showTypePickerCapture() {
        val view = ensurePickerLayer()
        view.findViewById<View>(R.id.capture_root)
            .setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.visibility = View.VISIBLE
        setPickerTouchable(true)
    }

    private fun hideTypePickerCapture() {
        pickerView?.visibility = View.GONE
        setPickerTouchable(false)
    }

    /** 取消"选动作类型"：面板消失，回到正常控制器，不进入取点。 */
    private fun cancelTypeSelection() {
        if (!awaitingPickType) return
        awaitingPickType = false
        pickerActive = false
        pendingSwipeStart = null
        hideTypePickerCapture()
        controlHostView?.visibility = View.VISIBLE
        rebuildExpandedControllerOnTop()
    }

    private fun dismissPickerOverlay() {
        pickerActive = false
        awaitingPickType = false
        pendingSwipeStart = null
        controlHostView?.visibility = View.VISIBLE
        val view = pickerView ?: return
        view.visibility = View.GONE
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun addPickedPoint(x: Int, y: Int) {
        if (sessionActive()) return
        if (pickerActionType == TapPoint.TYPE_SWIPE) {
            val start = pendingSwipeStart
            if (start == null) {
                pendingSwipeStart = x to y
                Toast.makeText(
                    this,
                    R.string.overlay_pick_swipe_end_hint,
                    Toast.LENGTH_SHORT
                ).show()
                refreshControllerState()
                return
            }
            AutoTapperConfig.addPoint(
                this,
                start.first,
                start.second,
                TapPoint.TYPE_SWIPE,
                x,
                y,
                TapPoint.DEFAULT_SWIPE_DURATION_MS
            )
            pendingSwipeStart = null
        } else {
            AutoTapperConfig.addPoint(
                this,
                x,
                y,
                pickerActionType,
                -1,
                -1,
                TapPoint.DEFAULT_SWIPE_DURATION_MS
            )
        }
        broadcastPointsChanged(x, y)
        refreshMarkers()
        // 一次只取一个点（滑动由起点+终点组成），完成后立即恢复悬浮窗
        finishPicking()
    }

    private fun finishPicking() {
        pendingSwipeStart = null
        dismissPickerOverlay()
        rebuildExpandedControllerOnTop()
        refreshMarkers()
    }

    private fun cancelPicking() {
        pendingSwipeStart = null
        rollbackPickedPoints()
        dismissPickerOverlay()
        rebuildExpandedControllerOnTop()
        refreshMarkers()
    }

    private fun rollbackPickedPoints() {
        val all = AutoTapperConfig.loadPoints(this)
        if (all.size > sessionStartCount) {
            AutoTapperConfig.savePoints(this, all.take(sessionStartCount))
        }
        broadcastPointsChanged()
    }

    private fun rebuildExpandedControllerOnTop() {
        val host = controlHostView ?: run {
            showExpandedController(animate = false)
            return
        }
        clearControllerRefs()
        val view = buildControllerView(collapsed = false)
        host.removeAllViews()
        host.addView(view)
        controllerView = view
        view.post {
            if (controllerView === view) {
                keepWindowInPlace(host)
            }
        }
        refreshControllerState()
    }

    private fun broadcastPointsChanged(x: Int = -1, y: Int = -1) {
        sendBroadcast(
            Intent(AutoTapperConfig.ACTION_POINT_SELECTED)
                .setPackage(packageName)
                .putExtra(AutoTapperConfig.EXTRA_TAP_X, x)
                .putExtra(AutoTapperConfig.EXTRA_TAP_Y, y)
        )
    }

    private fun removeLastPoint() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) return

        if (AutoTapperConfig.loadPoints(this).isEmpty()) {
            Toast.makeText(this, R.string.no_point_to_delete_toast, Toast.LENGTH_SHORT).show()
            return
        }

        AutoTapperConfig.removeLastPoint(this)
        broadcastPointsChanged()
        refreshControllerState()
        refreshMarkers()
    }

    private fun clearAllPoints() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) return
        if (AutoTapperConfig.loadPoints(this).isEmpty()) {
            Toast.makeText(this, R.string.no_point_to_delete_toast, Toast.LENGTH_SHORT).show()
            return
        }
        AutoTapperConfig.clearPoints(this)
        broadcastPointsChanged()
        refreshControllerState()
        refreshMarkers()
    }

    private fun handleStopOrClearAll() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) {
            sendBroadcast(Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName))
        } else {
            clearAllPoints()
        }
    }

    private fun toggleClicking() {
        if (pendingAction == AutoTapperConfig.PENDING_STOP) return
        if (pendingAction == AutoTapperConfig.PENDING_PAUSE) {
            sendBroadcast(Intent(AutoTapperConfig.ACTION_RESUME_CLICKING).setPackage(packageName))
            return
        }
        if (isClicking) {
            sendBroadcast(Intent(AutoTapperConfig.ACTION_PAUSE_CLICKING).setPackage(packageName))
            return
        }

        if (isPaused) {
            sendBroadcast(Intent(AutoTapperConfig.ACTION_RESUME_CLICKING).setPackage(packageName))
            return
        }

        if (!PermissionUtils.isAccessibilityServiceEnabled(this, AutoClickService::class.java)) {
            Toast.makeText(this, R.string.accessibility_permission_required, Toast.LENGTH_SHORT)
                .show()
            return
        }

        if (AutoTapperConfig.loadPoints(this).isEmpty()) {
            Toast.makeText(this, R.string.point_required, Toast.LENGTH_SHORT).show()
            return
        }

        if (settingsExpanded) toggleSettingsPanel()
        // 取点模式的全屏捕获层绝不能留到脚本运行阶段，否则会挡住整个屏幕。
        if (pickerActive) finishPicking()
        sendBroadcast(Intent(AutoTapperConfig.ACTION_START_CLICKING).setPackage(packageName))
    }

    private fun refreshControllerAlpha() {
        controllerAlpha = AutoTapperConfig.getControllerAlpha(this)
        // 悬浮球是控制器根布局的子视图，只需在根布局上设置一次透明度
        controllerView?.alpha = controllerAlpha
    }

    private fun refreshControllerState() {
        val hasPoint = AutoTapperConfig.hasPoints(this)
        val sessionActive = isClicking || isPaused ||
            pendingAction != AutoTapperConfig.PENDING_NONE

        collapsedPlayButtonView?.apply {
            setImageResource(
                if (isClicking) R.drawable.ic_overlay_pause else R.drawable.ic_overlay_play
            )
            isEnabled = !sessionActive
            alpha = if (isEnabled) 1f else 0.5f
        }

        playButtonView?.apply {
            setImageResource(if (isClicking) R.drawable.ic_overlay_pause else R.drawable.ic_overlay_play)
            isEnabled = pendingAction != AutoTapperConfig.PENDING_STOP
            alpha = if (isEnabled) 1f else 0.45f
            contentDescription = getString(
                when {
                    pendingAction == AutoTapperConfig.PENDING_PAUSE ->
                        R.string.overlay_resume_button_desc
                    isClicking -> R.string.overlay_pause_button_desc
                    isPaused -> R.string.overlay_resume_button_desc
                    else -> R.string.overlay_play_button_desc
                }
            )
            TooltipCompat.setTooltipText(this, contentDescription)
        }

        addButtonView?.apply {
            isEnabled = !sessionActive
            alpha = if (isEnabled) 1f else 0.45f
        }
        settingsButtonView?.apply {
            isEnabled = !sessionActive
            alpha = if (isEnabled) 1f else 0.45f
        }
        // 方案 / 保存方案：运行、暂停或有待处理动作时不可用
        profilesButtonView?.apply {
            isEnabled = !sessionActive
            alpha = if (isEnabled) 1f else 0.45f
        }
        saveProfileButtonView?.apply {
            isEnabled = !sessionActive
            alpha = if (isEnabled) 1f else 0.45f
        }
        clearButtonView?.apply {
            isEnabled = hasPoint && !sessionActive
            alpha = if (isEnabled) 1f else 0.45f
        }
        stopButtonView?.apply {
            isEnabled = (sessionActive && pendingAction != AutoTapperConfig.PENDING_STOP) ||
                (!sessionActive && hasPoint)
            alpha = if (isEnabled) 1f else 0.45f
            val clearing = !sessionActive
            setImageResource(
                if (clearing) R.drawable.ic_overlay_clear_all else R.drawable.ic_overlay_stop
            )
            contentDescription = getString(
                if (clearing) R.string.overlay_clear_all_button_desc
                else R.string.overlay_stop_button_desc
            )
            TooltipCompat.setTooltipText(this, contentDescription)
        }
        controllerBarView?.background = null
        refreshStatusCapsule(sessionActive)
    }

    /** 运行状态胶囊：运行/暂停/取点时显示一行简短状态，点击可展开完整详情。 */
    private fun refreshStatusCapsule(sessionActive: Boolean) {
        // 胶囊是独立固定窗口，只在运行/暂停/取点时显示，脚本一停立即隐藏。
        // 它既不参与悬浮条尺寸计算，也不触发悬浮条重定位。
        val showCapsule = sessionActive || pickerActive
        statusWrapView?.visibility = View.VISIBLE
        setStatusHostVisible(showCapsule, touchable = showCapsule && !pickerActive)
        if (showCapsule) {
            statusTextView?.text = buildStatusCapsuleText()
            statusDetailView?.text = buildControllerStatusText() + "\n" +
                buildControllerPointsText()
        }
        val detail = statusDetailView
        if (detail != null) {
            detail.visibility = if (showCapsule && statusDetailExpanded && !pickerActive) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        updateStatusDot()
        statusCapsuleVisible = showCapsule
    }

    private fun buildStatusCapsuleText(): String {
        if (pickerActive) {
            if (pendingSwipeStart != null) {
                return getString(R.string.overlay_pick_swipe_end_hint)
            }
            return getString(
                R.string.overlay_pick_counter_with_type,
                AutoTapperConfig.loadPoints(this).size,
                actionTypeLabel(pickerActionType)
            )
        }
        val total = AutoTapperConfig.loadPoints(this).size
        return when {
            pendingAction == AutoTapperConfig.PENDING_STOP ->
                getString(R.string.overlay_state_stopping)
            pendingAction == AutoTapperConfig.PENDING_PAUSE ->
                getString(R.string.overlay_state_pause_pending)
            isClicking && currentPointIndex in 0 until total ->
                getString(
                    R.string.overlay_capsule_running_point,
                    roundsCompleted,
                    currentPointIndex + 1,
                    total
                )
            isClicking -> getString(R.string.overlay_capsule_running, roundsCompleted)
            isPaused -> getString(R.string.overlay_capsule_paused, roundsCompleted)
            else -> getString(R.string.overlay_state_idle)
        }
    }

    private fun updateStatusDot() {
        val dot = statusDotView ?: return
        val pulsing = isClicking && pendingAction == AutoTapperConfig.PENDING_NONE
        val dotColor = color(
            when {
                isClicking -> R.color.primary
                isPaused -> R.color.accent
                else -> R.color.text_secondary
            }
        )
        dot.background = roundedDrawable(dotColor, dotColor, 4f, GradientDrawable.OVAL)
        if (pulsing == statusDotPulsing) return
        statusDotPulsing = pulsing
        statusDotAnimator?.cancel()
        statusDotAnimator = null
        dot.alpha = 1f
        if (pulsing) {
            statusDotAnimator = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.2f).apply {
                duration = 700L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                start()
            }
        }
    }

    /** 折叠 / 展开“设置、方案、保存方案”这一组按钮。 */
    private fun toggleMoreSection() {
        if (pickerActive) return
        barMoreExpanded = !barMoreExpanded
        AutoTapperConfig.saveOverlayMoreExpanded(this, barMoreExpanded)
        if (settingsExpanded) {
            settingsExpanded = false
            setControllerFocusable(false)
        }
        rebuildExpandedControllerOnTop()
    }

    /** 点“方案”：列出已保存方案，点一下即可整套加载。 */
    private fun showOverlayProfileList() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) return

        val profiles = AutoTapperConfig.loadProfiles(this)
        if (profiles.isEmpty()) {
            Toast.makeText(this, R.string.profile_list_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val activeId = AutoTapperConfig.getActiveProfile(this)?.id
        val labels = profiles.map { profile ->
            val roundsText = if (profile.repeatCount == 0) {
                getString(R.string.overlay_repeat_infinite)
            } else {
                getString(R.string.overlay_repeat_finite, profile.repeatCount)
            }
            val summary = getString(
                R.string.profile_summary_template,
                profile.points.size,
                profile.intervalMs,
                roundsText
            )
            if (profile.id == activeId) {
                "${profile.name} · $summary · ${getString(R.string.profile_active_short)}"
            } else {
                "${profile.name} · $summary"
            }
        }.toTypedArray()
        val checked = profiles.indexOfFirst { it.id == activeId }.coerceAtLeast(0)

        val dialog = overlayDialogBuilder()
            .setTitle(R.string.profile_select_title)
            .setSingleChoiceItems(labels, checked) { choice, which ->
                val target = profiles[which]
                choice.dismiss()
                activateProfileFromOverlay(target.id)
            }
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        showOverlayDialog(dialog, showKeyboard = false)
    }

    private fun activateProfileFromOverlay(profileId: String) {
        val profile = AutoTapperConfig.activateProfile(this, profileId) ?: return
        statusDetailExpanded = false
        refreshControllerState()
        refreshMarkers()
        broadcastPointsChanged()
        Toast.makeText(
            this,
            getString(R.string.profile_loaded, profile.name),
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 点“保存方案”：弹窗输入方案名称，同名则覆盖，新名称则另存一份。 */
    private fun showOverlaySaveProfileDialog(pendingSwitchProfileId: String? = null) {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) return

        val themedContext = ContextThemeWrapper(this, R.style.Theme_AutoTapper)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.dialog_profile_name, null)
        val nameInput = view.findViewById<EditText>(R.id.et_profile_name)
        nameInput.setText(AutoTapperConfig.getActiveProfile(this)?.name.orEmpty())
        nameInput.setSelection(nameInput.text.length)

        val nameDialog = overlayDialogBuilder()
            .setTitle(R.string.profile_save_title)
            .setView(view)
            .setPositiveButton(R.string.profile_save, null)
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        nameDialog.setOnShowListener {
            nameInput.requestFocus()
            nameDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) {
                    nameInput.error = getString(R.string.profile_name_hint)
                    return@setOnClickListener
                }
                val existing = AutoTapperConfig.loadProfiles(this)
                    .firstOrNull { it.name.equals(name, ignoreCase = true) }
                val activeId = AutoTapperConfig.getActiveProfile(this)?.id
                if (existing != null && existing.id != activeId) {
                    nameDialog.dismiss()
                    showOverlayConfirmDialog(
                        titleRes = R.string.profile_overwrite_title,
                        message = getString(R.string.profile_overwrite_message, existing.name),
                        positiveRes = R.string.profile_update,
                        neutralRes = 0,
                        onPositive = {
                            afterProfileSaved(
                                AutoTapperConfig.saveCurrentProfile(this, name),
                                pendingSwitchProfileId
                            )
                        },
                        onNeutral = {}
                    )
                } else {
                    nameDialog.dismiss()
                    afterProfileSaved(
                        AutoTapperConfig.saveCurrentProfile(this, name),
                        pendingSwitchProfileId
                    )
                }
            }
        }
        showOverlayDialog(nameDialog, showKeyboard = true)
    }

    private fun afterProfileSaved(saved: AutomationProfile, pendingSwitchProfileId: String?) {
        Toast.makeText(
            this,
            getString(R.string.profile_saved, saved.name),
            Toast.LENGTH_SHORT
        ).show()
        if (pendingSwitchProfileId != null) {
            activateProfileFromOverlay(pendingSwitchProfileId)
        }
    }

    private fun showOverlayConfirmDialog(
        titleRes: Int,
        message: String,
        positiveRes: Int,
        neutralRes: Int,
        onPositive: () -> Unit,
        onNeutral: () -> Unit
    ) {
        val builder = overlayDialogBuilder()
            .setTitle(titleRes)
            .setMessage(message)
            .setPositiveButton(positiveRes) { _, _ -> onPositive() }
        if (neutralRes != 0) {
            builder.setNeutralButton(neutralRes) { _, _ -> onNeutral() }
        }
        val dialog = builder
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        showOverlayDialog(dialog, showKeyboard = false)
    }

    /** 悬浮窗所在窗口不持有焦点，对话框需要使用应用主题并设置悬浮窗类型才能正常弹出。 */
    private fun overlayDialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.Theme_AutoTapper))

    private fun showOverlayDialog(dialog: AlertDialog, showKeyboard: Boolean) {
        dialog.window?.setType(overlayWindowType())
        dialog.window?.setSoftInputMode(
            if (showKeyboard) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            }
        )
        dialog.show()
    }

    /**
     * 点「＋」后弹出的「新增点位动作」选择框。
     * 用系统居中的 Dialog（而非挂在悬浮窗旁的面板），因此不会被全屏取点捕获层盖住、
     * 也不会随悬浮条移动；选中即关闭并进入取点，点取消/外部则直接关闭。
     */
    private fun showPickerTypeDialog() {
        if (sessionActive()) return
        dismissPickerOverlay()
        val options = arrayOf(
            TapPoint.TYPE_TAP to R.string.overlay_type_tap,
            TapPoint.TYPE_HOLD to R.string.overlay_type_hold,
            TapPoint.TYPE_SWIPE to R.string.overlay_type_swipe
        )
        val labels = options.map { getString(it.second) }.toTypedArray()
        val checkedIndex = options.indexOfFirst { it.first == pickerActionType }
            .coerceAtLeast(0)
        val dialog = overlayDialogBuilder()
            .setTitle(R.string.overlay_pick_type_title)
            .setSingleChoiceItems(labels, checkedIndex) { dlg, which ->
                pickerActionType = options[which].first
                pendingSwipeStart = null
                dlg.dismiss()
                showPickerOverlay()
                Toast.makeText(
                    this,
                    if (pickerActionType == TapPoint.TYPE_SWIPE) {
                        R.string.overlay_pick_swipe_start_hint
                    } else {
                        R.string.overlay_pick_tap_hint
                    },
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        showOverlayDialog(dialog, showKeyboard = false)
    }

    private fun sessionActive(): Boolean =
        isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE

    private fun actionTypeLabel(type: String): String = getString(
        when (TapPoint.normalizeType(type)) {
            TapPoint.TYPE_HOLD -> R.string.overlay_type_hold
            TapPoint.TYPE_SWIPE -> R.string.overlay_type_swipe
            else -> R.string.overlay_type_tap
        }
    )

    /** 取点模式下显示在竖直条旁的「本次新增点位动作类型」选择器。 */
    private fun buildPickerTypePanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(
                color(R.color.surface_container_high),
                color(R.color.outline),
                12f
            )
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                dp(112),
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                marginStart = if (dockOnRight) 0 else dp(6)
                marginEnd = if (dockOnRight) dp(6) else 0
            }
        }
        panel.addView(TextView(this).apply {
            text = getString(R.string.overlay_pick_type_title)
            textSize = 12f
            setTextColor(color(R.color.text_secondary))
        })
        listOf(
            TapPoint.TYPE_TAP to R.string.overlay_type_tap,
            TapPoint.TYPE_HOLD to R.string.overlay_type_hold,
            TapPoint.TYPE_SWIPE to R.string.overlay_type_swipe
        ).forEach { (type, labelRes) ->
            val selected = type == pickerActionType
            panel.addView(TextView(this).apply {
                text = getString(labelRes)
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(color(if (selected) R.color.on_primary else R.color.text_primary))
                background = roundedDrawable(
                    color(if (selected) R.color.primary else R.color.surface_container),
                    color(R.color.outline),
                    8f
                )
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                setOnClickListener {
                    if (sessionActive()) return@setOnClickListener
                    pickerActionType = type
                    pendingSwipeStart = null
                    // 选完类型立刻隐藏控制条，进入取点模式
                    showPickerOverlay()
                    Toast.makeText(
                        this@OverlayService,
                        if (type == TapPoint.TYPE_SWIPE) {
                            R.string.overlay_pick_swipe_start_hint
                        } else {
                            R.string.overlay_pick_tap_hint
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })
        }
        panel.addView(TextView(this).apply {
            text = getString(R.string.cancel_capture)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.text_secondary))
            setPadding(dp(6), dp(8), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            setOnClickListener { cancelTypeSelection() }
        })
        return panel
    }

    private fun toggleMarkersHidden() {
        markersHidden = !markersHidden
        AutoTapperConfig.saveMarkersHidden(this, markersHidden)
        Toast.makeText(
            this,
            if (markersHidden) R.string.overlay_markers_hidden_toast
            else R.string.overlay_markers_shown_toast,
            Toast.LENGTH_SHORT
        ).show()
        expandedPointIndex = -1
        rebuildExpandedControllerOnTop()
        refreshMarkers()
    }

    /** 所有滑动轨迹画在一层不接收触摸的全屏视图上。 */
    private inner class SwipeLinesView(context: Context) : View(context) {
        var lines: List<Pair<Pair<Int, Int>, Pair<Int, Int>>> = emptyList()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = color(R.color.accent)
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            pathEffect = DashPathEffect(floatArrayOf(dp(6).toFloat(), dp(5).toFloat()), 0f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // 标记窗口用屏幕绝对坐标，这里换算到全屏图层自己的坐标系，
            // 保证虚线两端正好落在两个箭头的中心。
            val origin = IntArray(2)
            getLocationOnScreen(origin)
            lines.forEach { (start, end) ->
                canvas.drawLine(
                    (start.first - origin[0]).toFloat(),
                    (start.second - origin[1]).toFloat(),
                    (end.first - origin[0]).toFloat(),
                    (end.second - origin[1]).toFloat(),
                    paint
                )
            }
        }
    }

    private fun ensureSwipeLayer(): SwipeLinesView {
        swipeLayerView?.let { return it }
        val view = SwipeLinesView(this)
        windowManager.addView(view, fullscreenLayoutParams(active = false))
        swipeLayerView = view
        return view
    }

    private fun markerIcon(point: TapPoint, isEnd: Boolean = false): Int = when {
        point.actionType == TapPoint.TYPE_SWIPE && isEnd -> R.drawable.ic_point_swipe_end
        point.actionType == TapPoint.TYPE_SWIPE -> R.drawable.ic_point_swipe_start
        point.actionType == TapPoint.TYPE_HOLD -> R.drawable.ic_point_hold
        else -> R.drawable.ic_point_tap
    }

    private fun markerParams(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        touchable: Boolean
    ): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        return WindowManager.LayoutParams(
            width,
            height,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
    }

    private fun newMarkerArrow(): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun newMarkerBadge(): TextView = TextView(this).apply {
        textSize = 11f
        gravity = Gravity.CENTER
        setTextColor(color(R.color.on_primary))
        background = roundedDrawable(color(R.color.primary), color(R.color.primary_dark), 8f)
        setPadding(dp(4), dp(2), dp(4), dp(2))
        minWidth = dp(18)
    }

    private fun newMarkerDetail(): TextView = TextView(this).apply {
        textSize = 11f
        setTextColor(color(R.color.text_primary))
        visibility = View.GONE
        background = roundedDrawable(
            color(R.color.surface_container_high),
            color(R.color.outline),
            8f
        )
        setPadding(dp(7), dp(6), dp(7), dp(6))
        setOnClickListener { view ->
            val index = view.tag as? Int ?: -1
            if (index >= 0 && !sessionActive()) openPointEditor(index)
        }
    }

    /** 直接在悬浮层弹出点位编辑表单，不启动主界面，游戏画面保持在前台。 */
    private fun openPointEditor(index: Int) {
        if (sessionActive()) return
        val point = AutoTapperConfig.loadPoints(this).getOrNull(index) ?: return
        val themed = ContextThemeWrapper(this, R.style.Theme_AutoTapper)
        val view = LayoutInflater.from(themed).inflate(R.layout.dialog_point_settings, null)
        val delayInput = view.findViewById<EditText>(R.id.et_point_delay)
        val repeatInput = view.findViewById<EditText>(R.id.et_point_repeat)
        val holdInput = view.findViewById<EditText>(R.id.et_point_hold)
        val holdActionInput = view.findViewById<EditText>(R.id.et_point_hold_action)
        val tapSettings = view.findViewById<View>(R.id.group_tap_settings)
        val holdSettings = view.findViewById<View>(R.id.group_hold_settings)
        val actionGroup = view.findViewById<RadioGroup>(R.id.rg_point_action)
        val swipeSettings = view.findViewById<View>(R.id.group_swipe_settings)
        val endXInput = view.findViewById<EditText>(R.id.et_point_end_x)
        val endYInput = view.findViewById<EditText>(R.id.et_point_end_y)
        val swipeDurationInput = view.findViewById<EditText>(R.id.et_point_swipe_duration)

        delayInput.setText(point.delayMs.toString())
        repeatInput.setText(point.repeatCount.toString())
        val pointType = TapPoint.normalizeType(point.actionType)
        holdInput.setText(
            if (pointType == TapPoint.TYPE_HOLD) {
                AutoTapperConfig.getDefaultHoldActionMs(this).toString()
            } else {
                point.holdDurationMs.toString()
            }
        )
        holdActionInput.setText(
            if (pointType == TapPoint.TYPE_HOLD) {
                point.holdDurationMs.toString()
            } else {
                AutoTapperConfig.getDefaultHoldActionMs(this).toString()
            }
        )
        actionGroup.check(
            when (pointType) {
                TapPoint.TYPE_HOLD -> R.id.rb_point_hold
                TapPoint.TYPE_SWIPE -> R.id.rb_point_swipe
                else -> R.id.rb_point_tap
            }
        )
        endXInput.setText(if (point.endX >= 0) point.endX.toString() else "")
        endYInput.setText(if (point.endY >= 0) point.endY.toString() else "")
        swipeDurationInput.setText(point.swipeDurationMs.toString())
        fun selectedType(): String = when (actionGroup.checkedRadioButtonId) {
            R.id.rb_point_hold -> TapPoint.TYPE_HOLD
            R.id.rb_point_swipe -> TapPoint.TYPE_SWIPE
            else -> TapPoint.TYPE_TAP
        }
        fun syncTypeFields() {
            val type = selectedType()
            tapSettings.visibility = if (type == TapPoint.TYPE_TAP) View.VISIBLE else View.GONE
            holdSettings.visibility = if (type == TapPoint.TYPE_HOLD) View.VISIBLE else View.GONE
            swipeSettings.visibility = if (type == TapPoint.TYPE_SWIPE) View.VISIBLE else View.GONE
        }
        syncTypeFields()
        actionGroup.setOnCheckedChangeListener { _, _ -> syncTypeFields() }

        val dialog = overlayDialogBuilder()
            .setTitle(getString(R.string.edit_point_title, index + 1, point.x, point.y))
            .setView(view)
            .setPositiveButton(R.string.save_changes, null)
            .setNegativeButton(R.string.cancel_capture, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val delay = delayInput.text.toString().toLongOrNull()
                val repeat = repeatInput.text.toString().toIntOrNull()
                val type = selectedType()
                val tapHold = holdInput.text.toString().toLongOrNull()
                val longHold = holdActionInput.text.toString().toLongOrNull()
                val endX = endXInput.text.toString().toIntOrNull()
                val endY = endYInput.text.toString().toIntOrNull()
                val swipeDuration = swipeDurationInput.text.toString().toLongOrNull()
                val swipeValid = type != TapPoint.TYPE_SWIPE || (
                    endX != null && endX >= 0 && endY != null && endY >= 0 &&
                        swipeDuration != null &&
                        swipeDuration in TapPoint.MIN_SWIPE_DURATION_MS..TapPoint.MAX_SWIPE_DURATION_MS
                    )
                val holdValid = when (type) {
                    TapPoint.TYPE_HOLD -> longHold != null &&
                        longHold in AutoTapperConfig.MIN_HOLD_DURATION_MS..AutoTapperConfig.MAX_HOLD_DURATION_MS
                    TapPoint.TYPE_TAP -> tapHold != null &&
                        tapHold in AutoTapperConfig.MIN_HOLD_DURATION_MS..AutoTapperConfig.MAX_HOLD_DURATION_MS
                    else -> true
                }
                val valid = delay != null && delay >= 0L &&
                    repeat != null && repeat in 1..AutoTapperConfig.MAX_POINT_REPEAT &&
                    holdValid && swipeValid
                if (!valid) {
                    val messageRes = if (!swipeValid) {
                        R.string.point_swipe_invalid
                    } else {
                        R.string.point_settings_invalid
                    }
                    Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val savedHold = when (type) {
                    TapPoint.TYPE_HOLD -> longHold!!
                    TapPoint.TYPE_TAP -> tapHold!!
                    else -> point.holdDurationMs
                }
                AutoTapperConfig.updatePointAt(
                    this,
                    index,
                    point.copy(
                        delayMs = delay!!,
                        repeatCount = repeat!!,
                        holdDurationMs = savedHold,
                        actionType = type,
                        endX = if (type == TapPoint.TYPE_SWIPE) endX!! else -1,
                        endY = if (type == TapPoint.TYPE_SWIPE) endY!! else -1,
                        swipeDurationMs = if (type == TapPoint.TYPE_SWIPE) {
                            swipeDuration!!
                        } else {
                            TapPoint.DEFAULT_SWIPE_DURATION_MS
                        }
                    )
                )
                dialog.dismiss()
                expandedPointIndex = -1
                broadcastPointsChanged()
                refreshControllerState()
                refreshMarkers()
                Toast.makeText(this, R.string.point_action_saved, Toast.LENGTH_SHORT).show()
            }
        }
        try {
            showOverlayDialog(dialog, showKeyboard = true)
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.point_settings_invalid, Toast.LENGTH_LONG).show()
        }
    }

    private fun buildPointInfo(point: TapPoint, index: Int): String {
        if (point.actionType == TapPoint.TYPE_SWIPE && point.endX >= 0 && point.endY >= 0) {
            return getString(
                R.string.overlay_point_info_swipe_template,
                index + 1,
                point.x,
                point.y,
                point.endX,
                point.endY,
                point.swipeDurationMs
            )
        }
        return getString(
            R.string.overlay_point_info_template,
            index + 1,
            actionTypeLabel(point.actionType),
            point.x,
            point.y
        )
    }

    private fun arrowDragListener() = View.OnTouchListener { view, event ->
        if (sessionActive()) return@OnTouchListener false
        // 用 view 引用判定起点/终点，不依赖 tag：tag 在标记窗口销毁重建时会残留，
        // 一旦起点箭头被误判成终点，拖动就会把 x/y 写成 endX/endY，导致起点跑到终点且位置丢失。
        val matched = pointMarkers.indexOfFirst { it.arrow === view || it.endArrow === view }
        if (matched < 0) return@OnTouchListener false
        val isEnd = pointMarkers[matched].endArrow === view
        val index = matched
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val point = AutoTapperConfig.loadPoints(this).getOrNull(index)
                    ?: return@OnTouchListener true
                // 终点必须以终点坐标为基准，起点以起点坐标为基准
                val baseX = if (isEnd) point.endX else point.x
                val baseY = if (isEnd) point.endY else point.y
                markerDragStart[view] = intArrayOf(
                    event.rawX.toInt(), event.rawY.toInt(), baseX, baseY
                )
                expandedPointIndex = -1
                true
            }

            MotionEvent.ACTION_MOVE -> {
                // 状态在按下后翻转（脚本启动）时丢弃本次拖动，防止旧基准写坏坐标
                if (sessionActive() || PointWriteGuard.locked) {
                    markerDragStart.remove(view)
                    return@OnTouchListener true
                }
                val start = markerDragStart[view] ?: return@OnTouchListener true
                val dx = event.rawX.toInt() - start[0]
                val dy = event.rawY.toInt() - start[1]
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                    val point = AutoTapperConfig.loadPoints(this).getOrNull(index)
                        ?: return@OnTouchListener true
                    val nx = (start[2] + dx).coerceIn(0, screenWidth)
                    val ny = (start[3] + dy).coerceIn(0, screenHeight)
                    val updated = if (isEnd) {
                        point.copy(endX = nx, endY = ny)
                    } else {
                        point.copy(x = nx, y = ny)
                    }
                    if (updated != point) {
                        AutoTapperConfig.updatePointAt(this, index, updated)
                        // 只移动当前标记、只重画虚线，不重建窗口，保证跟手
                        val lp = view.layoutParams as? WindowManager.LayoutParams
                        if (lp != null) {
                            lp.x = nx - dp(13)
                            lp.y = ny - dp(13)
                            runCatching { windowManager.updateViewLayout(view, lp) }
                        }
                        // 序号/滑动标签跟着图标一起移动，视为同一个可拖动对象
                        val set = pointMarkers.getOrNull(matched)
                        val badge = if (isEnd) set?.endBadge else set?.badge
                        if (badge != null) {
                            val bp = badge.layoutParams as? WindowManager.LayoutParams
                            if (bp != null) {
                                bp.x = nx + dp(8)
                                bp.y = ny - dp(15)
                                runCatching { windowManager.updateViewLayout(badge, bp) }
                            }
                        }
                        refreshSwipeLines()
                    }
                }
                true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                markerDragStart.remove(view)
                broadcastPointsChanged()
                refreshMarkers()
                true
            }

            else -> true
        }
    }

    private fun buildControllerStatusText(): String {
        val prefs = AutoTapperConfig.prefs(this)
        val globalIntervalMs = prefs.getLong(
            AutoTapperConfig.KEY_INTERVAL_MS,
            400L
        ).coerceAtLeast(TapPoint.MIN_TIME_MS)
        val randomExtraMs = prefs.getLong(AutoTapperConfig.KEY_RANDOM_EXTRA_MS, 80L)
            .coerceAtLeast(TapPoint.MIN_TIME_MS)
        val repeatCount = prefs.getInt(AutoTapperConfig.KEY_REPEAT_COUNT, 0).coerceAtLeast(0)
        val currentPoint = AutoTapperConfig.loadPoints(this).getOrNull(currentPointIndex)
        val intervalMs = currentPoint?.delayMs?.takeIf { it > 0L } ?: globalIntervalMs
        val holdDurationMs = currentPoint?.holdDurationMs ?: TapPoint.DEFAULT_HOLD_DURATION_MS

        val repeatText = if (repeatCount == 0) {
            getString(R.string.overlay_repeat_infinite)
        } else {
            getString(R.string.overlay_repeat_finite, repeatCount)
        }
        val stateText = when {
            pendingAction == AutoTapperConfig.PENDING_STOP ->
                getString(R.string.overlay_state_stopping)
            pendingAction == AutoTapperConfig.PENDING_PAUSE ->
                getString(R.string.overlay_state_pause_pending)
            isClicking -> getString(R.string.overlay_state_running)
            isPaused -> getString(R.string.overlay_state_paused)
            else -> getString(R.string.overlay_state_idle)
        }

        return getString(
            R.string.overlay_status_template,
            stateText,
            intervalMs,
            intervalMs + randomExtraMs,
            repeatText,
            roundsCompleted,
            holdDurationMs
        )
    }

    private fun buildControllerPointsText(): String {
        val points = AutoTapperConfig.loadPoints(this)
        if (points.isEmpty()) {
            return getString(R.string.overlay_point_missing)
        }
        val maxShown = 2
        val head = points.take(maxShown).joinToString("  ") {
            getString(
                R.string.overlay_point_summary_template,
                actionTypeLabel(it.actionType),
                "(${it.x},${it.y})"
            )
        }
        val coordinates = if (points.size > maxShown) {
            "$head  ${getString(R.string.overlay_points_more, points.size - maxShown)}"
        } else {
            head
        }
        val current = points.getOrNull(currentPointIndex)
        if ((isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) &&
            current != null
        ) {
            val progress = getString(
                R.string.overlay_current_point_progress,
                currentPointIndex + 1,
                (pointRepeatProgress + 1).coerceAtMost(current.repeatCount),
                current.repeatCount
            )
            return "$progress\n$coordinates"
        }
        return coordinates
    }

    /** 只更新滑动虚线，拖动时调用，避免重建标记窗口打断触摸。 */
    private fun refreshSwipeLines() {
        val layer = swipeLayerView ?: return
        val points = AutoTapperConfig.loadPoints(this)
        layer.lines = points.filter {
            it.actionType == TapPoint.TYPE_SWIPE && it.endX >= 0 && it.endY >= 0
        }.map { (it.x to it.y) to (it.endX to it.endY) }
        layer.invalidate()
    }

    private fun refreshMarkers() {
        val points = AutoTapperConfig.loadPoints(this)
        // 标记显隐只由小眼睛决定；收起/展开或脚本运行都不再清除标记，
        // 否则标记窗口被销毁后重建会导致滑动起终点错位。
        if (points.isEmpty() || markersHidden) {
            hideMarkers()
            return
        }
        if (expandedPointIndex !in points.indices) expandedPointIndex = -1
        val editable = !sessionActive()

        val layer = ensureSwipeLayer()
        layer.visibility = View.VISIBLE
        refreshSwipeLines()

        while (pointMarkers.size < points.size) {
            val arrow = newMarkerArrow()
            val badge = newMarkerBadge()
            val detail = newMarkerDetail()
            val endArrow = newMarkerArrow()
            val endBadge = newMarkerBadge()
            arrow.setOnTouchListener(arrowDragListener())
            endArrow.setOnTouchListener(arrowDragListener())
            windowManager.addView(arrow, markerParams(0, 0, dp(26), dp(26), true))
            windowManager.addView(badge, markerParams(0, 0, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, true))
            windowManager.addView(detail, markerParams(0, 0, dp(160), WindowManager.LayoutParams.WRAP_CONTENT, true))
            windowManager.addView(endArrow, markerParams(0, 0, dp(26), dp(26), true))
            windowManager.addView(endBadge, markerParams(0, 0, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, true))
            pointMarkers.add(PointMarkerViews(arrow, badge, detail, endArrow, endBadge))
        }
        while (pointMarkers.size > points.size) {
            val removed = pointMarkers.removeAt(pointMarkers.size - 1)
            listOf(removed.arrow, removed.badge, removed.detail, removed.endArrow, removed.endBadge)
                .forEach { view ->
                    if (view != null) {
                        stopMarkerPulse(view)
                        markerDragStart.remove(view)
                        removeViewSafely(view)
                    }
                }
        }

        points.forEachIndexed { index, point ->
            val set = pointMarkers[index]
            val isSwipe = point.actionType == TapPoint.TYPE_SWIPE &&
                point.endX >= 0 && point.endY >= 0

            set.arrow.tag = DragTarget(index, false)
            set.arrow.setImageResource(markerIcon(point))
            set.arrow.setColorFilter(color(R.color.primary))
            set.arrow.visibility = if (markersHidden) View.GONE else View.VISIBLE
            windowManager.updateViewLayout(
                set.arrow,
                markerParams(point.x - dp(13), point.y - dp(13), dp(26), dp(26), editable)
            )
            if (index == currentPointIndex && sessionActive()) {
                startMarkerPulse(set.arrow)
            } else {
                stopMarkerPulse(set.arrow)
                set.arrow.alpha = 1f
                set.arrow.scaleX = 1f
                set.arrow.scaleY = 1f
            }

            set.badge.tag = index
            set.badge.text = (index + 1).toString()
            set.badge.background = roundedDrawable(
                color(if (index == expandedPointIndex) R.color.primary_dark else R.color.primary),
                color(R.color.primary_dark),
                8f
            )
            set.badge.visibility = if (markersHidden) View.GONE else View.VISIBLE
            set.badge.setOnClickListener { view ->
                val i = view.tag as? Int ?: -1
                if (i < 0 || sessionActive()) return@setOnClickListener
                expandedPointIndex = if (expandedPointIndex == i) -1 else i
                refreshMarkers()
            }
            windowManager.updateViewLayout(
                set.badge,
                markerParams(point.x + dp(8), point.y - dp(15), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, editable)
            )

            val showDetail = index == expandedPointIndex && editable
            set.detail.tag = index
            set.detail.visibility = if (showDetail) View.VISIBLE else View.GONE
            if (showDetail) {
                set.detail.text = buildPointInfo(point, index)
                val left = if (point.x + dp(24) + dp(160) < screenWidth - dp(8)) {
                    point.x + dp(24)
                } else {
                    (point.x - dp(166)).coerceAtLeast(dp(8))
                }
                val top = (point.y - dp(16)).coerceIn(
                    dp(8),
                    maxOf(dp(8), screenHeight - dp(96))
                )
                windowManager.updateViewLayout(
                    set.detail,
                    markerParams(left, top, dp(160), WindowManager.LayoutParams.WRAP_CONTENT, true)
                )
            }

            val endArrow = set.endArrow
            val endBadge = set.endBadge
            if (endArrow != null && endBadge != null) {
                val endVisible = isSwipe && !markersHidden
                endArrow.visibility = if (endVisible) View.VISIBLE else View.GONE
                endBadge.visibility = if (endVisible) View.VISIBLE else View.GONE
                if (endVisible) {
                    endArrow.tag = DragTarget(index, true)
                    endArrow.setImageResource(markerIcon(point, isEnd = true))
                    endArrow.setColorFilter(color(R.color.primary))
                    windowManager.updateViewLayout(
                        endArrow,
                        markerParams(point.endX - dp(13), point.endY - dp(13), dp(26), dp(26), editable)
                    )
                    endBadge.text = getString(R.string.overlay_type_swipe)
                    windowManager.updateViewLayout(
                        endBadge,
                        markerParams(point.endX + dp(8), point.endY - dp(15), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, false)
                    )
                }
            }
        }
    }

    private fun hideMarkers() {
        pointMarkers.forEach { set ->
            listOf(set.arrow, set.badge, set.detail, set.endArrow, set.endBadge).forEach { view ->
                if (view != null) {
                    stopMarkerPulse(view)
                    markerDragStart.remove(view)
                    removeViewSafely(view)
                }
            }
        }
        pointMarkers.clear()
        swipeLayerView?.visibility = View.GONE
    }

    private fun startMarkerPulse(view: View) {
        if (markerAnimators[view] != null) {
            return
        }
        val animator = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.25f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.25f),
            PropertyValuesHolder.ofFloat("alpha", 0.5f, 1f)
        ).apply {
            duration = 600L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        markerAnimators[view] = animator
    }

    private fun stopMarkerPulse(view: View) {
        markerAnimators.remove(view)?.cancel()
    }

    private fun floatLayoutParams(x: Int, y: Int) =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    private fun markerLayoutParams(x: Int, y: Int): WindowManager.LayoutParams {
        val size = dp(40)
        return WindowManager.LayoutParams(
            size,
            size,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x - size / 2
            this.y = y - size / 2
        }
    }

    private fun fullscreenLayoutParams(active: Boolean) =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                if (active) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

    private fun roundedDrawable(
        fillColor: Int,
        strokeColor: Int,
        radiusDp: Float,
        shape: Int = GradientDrawable.RECTANGLE
    ) = GradientDrawable().apply {
        this.shape = shape
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        setColor(fillColor)
        setStroke(dp(1), strokeColor)
    }

    private fun applyAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun removeViewSafely(view: View?) {
        view ?: return
        runCatching { windowManager.removeView(view) }
    }

    private fun closeController() {
        if (settingsExpanded) setControllerFocusable(false)
        if (pickerActive) rollbackPickedPoints()
        stopClickingIfNeeded()
        stopSelf()
    }

    private fun stopClickingIfNeeded() {
        if (isClicking || isPaused || pendingAction != AutoTapperConfig.PENDING_NONE) {
            sendBroadcast(Intent(AutoTapperConfig.ACTION_STOP_CLICKING).setPackage(packageName))
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private val screenWidth: Int
        get() = resources.displayMetrics.widthPixels

    private val screenHeight: Int
        get() = resources.displayMetrics.heightPixels

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "autotapper_overlay_controller"
        private const val NOTIFICATION_ID = 1001
        private const val SNAP_DURATION = 220L
    }
}
