package com.milkdrop.visualizer.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import com.milkdrop.visualizer.audio.NowPlaying
import kotlin.math.ceil

/** Rasterizes at a bounded size so the artwork and type can be composited into preset feedback. */
internal object TrackOverlay {
    fun create(track: NowPlaying): Bitmap {
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = 42f
            color = Color.WHITE
        }
        val artist = TextPaint(title).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = 32f
            color = 0xffcbd9dc.toInt()
        }
        val titleText = track.title?.let { TextUtils.ellipsize(it, title, MAX_TEXT_WIDTH, TextUtils.TruncateAt.END).toString() }
        val artistText = track.artist?.let { TextUtils.ellipsize(it, artist, MAX_TEXT_WIDTH, TextUtils.TruncateAt.END).toString() }
        val artwork = track.artwork?.takeUnless { it.isRecycled }
        val softwareArt = if (Build.VERSION.SDK_INT >= 26 && artwork?.config == Bitmap.Config.HARDWARE) {
            artwork.copy(Bitmap.Config.ARGB_8888, false)
        } else artwork
        val width = ceil(maxOf(
            titleText?.let(title::measureText) ?: 0f,
            artistText?.let(artist::measureText) ?: 0f,
            if (softwareArt != null) ART_SIZE else MIN_TEXT_WIDTH,
        ) + 2 * PADDING).toInt()
        val height = (2 * PADDING + (if (softwareArt == null) 0f else ART_SIZE + 22f) +
            (if (titleText == null) 0f else 52f) + (if (artistText == null) 0f else 42f)).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val plate = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        plate.color = 0xe5162125.toInt()
        canvas.drawRoundRect(2f, 2f, width - 2f, height - 2f, 12f, 12f, plate)
        plate.color = 0xff71d3c3.toInt()
        canvas.drawRect(2f, 16f, 6f, height - 16f, plate)
        var top = PADDING
        softwareArt?.let {
            val fit = ART_SIZE / maxOf(it.width, it.height)
            val artWidth = it.width * fit
            val artHeight = it.height * fit
            val left = (width - artWidth) / 2f
            val imageTop = top + (ART_SIZE - artHeight) / 2f
            canvas.drawBitmap(it, null, RectF(left, imageTop, left + artWidth, imageTop + artHeight), plate)
            top += ART_SIZE + 22f
            if (it !== artwork) it.recycle()
        }
        titleText?.let {
            canvas.drawText(it, (width - title.measureText(it)) / 2f, top - title.ascent(), title)
            top += 52f
        }
        artistText?.let {
            canvas.drawText(it, (width - artist.measureText(it)) / 2f, top - artist.ascent(), artist)
        }
        return bitmap
    }

    private const val PADDING = 26f
    private const val ART_SIZE = 284f
    private const val MIN_TEXT_WIDTH = 112f
    private const val MAX_TEXT_WIDTH = 640f
}
