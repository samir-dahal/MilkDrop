package com.milkdrop.visualizer

import android.app.Application
import com.milkdrop.visualizer.render.AnimatedPresetTexture

class MilkDropApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AnimatedPresetTexture.initialize(this)
    }
}
