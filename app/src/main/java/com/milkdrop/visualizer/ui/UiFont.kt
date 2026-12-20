package com.milkdrop.visualizer.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.WeakHashMap

/** Stores a private copy of the selected font and preserves each view's system text style. */
internal class UiFont(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("milkdrop_appearance", Context.MODE_PRIVATE)
    private val installed = File(app.filesDir, "ui-font")
    private val originals = WeakHashMap<TextView, Typeface?>()
    private var custom = runCatching { Typeface.createFromFile(installed) }.getOrNull()
    val name: String? get() = custom?.let { prefs.getString("font_name", null)
        ?: app.getString(com.milkdrop.visualizer.R.string.appearance_font_custom) }

    class Import(val file: File, val typeface: Typeface, val name: String)

    /** Runs off the UI thread. The active font is replaced only after validation. */
    fun read(uri: Uri): Import {
        val resolver = app.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val file = File.createTempFile("ui-font-", ".tmp", app.filesDir)
        try {
            val stream = resolver.openInputStream(uri) ?: throw IOException("Font could not be opened")
            stream.buffered().use { input ->
                val signature = java.io.DataInputStream(input).readInt()
                if (signature != 0x00010000 && signature != 0x4f54544f && signature != 0x74727565) {
                    throw IOException("Expected a TrueType or OpenType font")
                }
                java.io.DataOutputStream(file.outputStream().buffered()).use { output ->
                    output.writeInt(signature)
                    val buffer = ByteArray(8192)
                    var size = 4
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > 32 * 1024 * 1024) throw IOException("Font exceeds 32 MiB")
                        output.write(buffer, 0, count)
                    }
                }
            }
            return Import(file, Typeface.createFromFile(file), name?.takeIf(String::isNotBlank)
                ?: app.getString(com.milkdrop.visualizer.R.string.appearance_font_custom))
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun install(font: Import) {
        Os.rename(font.file.path, installed.path)
        custom = font.typeface
        prefs.edit().putString("font_name", font.name).apply()
    }

    fun reset() {
        if (installed.exists() && !installed.delete()) throw IOException("Font could not be removed")
        custom = null
        prefs.edit().remove("font_name").apply()
    }

    fun apply(view: View) {
        if (view is TextView) {
            val font = custom
            if (font != null) {
                if (!originals.containsKey(view)) originals[view] = view.typeface
                view.setTypeface(font, originals[view]?.style ?: Typeface.NORMAL)
            } else if (originals.containsKey(view)) {
                view.typeface = originals.remove(view)
            }
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) apply(view.getChildAt(index))
    }
}

