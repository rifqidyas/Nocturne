package dev.spooteer.identify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.hypot

/**
 * The window of the small icon, on top of other apps. It can be dragged anywhere and stays at the
 * nearer edge; dropped on the × that shows up at the bottom meanwhile, [onDropped] is called.
 */
class BubbleWindow(private val context: Context, private val onDropped: () -> Unit, private val content: @Composable (onRight: Boolean) -> Unit) : LifecycleOwner, SavedStateRegistryOwner {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private var onRight by mutableStateOf(true)
    private val place = params(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply { gravity = Gravity.TOP or Gravity.RIGHT; y = context.resources.displayMetrics.heightPixels / 3 }
    private val view = Frame()
    private var off: View? = null
    private var shown = false

    private fun params(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT,
    )

    /** False when Android doesn't let it. */
    fun show(): Boolean {
        if (shown) return true
        saved.performRestore(null)
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.addView(ComposeView(context).apply { setContent { content(onRight) } })
        shown = runCatching { windows.addView(view, place) }.isSuccess
        lifecycleRegistry.currentState = if (shown) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
        return shown
    }

    fun close() {
        hideOff()
        if (shown) { shown = false; runCatching { windows.removeView(view) } }
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }

    // ---- Dragging ----------------------------------------------------------------------------

    private inner class Frame : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false }
                MotionEvent.ACTION_MOVE -> if (!dragging && hypot(e.rawX - downX, e.rawY - downY) > slop) begin()
            }
            return dragging
        }

        private fun begin() {
            dragging = true
            // From here on counted from the top left corner of the screen.
            val screen = windows.screen()
            startX = if (onRight) screen.first - width - place.x else place.x
            startY = place.y
            place.gravity = Gravity.TOP or Gravity.LEFT
            place.x = startX
            showOff()
        }

        @SuppressLint("ClickableViewAccessibility") // tapping is the icon's own; this only moves it
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(e.rawX - downX, e.rawY - downY) > slop) begin()
                    if (!dragging) return true
                    place.x = startX + (e.rawX - downX).toInt()
                    place.y = startY + (e.rawY - downY).toInt()
                    update()
                    off?.alpha = if (overOff(e)) 1f else 0.75f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    val drop = e.actionMasked == MotionEvent.ACTION_UP && overOff(e)
                    hideOff()
                    if (drop) { onDropped(); return true }
                    val screen = windows.screen()
                    onRight = place.x + width / 2 > screen.first / 2
                    place.gravity = Gravity.TOP or if (onRight) Gravity.RIGHT else Gravity.LEFT
                    place.x = 0
                    place.y = place.y.coerceIn(0, (screen.second - height).coerceAtLeast(0))
                    update()
                }
            }
            return true
        }
    }

    private fun update() { if (shown) runCatching { windows.updateViewLayout(view, place) } }

    private fun overOff(e: MotionEvent): Boolean {
        val (w, h) = windows.screen()
        return hypot(e.rawX - w / 2f, e.rawY - (h - dp(90))) < dp(72)
    }

    private fun showOff() {
        if (off != null) return
        val x = TextView(context).apply {
            text = "×"; textSize = 30f; gravity = Gravity.CENTER; includeFontPadding = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xE6202733.toInt()); setStroke(dp(1), 0x66FFFFFF) }
            alpha = 0.75f
        }
        val p = params(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            .apply { width = dp(64); height = dp(64); gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(58) }
        if (runCatching { windows.addView(x, p) }.isSuccess) off = x
    }

    private fun hideOff() { off?.let { runCatching { windows.removeView(it) } }; off = null }

    /** Width and height of the screen in its current direction. */
    private fun WindowManager.screen(): Pair<Int, Int> =
        if (android.os.Build.VERSION.SDK_INT >= 30) maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else android.graphics.Point().let { @Suppress("DEPRECATION") defaultDisplay.getRealSize(it); it.x to it.y }
}
