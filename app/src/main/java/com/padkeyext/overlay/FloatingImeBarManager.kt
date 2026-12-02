package com.padkeyext.overlay

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Manages 3 decoupled non-focusable TYPE_APPLICATION_OVERLAY windows using explicit TOP|LEFT
 * coordinates so WindowManager never fights resizing transitions:
 * 1. idlePillView: edge-docked corner pill with elastic spring snap on release.
 * 2. idleDrawerView: fixed-width horizontal drawer sliding smoothly out from the pill.
 * 3. composingView: 2-row cursor-following candidate bar with snappy entrance.
 */
class FloatingImeBarManager(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pillView: ComposeView? = null
    private var pillOwner: ComposeLifecycleOwner? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private var drawerView: ComposeView? = null
    private var drawerOwner: ComposeLifecycleOwner? = null
    private var drawerParams: WindowManager.LayoutParams? = null

    private var composingView: ComposeView? = null
    private var composingOwner: ComposeLifecycleOwner? = null
    private var composingParams: WindowManager.LayoutParams? = null

    private var pillContentSlot: (@Composable () -> Unit)? = null
    private var drawerContentSlot: (@Composable () -> Unit)? = null
    private var composingContentSlot: (@Composable () -> Unit)? = null

    private var sessionActive = false
    private var isComposing = false
    private var isDrawerOpen = false
    private var positionMode = AppPrefs.settings.value.candidatePositionMode
    private var idleCompact = AppPrefs.settings.value.idlePillCompact
    private var idleDockedRight = AppPrefs.settings.value.idlePillDockedRight

    private var pillMeasuredW = 0
    private var pillMeasuredH = 0
    private var drawerMeasuredW = 0
    private var drawerMeasuredH = 0
    private var composingMeasuredW = 0
    private var composingMeasuredH = 0

    private var lastCursor: CursorRectF? = null
    private var tempComposingOffsetX = 0
    private var tempComposingOffsetY = 0

    private var isDraggingPill = false
    private var dragPillX = 0
    private var dragPillY = 0
    private var snapAnimator: ValueAnimator? = null
    private var drawerCloseRunnable: Runnable? = null

    private val _drawerAnimVisible = MutableStateFlow(false)
    val drawerAnimVisible: StateFlow<Boolean> = _drawerAnimVisible.asStateFlow()

    var onIdleDockSideChanged: ((Boolean) -> Unit)? = null
    var onRequestCloseDrawer: (() -> Unit)? = null

    val isShowing: Boolean
        get() = sessionActive && (pillView != null || composingView != null)

    fun showSession(
        pillContent: @Composable () -> Unit,
        drawerContent: @Composable () -> Unit,
        composingContent: @Composable () -> Unit
    ): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        pillContentSlot = pillContent
        drawerContentSlot = drawerContent
        composingContentSlot = composingContent
        sessionActive = true
        runOnMain { syncWindowsOnMain() }
        return true
    }

    fun updateState(
        isComposing: Boolean,
        isDrawerOpen: Boolean,
        positionMode: CandidatePositionMode,
        idleCompact: Boolean
    ) {
        val startedComposing = !this.isComposing && isComposing
        this.isComposing = isComposing
        if (startedComposing && isDrawerOpen) {
            this.isDrawerOpen = false
            runOnMain { onRequestCloseDrawer?.invoke() }
        } else {
            this.isDrawerOpen = isDrawerOpen
        }
        this.positionMode = positionMode
        this.idleCompact = idleCompact
        if (!sessionActive) return
        runOnMain { syncWindowsOnMain() }
    }

    fun updateCursor(cursor: CursorRectF?) {
        val prev = lastCursor
        if (cursor != null && prev != null &&
            (abs(cursor.left - prev.left) > 8f || abs(cursor.top - prev.top) > 8f)
        ) {
            tempComposingOffsetX = 0
            tempComposingOffsetY = 0
        }
        lastCursor = cursor
        if (sessionActive && isComposing) {
            runOnMain { updateComposingPositionOnMain() }
        }
    }

    fun clearCursor() {
        lastCursor = null
        tempComposingOffsetX = 0
        tempComposingOffsetY = 0
    }

    fun onPillMeasured(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        if (widthPx != pillMeasuredW || heightPx != pillMeasuredH) {
            pillMeasuredW = widthPx
            pillMeasuredH = heightPx
            if (sessionActive && !isDraggingPill && snapAnimator?.isRunning != true) {
                runOnMain {
                    updatePillPositionOnMain()
                    if (isDrawerOpen && drawerView != null) updateDrawerPositionOnMain()
                }
            }
        }
    }

    fun onDrawerMeasured(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        if (widthPx != drawerMeasuredW || heightPx != drawerMeasuredH) {
            drawerMeasuredW = widthPx
            drawerMeasuredH = heightPx
            if (sessionActive && isDrawerOpen && drawerView != null) {
                runOnMain { updateDrawerPositionOnMain() }
            }
        }
    }

    fun onComposingMeasured(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        if (widthPx != composingMeasuredW || heightPx != composingMeasuredH) {
            composingMeasuredW = widthPx
            composingMeasuredH = heightPx
            if (sessionActive && isComposing) {
                runOnMain { updateComposingPositionOnMain() }
            }
        }
    }

    fun dragPillBy(dxPx: Int, dyPx: Int) {
        if (dxPx == 0 && dyPx == 0) return
        runOnMain {
            if (!idleCompact) return@runOnMain
            val view = pillView ?: return@runOnMain
            val params = pillParams ?: return@runOnMain

            snapAnimator?.cancel()
            snapAnimator = null

            if (isDrawerOpen || drawerView != null) {
                isDrawerOpen = false
                removeDrawerWindowImmediate()
                onRequestCloseDrawer?.invoke()
            }

            val (screenW, screenH) = getScreenSizePx()
            val density = context.resources.displayMetrics.density
            val pw = if (pillMeasuredW > 0) pillMeasuredW else view.width.coerceAtLeast(1)
            val ph = if (pillMeasuredH > 0) pillMeasuredH else view.height.coerceAtLeast(1)
            val marginX = (8 * density).toInt()
            val topSafe = (34 * density).toInt()
            val bottomSafe = (14 * density).toInt()
            val maxX = maxOf(marginX, screenW - pw - marginX)
            val maxY = maxOf(topSafe, screenH - ph - bottomSafe)

            if (!isDraggingPill) {
                isDraggingPill = true
                dragPillX = params.x
                dragPillY = params.y
            }
            dragPillX = (dragPillX + dxPx).coerceIn(marginX, maxX)
            dragPillY = (dragPillY + dyPx).coerceIn(topSafe, maxY)

            params.x = dragPillX
            params.y = dragPillY
            safeUpdateLayout(view, params)
        }
    }

    fun onPillDragEnd() {
        runOnMain {
            if (!isDraggingPill || !idleCompact) {
                isDraggingPill = false
                return@runOnMain
            }
            isDraggingPill = false
            val view = pillView ?: return@runOnMain
            val params = pillParams ?: return@runOnMain

            val (screenW, screenH) = getScreenSizePx()
            val density = context.resources.displayMetrics.density
            val pw = if (pillMeasuredW > 0) pillMeasuredW else view.width.coerceAtLeast(1)
            val ph = if (pillMeasuredH > 0) pillMeasuredH else view.height.coerceAtLeast(1)

            val finalDockedRight = (dragPillX + pw / 2) >= screenW / 2
            val targetPos = CandidatePositionCalculator.computeEdgeDockedPillPosition(
                dockedRight = finalDockedRight,
                savedY = dragPillY,
                pillW = pw,
                pillH = ph,
                screenW = screenW,
                screenH = screenH,
                density = density
            )

            if (finalDockedRight != idleDockedRight) {
                idleDockedRight = finalDockedRight
                onIdleDockSideChanged?.invoke(finalDockedRight)
            }
            val edgeMargin = (8 * density).toInt()
            AppPrefs.setIdlePillPosition(edgeMargin, targetPos.y, finalDockedRight)

            snapAnimator?.cancel()
            val distDp = abs(targetPos.x - dragPillX) / density
            val snapDuration = (300L + (distDp * 0.22f).toLong()).coerceIn(320L, 420L)
            val alpha = 5.4
            val omega = 5.2
            val endNorm = 1.0 - exp(-alpha) * (cos(omega) + (alpha / omega) * sin(omega))
            val springInterpolator = TimeInterpolator { t ->
                if (t <= 0f) 0f
                else if (t >= 1f) 1f
                else {
                    val d = t.toDouble()
                    val raw = 1.0 - exp(-alpha * d) * (cos(omega * d) + (alpha / omega) * sin(omega * d))
                    (raw / endNorm).toFloat()
                }
            }
            snapAnimator = ValueAnimator.ofInt(dragPillX, targetPos.x).apply {
                duration = snapDuration
                interpolator = springInterpolator
                addUpdateListener { anim ->
                    val currentView = pillView ?: return@addUpdateListener
                    val currentParams = pillParams ?: return@addUpdateListener
                    currentParams.x = anim.animatedValue as Int
                    currentParams.y = targetPos.y
                    safeUpdateLayout(currentView, currentParams)
                }
                start()
            }
        }
    }

    fun dragComposingBy(dxPx: Int, dyPx: Int) {
        if (dxPx == 0 && dyPx == 0) return
        runOnMain {
            if (!isComposing) return@runOnMain
            tempComposingOffsetX += dxPx
            tempComposingOffsetY += dyPx
            updateComposingPositionOnMain()
        }
    }

    fun hide() {
        sessionActive = false
        runOnMain {
            isDraggingPill = false
            snapAnimator?.cancel()
            snapAnimator = null
            removeDrawerWindowImmediate()
            removeWindow(pillView, pillOwner)
            pillView = null
            pillOwner = null
            pillParams = null
            pillMeasuredW = 0
            pillMeasuredH = 0
            removeWindow(composingView, composingOwner)
            composingView = null
            composingOwner = null
            composingParams = null
            composingMeasuredW = 0
            composingMeasuredH = 0
        }
    }

    private fun syncWindowsOnMain() {
        if (!sessionActive || !Settings.canDrawOverlays(context)) {
            removeDrawerWindowImmediate()
            removeWindow(pillView, pillOwner); pillView = null; pillOwner = null; pillParams = null
            removeWindow(composingView, composingOwner); composingView = null; composingOwner = null; composingParams = null
            return
        }

        val pillSlot = pillContentSlot
        if (pillSlot != null) {
            if (pillView == null) {
                val pos = computeTargetPillPos()
                val (v, o, p) = addComposeWindow(pos.x, pos.y, pillSlot) ?: return
                pillView = v
                pillOwner = o
                pillParams = p
            } else if (!isDraggingPill && snapAnimator?.isRunning != true) {
                updatePillPositionOnMain()
            }
        }

        if (idleCompact && isDrawerOpen && !isDraggingPill) {
            cancelPendingDrawerClose()
            val drawerSlot = drawerContentSlot
            if (drawerSlot != null) {
                if (drawerView == null) {
                    val pos = computeTargetDrawerPos()
                    _drawerAnimVisible.value = false
                    val (v, o, p) = addComposeWindow(pos.x, pos.y, drawerSlot) ?: return
                    drawerView = v
                    drawerOwner = o
                    drawerParams = p
                    mainHandler.post {
                        if (sessionActive && isDrawerOpen && drawerView != null) {
                            _drawerAnimVisible.value = true
                        }
                    }
                } else {
                    updateDrawerPositionOnMain()
                    _drawerAnimVisible.value = true
                }
            }
        } else if (drawerView != null && drawerCloseRunnable == null) {
            _drawerAnimVisible.value = false
            val runnable = Runnable {
                drawerCloseRunnable = null
                removeDrawerWindowImmediate()
            }
            drawerCloseRunnable = runnable
            mainHandler.postDelayed(runnable, 130L)
        }

        if (isComposing) {
            val slot = composingContentSlot ?: return
            if (composingView == null) {
                val pos = computeTargetComposingPos()
                val (v, o, p) = addComposeWindow(pos.x, pos.y, slot) ?: return
                composingView = v
                composingOwner = o
                composingParams = p
            } else {
                updateComposingPositionOnMain()
            }
        } else {
            removeWindow(composingView, composingOwner)
            composingView = null
            composingOwner = null
            composingParams = null
        }
    }

    private fun cancelPendingDrawerClose() {
        drawerCloseRunnable?.let { mainHandler.removeCallbacks(it) }
        drawerCloseRunnable = null
    }

    private fun removeDrawerWindowImmediate() {
        cancelPendingDrawerClose()
        _drawerAnimVisible.value = false
        removeWindow(drawerView, drawerOwner)
        drawerView = null
        drawerOwner = null
        drawerParams = null
    }

    private fun updatePillPositionOnMain() {
        val view = pillView ?: return
        val params = pillParams ?: return
        val pos = computeTargetPillPos()
        if (params.x != pos.x || params.y != pos.y) {
            params.x = pos.x
            params.y = pos.y
            safeUpdateLayout(view, params)
        }
    }

    private fun updateDrawerPositionOnMain() {
        val view = drawerView ?: return
        val params = drawerParams ?: return
        val pos = computeTargetDrawerPos()
        if (params.x != pos.x || params.y != pos.y) {
            params.x = pos.x
            params.y = pos.y
            safeUpdateLayout(view, params)
        }
    }

    private fun updateComposingPositionOnMain() {
        val view = composingView ?: return
        val params = composingParams ?: return
        val pos = computeTargetComposingPos()
        if (params.x != pos.x || params.y != pos.y) {
            params.x = pos.x
            params.y = pos.y
            safeUpdateLayout(view, params)
        }
    }

    private fun computeTargetPillPos(): PointPx {
        val (screenW, screenH) = getScreenSizePx()
        val density = context.resources.displayMetrics.density
        val settings = AppPrefs.settings.value
        val pw = if (pillMeasuredW > 0) pillMeasuredW else ((if (idleCompact) 104 else 360) * density).toInt()
        val ph = if (pillMeasuredH > 0) pillMeasuredH else (62 * density).toInt()

        return if (idleCompact) {
            idleDockedRight = settings.idlePillDockedRight
            CandidatePositionCalculator.computeEdgeDockedPillPosition(
                dockedRight = settings.idlePillDockedRight,
                savedY = settings.idlePillPosY,
                pillW = pw,
                pillH = ph,
                screenW = screenW,
                screenH = screenH,
                density = density
            )
        } else {
            CandidatePositionCalculator.computeIdlePosition(
                compact = false,
                savedX = settings.idlePillPosX,
                savedY = settings.idlePillPosY,
                barW = pw,
                barH = ph,
                screenW = screenW,
                screenH = screenH,
                density = density
            )
        }
    }

    private fun computeTargetDrawerPos(): PointPx {
        val (screenW, screenH) = getScreenSizePx()
        val density = context.resources.displayMetrics.density
        val settings = AppPrefs.settings.value
        val pw = if (pillMeasuredW > 0) pillMeasuredW else (104 * density).toInt()
        val ph = if (pillMeasuredH > 0) pillMeasuredH else (62 * density).toInt()
        val defaultDrawerW = (IDLE_DRAWER_WIDTH_DP * density).toInt()
        val drawerW = maxOf(defaultDrawerW, drawerMeasuredW)
        val drawerH = if (drawerMeasuredH > 0) drawerMeasuredH else ph
        val pillPos = computeTargetPillPos()

        return CandidatePositionCalculator.computeDrawerPosition(
            dockedRight = settings.idlePillDockedRight,
            pillY = pillPos.y,
            pillW = pw,
            pillH = ph,
            drawerW = drawerW,
            drawerH = drawerH,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
    }

    private fun computeTargetComposingPos(): PointPx {
        val (screenW, screenH) = getScreenSizePx()
        val density = context.resources.displayMetrics.density
        val bw = if (composingMeasuredW > 0) composingMeasuredW else (440 * density).toInt()
        val bh = if (composingMeasuredH > 0) composingMeasuredH else (82 * density).toInt()

        return CandidatePositionCalculator.computeComposingPosition(
            mode = positionMode,
            cursor = lastCursor,
            barW = bw,
            barH = bh,
            screenW = screenW,
            screenH = screenH,
            density = density,
            tempOffsetX = tempComposingOffsetX,
            tempOffsetY = tempComposingOffsetY,
            minReservedWidthPx = (560 * density).toInt()
        )
    }

    private fun addComposeWindow(
        x: Int,
        y: Int,
        content: @Composable () -> Unit
    ): Triple<ComposeView, ComposeLifecycleOwner, WindowManager.LayoutParams>? {
        val owner = ComposeLifecycleOwner().apply { onCreate() }
        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            owner.attachToView(this)
            setContent {
                PadKeyExtTheme {
                    content()
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x
            this.y = y
        }

        return try {
            windowManager.addView(composeView, params)
            owner.onResume()
            Triple(composeView, owner, params)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add floating IME window", e)
            owner.onDestroy()
            null
        }
    }

    private fun removeWindow(view: ComposeView?, owner: ComposeLifecycleOwner?) {
        if (view == null) return
        try {
            view.disposeComposition()
            windowManager.removeViewImmediate(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Floating IME window already removed", e)
        } finally {
            owner?.onDestroy()
        }
    }

    private fun safeUpdateLayout(view: ComposeView, params: WindowManager.LayoutParams) {
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun getScreenSizePx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "PadKeyImeFloatBar"
        const val IDLE_DRAWER_WIDTH_DP = 408
    }
}
