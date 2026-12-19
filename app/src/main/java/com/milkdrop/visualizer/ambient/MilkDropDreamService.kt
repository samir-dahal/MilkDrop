package com.milkdrop.visualizer.ambient

import android.service.dreams.DreamService
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import com.milkdrop.visualizer.R
import com.milkdrop.visualizer.presets.PresetPaths
import com.milkdrop.visualizer.render.GraphicsSupport
import com.milkdrop.visualizer.render.MilkDropSurfaceView
import com.milkdrop.visualizer.ui.AppearancePreferences
import com.milkdrop.visualizer.ui.dp

class MilkDropDreamService : DreamService() {
    private var surface: MilkDropSurfaceView? = null
    private var visualization: AmbientVisualization? = null
    private var touchingVisual = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setInteractive(true)
        setFullscreen(true)
        val root = FrameLayout(this)
        if (GraphicsSupport.check(this).supported) {
            val view = MilkDropSurfaceView(this, PresetPaths.texturesDir, PresetPaths.transitionsDir)
            surface = view
            visualization = AmbientVisualization(this, view.milkDropRenderer,
                displayFps = { view.display?.refreshRate?.toInt() ?: 60 },
                applyDisplay = { fps, scale ->
                    if (view.targetFps != fps) view.targetFps = fps
                    view.setResolutionScale(scale)
                },
            )
            root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val margin = (12 * resources.displayMetrics.density).toInt()
        val exit = Button(this).apply {
            setText(R.string.dream_exit)
            isAllCaps = false
            minimumHeight = dp(48)
            setPadding(dp(16), 0, dp(16), 0)
            AppearancePreferences(this@MilkDropDreamService).read().stylePrimary(this)
            setOnClickListener { finish() }
        }
        root.addView(exit, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(margin, margin, margin, margin)
        })
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            exit.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = margin + bars.bottom
                marginEnd = margin + if (exit.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) bars.left else bars.right
            }
            insets
        }
        setContentView(root)
        exit.requestFocus()
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        visualization?.start()
        surface?.onResume()
    }

    override fun onDreamingStopped() {
        touchingVisual = false
        visualization?.stop()
        surface?.onPause()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        visualization?.close()
        visualization = null
        surface = null
        super.onDetachedFromWindow()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touchingVisual = !handled
        if (touchingVisual) surface?.let { visualization?.onTouch(event, it.width, it.height) }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            touchingVisual = false
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) finish()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
