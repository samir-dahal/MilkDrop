package com.milkdrop.visualizer.ui

/** Separate entry point opened by the system's wallpaper and screensaver pickers. */
class AmbientSettingsActivity : MainActivity() {
    override val launchedFromAmbientPicker = true
}
