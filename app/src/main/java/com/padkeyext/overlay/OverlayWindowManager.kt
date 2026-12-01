package com.padkeyext.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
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
import com.padkeyext.ui.theme.PadKeyExtTheme

/**
 * Hosts a non-focusable, freely draggable and resizable floating Compose overlay.
 * Supports both AccessibilityService (TYPE_ACCESSIBILITY_OVERLAY -> TYPE_APPLICATION_OVERLAY)
 * and PadKeyImeService (TYPE_APPLICATION_OVERLAY).
 */
class OverlayWindowManager(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val preferAccessibilityOverlay = context is AccessibilityService

    private var overlayView: ComposeView? = null
    private var lifecycleOwner: ComposeLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    val isShowing: Boolean
        get() = overlayView != null

    fun show(content: @Composable () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return showOnMain(content)
        }
        mainHandler.post { showOnMain(content) }
        return true
    }

    private fun showOnMain(content: @Composable () -> Unit): Boolean {
        if (overlayView != null) return true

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

        val addedParams: WindowManager.LayoutParams? = if (preferAccessibilityOverlay) {
            tryAddView(composeView, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                ?: if (Settings.canDrawOverlays(context)) {
                    Log.w(TAG, "Falling back to TYPE_APPLICATION_OVERLAY")
                    tryAddView(composeView, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                } else {
                    null
                }
        } else {
            if (Settings.canDrawOverlays(context)) {
                tryAddView(composeView, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            } else {
                null
            }
        }

        if (addedParams != null) {
            owner.onResume()
            overlayView = composeView
            lifecycleOwner = owner
            layoutParams = addedParams
            return true
        }

        owner.onDestroy()
        return false
    }

    private fun tryAddView(view: ComposeView, windowType: Int): WindowManager.LayoutParams? {
        val params = buildParams(windowType)
        return try {
            windowManager.addView(view, params)
            params
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add overlay with windowType=$windowType", e)
            null
        }
    }

    private fun buildParams(windowType: Int): WindowManager.LayoutParams {
        val dm = context.resources.displayMetrics
        val density = dm.density
        val settings = AppPrefs.settings.value
        val estWidthPx = (settings.overlayWidthDp * density).toInt()
        val estHeightPx = (settings.overlayHeightDp * density).toInt()

        val defaultX = ((dm.widthPixels - estWidthPx) / 2).coerceAtLeast(0)
        val defaultY = ((dm.heightPixels - estHeightPx) / 3).coerceAtLeast(24)

        val savedX = if (settings.overlayPosX != Int.MIN_VALUE) settings.overlayPosX else defaultX
        val savedY = if (settings.overlayPosY != Int.MIN_VALUE) settings.overlayPosY else defaultY

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceIn(0, (dm.widthPixels - 200).coerceAtLeast(0))
            y = savedY.coerceIn(0, (dm.heightPixels - 140).coerceAtLeast(0))
        }
    }

    fun moveBy(dxPx: Int, dyPx: Int) {
        runOnMain {
            val view = overlayView ?: return@runOnMain
            val params = layoutParams ?: return@runOnMain
            val dm = context.resources.displayMetrics
            val maxW = (dm.widthPixels - view.width.coerceAtLeast(240)).coerceAtLeast(0)
            val maxH = (dm.heightPixels - view.height.coerceAtLeast(140)).coerceAtLeast(0)
            params.x = (params.x + dxPx).coerceIn(0, maxW)
            params.y = (params.y + dyPx).coerceIn(0, maxH)
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    fun saveCurrentPosition() {
        val params = layoutParams ?: return
        AppPrefs.setOverlayPosition(params.x, params.y)
    }

    fun resetPosition() {
        AppPrefs.resetOverlayBounds()
        runOnMain {
            val view = overlayView ?: return@runOnMain
            val params = layoutParams ?: return@runOnMain
            val dm = context.resources.displayMetrics
            val density = dm.density
            val estW = (AppPrefs.DEFAULT_OVERLAY_WIDTH_DP * density).toInt()
            val estH = (AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP * density).toInt()
            params.x = ((dm.widthPixels - estW) / 2).coerceAtLeast(0)
            params.y = ((dm.heightPixels - estH) / 3).coerceAtLeast(24)
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    fun hide() {
        runOnMain {
            val view = overlayView ?: return@runOnMain
            val owner = lifecycleOwner
            overlayView = null
            lifecycleOwner = null
            layoutParams = null

            try {
                view.disposeComposition()
                windowManager.removeViewImmediate(view)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Overlay view already removed", e)
            } finally {
                owner?.onDestroy()
            }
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
        private const val TAG = "PadKeyExtOverlay"
    }
}
