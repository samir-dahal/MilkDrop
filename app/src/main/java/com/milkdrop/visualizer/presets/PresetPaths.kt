package com.milkdrop.visualizer.presets

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Fixed, well-known external-storage locations for presets and the shared texture pack.
 * Not user-configurable via a folder picker — this is a personal, sideloaded app, so a
 * documented fixed path (see README) is simpler than building Storage Access Framework UI.
 */
object PresetPaths {
    const val CACHE_FILE = "preset_list_cache.txt"

    private val library: PresetLibrary
        get() = PresetLibrary(File(Environment.getExternalStorageDirectory(), "MilkDropApp"))

    val presetsDir: File
        get() = library.presetsDir

    val texturesDir: File
        get() = library.texturesDir

    val transitionsDir: File
        get() = library.transitionsDir

    val favouritesFile: File
        get() = library.favouritesFile

    val hiddenFile: File
        get() = library.hiddenFile

    fun ensureDirsExist() {
        library.ensureDirsExist()
    }

    fun hasAccess(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ->
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        else -> true
    }

    /**
     * Blocking recursive filesystem walk — call from a background thread, not the GL or UI thread.
     *
     * Deliberately avoids a per-file stat (`isFile`/`isDirectory`): shared storage goes through
     * FUSE, where each stat is a slow round trip, and asking for all ~15k presets took ~8 s on
     * the Galaxy F15. Names ending in `.milk` are taken as presets from the directory listing
     * alone; only other names are probed, by trying to list them as directories.
     */
    fun scanPresets(onFirstPreset: (String) -> Unit = {}): List<String> =
        library.scanPresets(onFirstPreset)
}
