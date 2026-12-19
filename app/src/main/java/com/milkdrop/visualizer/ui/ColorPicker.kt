package com.milkdrop.visualizer.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import com.milkdrop.visualizer.R
import kotlin.math.roundToInt

/** HSV controls are operable by touch, keyboard and accessibility actions. */
internal class ColorPicker(context: Context, label: Int, initial: Int) : LinearLayout(context) {
    var color: Int = initial
        private set
    var valid = true
        private set
    var onChange: () -> Unit = {}
    private var updating = false
    private val swatch = View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val heading = TextView(context).apply {
        setText(label)
        textSize = 17f
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val sliderLabels = mutableListOf<TextView>()
    private var appearance = Appearance()
    private val hex = EditText(context)
    private val hsv = FloatArray(3)
    private val sliders: List<SeekBar>

    init {
        orientation = VERTICAL
        setPadding(0, context.dp(14), 0, context.dp(8))
        addView(heading)
        val row = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        addView(row)
        row.addView(swatch, LayoutParams(context.dp(36), context.dp(36)).apply { marginEnd = context.dp(12) })
        hex.apply {
            contentDescription = context.getString(R.string.appearance_hex_for, context.getString(label))
            hint = context.getString(R.string.appearance_hex)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(7))
            setSingleLine()
            minimumHeight = context.dp(48)
        }
        row.addView(hex, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        sliders = listOf(R.string.color_hue, R.string.color_saturation, R.string.color_brightness).mapIndexed { index, name ->
            addView(TextView(context).apply { setText(name); sliderLabels.add(this) })
            SeekBar(context).apply {
                max = if (index == 0) 359 else 100
                contentDescription = context.getString(R.string.appearance_hex_for, context.getString(label)) +
                    ", " + context.getString(name)
                minimumHeight = context.dp(48)
                addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }
        setColor(initial)
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                hsv[0] = sliders[0].progress.toFloat()
                hsv[1] = sliders[1].progress / 100f
                hsv[2] = sliders[2].progress / 100f
                color = Color.HSVToColor(hsv)
                valid = true
                updatePreview(writeHex = true)
                onChange()
            }
        }
        sliders.forEach { it.setOnSeekBarChangeListener(listener) }
        hex.doAfterTextChanged { text ->
            if (updating) return@doAfterTextChanged
            val digits = text.toString().removePrefix("#")
            val parsed = digits.takeIf { it.length == 6 && it.all { c -> c.digitToIntOrNull(16) != null } }
                ?.toIntOrNull(16)
            valid = parsed != null
            if (parsed != null) {
                color = parsed or 0xff000000.toInt()
                syncSliders()
                updatePreview(writeHex = false)
            }
            onChange()
        }
    }

    fun applyAppearance(style: Appearance) {
        appearance = style
        heading.setTextColor(style.primary)
        sliderLabels.forEach { it.setTextColor(style.secondary) }
        hex.background = style.sheet(context, 10)
        hex.setPaddingRelative(context.dp(10), 0, context.dp(10), 0)
        hex.setTextColor(style.primary)
        hex.setHintTextColor(style.secondary)
        sliders.forEach {
            it.progressTintList = ColorStateList.valueOf(style.focus)
            it.thumbTintList = ColorStateList.valueOf(style.focus)
        }
        updatePreview(writeHex = false)
    }

    fun setColor(value: Int) {
        color = value
        valid = true
        syncSliders()
        updatePreview(writeHex = true)
    }

    private fun syncSliders() {
        Color.colorToHSV(color, hsv)
        updating = true
        sliders[0].progress = hsv[0].roundToInt()
        sliders[1].progress = (hsv[1] * 100).roundToInt()
        sliders[2].progress = (hsv[2] * 100).roundToInt()
        updating = false
    }

    private fun updatePreview(writeHex: Boolean) {
        swatch.background = GradientDrawable().apply {
            cornerRadius = context.dp(8).toFloat()
            setColor(this@ColorPicker.color)
            setStroke(context.dp(1), appearance.secondary)
        }
        if (writeHex) {
            updating = true
            hex.setText("#%06X".format(color and 0xffffff))
            updating = false
        }
    }
}
