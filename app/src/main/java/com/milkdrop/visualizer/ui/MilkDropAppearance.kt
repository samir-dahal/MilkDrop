package com.milkdrop.visualizer.ui

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.widget.AppCompatSpinner
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.milkdrop.visualizer.R
import kotlin.math.roundToInt

internal enum class AppearanceMode { SYSTEM, LIGHT, DARK }

internal val Configuration.darkAppearance: Boolean
    get() = (uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO

internal data class MaterialYouColors(val panelDark: Int, val accentDark: Int, val panelLight: Int, val accentLight: Int)

internal data class Appearance(
    val palette: Int = 0,
    val customAccent: Int = accents[0],
    val highContrast: Boolean = false,
    val customPanel: Int = panels[0],
    val customTransparency: Int = DEFAULT_TRANSPARENCY,
    val mode: AppearanceMode = AppearanceMode.SYSTEM,
    val systemDark: Boolean = true,
    val materialYou: MaterialYouColors? = null,
) {
    private val isLight = mode == AppearanceMode.LIGHT || (mode == AppearanceMode.SYSTEM && !systemDark)
    private val colors = if (isLight) lightPalettes[palette] ?: palette else palette
    val panel = when (palette) {
        CUSTOM -> customPanel
        MATERIAL_YOU -> materialYou?.let { if (isLight) it.panelLight else it.panelDark } ?: panels[colors]
        else -> panels[colors]
    }
    val accent = when (palette) {
        CUSTOM -> customAccent
        MATERIAL_YOU -> materialYou?.let { if (isLight) it.accentLight else it.accentDark } ?: accents[colors]
        else -> accents[colors]
    }

    fun withSystemColors(context: Context, configuration: Configuration = context.resources.configuration) = copy(
        systemDark = configuration.darkAppearance,
        materialYou = MaterialYouColors(
            ContextCompat.getColor(context, R.color.material_you_panel_dark),
            ContextCompat.getColor(context, R.color.material_you_accent_dark),
            ContextCompat.getColor(context, R.color.material_you_panel_light),
            ContextCompat.getColor(context, R.color.material_you_accent_light),
        ),
    )

    private val onAccent = readableText(accent)
    val primary = readableText(panel)
    val overlayColor: Int = if (highContrast) panel else {
        val transparency = if (palette == CUSTOM) customTransparency else DEFAULT_TRANSPARENCY
        val opacity = ((100 - transparency) * 2.55f).roundToInt()
        val toward = readableText(primary)
        fun worstContrast(candidate: Int): Double =
            contrast(primary, ColorUtils.compositeColors(ColorUtils.setAlphaComponent(candidate, opacity), primary))
        // At high transparency even pure black or white cannot hold contrast over every preset.
        // Keep the requested tint and alpha there, and back the controls separately.
        val fill = if (worstContrast(toward) >= 4.5) adjustForContrast(panel, toward, ::worstContrast) else panel
        ColorUtils.setAlphaComponent(fill, opacity)
    }
    private val needsBackdrop =
        contrast(primary, ColorUtils.compositeColors(overlayColor, primary)) < 4.5
    private val controlSurface = if (needsBackdrop) panel else overlayColor
    private val darkestOverlay = ColorUtils.compositeColors(controlSurface, Color.BLACK)
    private val lightestOverlay = ColorUtils.compositeColors(controlSurface, Color.WHITE)
    val secondary = readableOnPanels(ColorUtils.blendARGB(primary, panel, .18f))
    val focus = if (highContrast) primary else readableOnPanels(accent)

    private fun contrast(foreground: Int, background: Int) = ColorUtils.calculateContrast(foreground, background)

    private fun readableOnPanels(color: Int) = adjustForContrast(color, primary) { candidate ->
        minOf(contrast(candidate, panel), contrast(candidate, darkestOverlay), contrast(candidate, lightestOverlay))
    }

    private fun adjustForContrast(color: Int, toward: Int, ratio: (Int) -> Double): Int {
        if (ratio(color) >= 4.5) return color
        var low = 0
        var high = 256
        while (high - low > 1) {
            val middle = (low + high) / 2
            val blended = ColorUtils.blendARGB(color, toward, middle / 256f)
            if (ratio(blended) >= 4.5) high = middle else low = middle
        }
        return ColorUtils.blendARGB(color, toward, high / 256f)
    }

    private fun readableText(background: Int): Int =
        if (ColorUtils.calculateContrast(Color.BLACK, background) >=
            ColorUtils.calculateContrast(Color.WHITE, background)) Color.BLACK else Color.WHITE

    fun activated() = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_activated), intArrayOf()),
        intArrayOf(secondary, focus, primary),
    )

    fun switchColors() = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(0xff9aa3ac.toInt(), focus, secondary),
    )

    fun styleSwitch(view: SwitchCompat) {
        view.thumbTintList = switchColors()
        view.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(ColorUtils.blendARGB(panel, focus, .48f), 0xff53616b.toInt()),
        )
    }

    fun surface(context: Context, radius: Int = 16) =
        shape(context, panel, radius, if (highContrast) secondary else 0xff42515c.toInt(), 1)

    fun sheet(context: Context, radius: Int = 20) =
        shape(context, overlayColor, radius, ColorUtils.blendARGB(panel, focus, .42f), 1)

    fun readableSheet(context: Context, radius: Int = 20) =
        if (needsBackdrop) surface(context, radius) else sheet(context, radius)

    fun readabilityBackdrop(context: Context) =
        if (needsBackdrop) shape(context, panel, 8) else null

    fun cornerPanel(context: Context) = sheet(context, 16).apply {
        val curve = context.dp(42).toFloat()
        val edge = context.dp(16).toFloat()
        cornerRadii = floatArrayOf(curve, curve, edge, edge, edge, edge, edge, edge)
    }

    fun section(context: Context) =
        shape(context, if (needsBackdrop) panel else ColorUtils.setAlphaComponent(overlayColor, 42), 14, ColorUtils.blendARGB(panel, focus, .28f), 1)

    fun outline(context: Context) = shape(context, Color.TRANSPARENT, 8, focus, if (highContrast) 3 else 2)

    fun control(context: Context, checkable: Boolean = false, filled: Boolean = false) = StateListDrawable().apply {
        if (checkable) {
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_checked),
                shape(context, accent, 8, onAccent, 3))
        }
        addState(intArrayOf(android.R.attr.state_focused), shape(context, panel, 8, focus, if (highContrast) 3 else 2))
        if (checkable) addState(intArrayOf(android.R.attr.state_checked), shape(context, accent, 8))
        addState(intArrayOf(android.R.attr.state_pressed),
            shape(context, ColorUtils.blendARGB(panel, focus, .22f), 8))
        addState(intArrayOf(android.R.attr.state_activated), shape(context, panel, 8, focus, 1))
        addState(intArrayOf(), shape(context, if (filled || needsBackdrop) controlSurface else Color.TRANSPARENT, 8))
    }

    private fun primaryButton(context: Context) = StateListDrawable().apply {
        val shaded = ColorUtils.blendARGB(accent, onAccent, .20f)
        val pressed = shaded.takeIf { ColorUtils.calculateContrast(onAccent, it) >= 4.5 }
            ?: ColorUtils.blendARGB(accent, readableText(onAccent), .24f)
        addState(intArrayOf(android.R.attr.state_pressed), shape(context, pressed, 8, onAccent, 2))
        addState(intArrayOf(android.R.attr.state_hovered), shape(context, pressed, 8, onAccent, 2))
        addState(intArrayOf(android.R.attr.state_focused), shape(context, accent, 8, onAccent, 3))
        addState(intArrayOf(), shape(context, accent, 8))
    }

    fun stylePrimary(view: TextView) {
        view.background = primaryButton(view.context)
        view.setTextColor(onAccent)
    }

    private fun shape(context: Context, fill: Int, radius: Int, stroke: Int = 0, width: Int = 0) =
        GradientDrawable().apply {
            cornerRadius = context.dp(radius).toFloat()
            setColor(fill)
            if (width > 0) setStroke(context.dp(width), stroke)
        }

    companion object {
        const val CUSTOM = 4
        const val MATERIAL_YOU = 17
        const val DEFAULT_TRANSPARENCY = 16
        const val MAX_TRANSPARENCY = 80
        // Keep the original preference IDs. Light variants share their dark variant's picker entry.
        val paletteOrder = listOf(0, 1, 2, 3, 5, 6, 11, 9, MATERIAL_YOU, CUSTOM)
        private val lightPalettes = mapOf(
            0 to 13, 1 to 14, 2 to 15, 3 to 16, 5 to 7, 6 to 8, 11 to 12, 9 to 10, MATERIAL_YOU to 18,
        )

        fun basePalette(id: Int) = lightPalettes.entries.firstOrNull { it.value == id }?.key
            ?: id.takeIf { it in paletteOrder } ?: 0

        fun legacyMode(id: Int) = when (id) {
            7, 8, 10, 12 -> AppearanceMode.LIGHT
            5, 6, 9, 11 -> AppearanceMode.DARK
            else -> AppearanceMode.SYSTEM
        }
        private val panels = intArrayOf(0xff1b222b.toInt(), 0xff172332.toInt(), 0xff28221e.toInt(),
            0xff271d30.toInt(), 0xff1b222b.toInt(), 0xff1c132d.toInt(), 0xff251b2b.toInt(),
            // Sirius keeps the render's golden-yellow and scarf-blue hues in both variants.
            0xffeae4f6.toInt(), 0xffe5dce9.toInt(), 0xff43330f.toInt(), 0xffffe7a0.toInt(),
            0xff19161d.toInt(), 0xffffe6f1.toInt(),
            0xffe6f6ef.toInt(), 0xffeaf3ff.toInt(), 0xfffff1dc.toInt(), 0xfff3eaff.toInt(),
            0xff1d1b20.toInt(), 0xfffffbfe.toInt())
        val accents = intArrayOf(0xff80e0c1.toInt(), 0xff8ac8ff.toInt(), 0xffffce82.toInt(), 0xffd9b4ff.toInt(),
            0xff80e0c1.toInt(), 0xffb991ff.toInt(), 0xffcf9adb.toInt(), 0xff5a25a7.toInt(), 0xff734287.toInt(),
            0xff9ed6f7.toInt(), 0xff245b85.toInt(), 0xffff69aa.toInt(), 0xffa7185b.toInt(),
            0xff236650.toInt(), 0xff205e96.toInt(), 0xff805000.toInt(), 0xff69428d.toInt(),
            0xffd0bcff.toInt(), 0xff6750a4.toInt())
    }
}

internal class AppearancePreferences(private val context: Context) {
    private val prefs = context.getSharedPreferences("milkdrop_appearance", Context.MODE_PRIVATE)

    fun read(): Appearance {
        val storedPalette = prefs.getInt("palette", 0)
        val mode = prefs.getString("mode", null)
        return Appearance(
            palette = Appearance.basePalette(storedPalette),
            customAccent = prefs.getInt("accent", Appearance.accents[0]) or 0xff000000.toInt(),
            highContrast = prefs.getBoolean("high_contrast", false),
            customPanel = prefs.getInt("background", 0xff1b222b.toInt()) or 0xff000000.toInt(),
            customTransparency = prefs.getInt("transparency", Appearance.DEFAULT_TRANSPARENCY)
                .coerceIn(0, Appearance.MAX_TRANSPARENCY),
            mode = AppearanceMode.entries.firstOrNull { it.name == mode } ?: Appearance.legacyMode(storedPalette),
        ).withSystemColors(context)
    }

    fun save(value: Appearance) {
        prefs.edit().putInt("palette", value.palette).putInt("accent", value.customAccent)
            .putInt("background", value.customPanel).putInt("transparency", value.customTransparency)
            .putBoolean("high_contrast", value.highContrast).putString("mode", value.mode.name).apply()
    }
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun showAppearancePicker(
    context: Context,
    saved: Appearance,
    uiFont: UiFont,
    onSave: (Appearance) -> Unit,
) {
    val card = MilkDropCard(context, saved.copy(customTransparency = 0), context.getText(R.string.appearance_title))
    var style = saved.copy(customTransparency = 0)
    var systemAppearance = saved

    fun styleRow(label: TextView, paletteId: Int?) = label.apply {
        val swatch = paletteId?.let {
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(style.copy(palette = it).accent)
                setStroke(context.dp(1), style.secondary)
                setBounds(0, 0, context.dp(16), context.dp(16))
            }
        }
        setCompoundDrawablesRelative(swatch, null, null, null)
        compoundDrawablePadding = context.dp(10)
        setTextColor(style.primary)
        setPaddingRelative(context.dp(12), 0, context.dp(12), 0)
        minHeight = context.dp(48)
        gravity = Gravity.CENTER_VERTICAL
        uiFont.apply(this)
    }

    fun picker(label: Int, choices: Int, selected: Int, paletteIds: List<Int>? = null): Pair<TextView, AppCompatSpinner> {
        val heading = TextView(context).apply {
            setText(label)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        card.content.addView(heading)
        val spinner = AppCompatSpinner(context, Spinner.MODE_DROPDOWN).apply {
            minimumHeight = context.dp(48)
            contentDescription = context.getString(label)
            adapter = object : ArrayAdapter<String>(
                context, android.R.layout.simple_spinner_item, context.resources.getStringArray(choices),
            ) {
                override fun getView(position: Int, view: View?, parent: ViewGroup): View =
                    styleRow(super.getView(position, view, parent) as TextView, paletteIds?.get(position))

                override fun getDropDownView(position: Int, view: View?, parent: ViewGroup): View =
                    styleRow(super.getDropDownView(position, view, parent) as TextView, paletteIds?.get(position))
            }
            setSelection(selected)
            card.content.addView(this)
        }
        return heading to spinner
    }

    val (paletteLabel, palette) = picker(R.string.appearance_palette, R.array.appearance_palettes,
        Appearance.paletteOrder.indexOf(saved.palette), Appearance.paletteOrder)
    val (modeLabel, mode) = picker(R.string.appearance_mode, R.array.appearance_modes, saved.mode.ordinal)
    val contrast = SwitchCompat(context).apply {
        setText(R.string.appearance_high_contrast)
        minimumHeight = context.dp(48)
        isChecked = saved.highContrast
    }
    card.content.addView(contrast)

    val previewLabel = TextView(context).apply { setText(R.string.appearance_preview) }
    val preview = View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    val custom = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    card.content.addView(custom)
    val accentPicker = ColorPicker(context, R.string.appearance_accent, saved.customAccent)
    val backgroundPicker = ColorPicker(context, R.string.appearance_background, saved.customPanel)
    custom.addView(accentPicker)
    custom.addView(backgroundPicker)
    val transparencyLabel = TextView(context)
    val transparency = SeekBar(context).apply {
        max = Appearance.MAX_TRANSPARENCY
        progress = saved.customTransparency
        minimumHeight = context.dp(48)
    }
    custom.addView(transparencyLabel)
    custom.addView(transparency)
    custom.addView(previewLabel)
    custom.addView(LinearLayout(context).apply {
        setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xff393939.toInt(), 0xffc7c7c7.toInt())).apply {
            cornerRadius = context.dp(12).toFloat()
        }
        addView(preview, LinearLayout.LayoutParams(-1, context.dp(36)))
    })

    fun selectedPalette() = Appearance.paletteOrder[palette.selectedItemPosition.coerceAtLeast(0)]
    fun selection() = systemAppearance.copy(
        palette = selectedPalette(),
        customAccent = accentPicker.color,
        highContrast = contrast.isChecked,
        customPanel = backgroundPicker.color,
        customTransparency = transparency.progress,
        mode = AppearanceMode.entries[mode.selectedItemPosition.coerceAtLeast(0)],
    )
    val apply = card.action(context.getText(R.string.appearance_apply), primary = true) {
        onSave(selection())
        card.dismiss()
    }
    val reset = card.action(context.getText(R.string.appearance_restore), primary = false)
    val cancel = card.action(context.getText(android.R.string.cancel), primary = false) { card.dismiss() }

    fun refresh() {
        val selected = selection()
        style = selected.copy(customTransparency = 0)
        card.updateStyle(style)
        val isCustom = style.palette == Appearance.CUSTOM
        custom.visibility = if (isCustom) View.VISIBLE else View.GONE
        apply.isEnabled = !isCustom || (accentPicker.valid && backgroundPicker.valid)
        apply.alpha = if (apply.isEnabled) 1f else .55f
        style.stylePrimary(apply)
        listOf(cancel, reset).forEach {
            it.setTextColor(style.focus)
            it.background = style.control(context)
        }
        paletteLabel.setTextColor(style.secondary)
        modeLabel.setTextColor(style.secondary)
        for (picker in listOf(palette, mode)) {
            picker.setPopupBackgroundDrawable(style.surface(context))
            picker.backgroundTintList = ColorStateList.valueOf(style.focus)
            (picker.selectedView as? TextView)?.let {
                styleRow(it, if (picker == palette) selectedPalette() else null)
            }
        }
        previewLabel.setTextColor(style.primary)
        preview.background = selected.sheet(context, 10)
        contrast.setTextColor(style.primary)
        style.styleSwitch(contrast)
        accentPicker.applyAppearance(style)
        backgroundPicker.applyAppearance(style)
        transparencyLabel.text = context.getString(R.string.appearance_transparency, transparency.progress)
        transparencyLabel.setTextColor(style.primary)
        transparency.contentDescription = transparencyLabel.text
        transparency.isEnabled = !style.highContrast
        transparency.progressTintList = ColorStateList.valueOf(style.focus)
        transparency.thumbTintList = style.switchColors()
    }
    val pickerListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }
    palette.onItemSelectedListener = pickerListener
    mode.onItemSelectedListener = pickerListener
    transparency.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onStartTrackingTouch(bar: SeekBar?) = Unit
        override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) = refresh()
    })
    accentPicker.onChange = ::refresh
    backgroundPicker.onChange = ::refresh
    contrast.setOnCheckedChangeListener { _, _ -> refresh() }
    reset.setOnClickListener {
        val defaults = Appearance()
        palette.setSelection(0)
        accentPicker.setColor(defaults.customAccent)
        backgroundPicker.setColor(defaults.customPanel)
        transparency.progress = defaults.customTransparency
        contrast.isChecked = false
        refresh()
    }
    val appContext = context.applicationContext
    val configuration = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            systemAppearance = systemAppearance.withSystemColors(context, newConfig)
            refresh()
        }

        override fun onLowMemory() = Unit
    }
    refresh()
    card.show()
    appContext.registerComponentCallbacks(configuration)
    card.setOnDismissListener { appContext.unregisterComponentCallbacks(configuration) }
}
