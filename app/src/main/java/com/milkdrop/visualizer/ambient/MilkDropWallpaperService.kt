package com.milkdrop.visualizer.ambient

import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.WindowManager
import com.milkdrop.visualizer.presets.PresetPaths
import com.milkdrop.visualizer.render.MilkDropRenderer
import com.milkdrop.visualizer.render.RenderPerformanceHints

class MilkDropWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = MilkDropEngine()

    private inner class MilkDropEngine : Engine() {
        private val renderer = MilkDropRenderer(
            PresetPaths.texturesDir, PresetPaths.transitionsDir, RenderPerformanceHints(this@MilkDropWallpaperService),
        )
        private val output = WallpaperSurface(renderer)
        private val visualization = AmbientVisualization(this@MilkDropWallpaperService, renderer,
            displayFps = {
                @Suppress("DEPRECATION")
                (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.refreshRate.toInt()
            },
            applyDisplay = { fps, scale ->
                renderer.outputScale = scale
                output.setFrameRate(fps)
            },
        )
        private var width = 0
        private var height = 0

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) visualization.start() else visualization.stop()
            output.setVisible(visible)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            this.width = width
            this.height = height
            output.resize(holder.surface, width, height)
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            output.redraw()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            width = 0
            height = 0
            output.destroySurface()
            super.onSurfaceDestroyed(holder)
        }

        override fun onTouchEvent(event: MotionEvent) {
            visualization.onTouch(event, width, height)
        }

        override fun onDestroy() {
            visualization.close()
            output.close()
            super.onDestroy()
        }
    }
}
