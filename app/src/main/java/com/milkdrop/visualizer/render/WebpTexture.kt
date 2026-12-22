package com.milkdrop.visualizer.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Composes ANMF frames using Android's still-WebP decoder, including on Android 5. */
internal class WebpTexture private constructor(
    private val bytes: ByteArray,
    val width: Int,
    val height: Int,
    private val frames: List<Frame>,
) {
    private data class Frame(
        val offset: Int, val size: Int, val x: Int, val y: Int, val width: Int,
        val height: Int, val until: Long, val replace: Boolean, val dispose: Boolean,
    )

    private var current = -1
    private var loop = -1L
    private val duration = frames.lastOrNull()?.until ?: 1L

    fun draw(bitmap: Bitmap, elapsed: Long): Boolean {
        if (frames.isEmpty()) {
            if (current == 0) return false
            val decoded = checkNotNull(decode(bytes))
            try { Canvas(bitmap).drawBitmap(decoded, 0f, 0f, null) }
            finally { decoded.recycle() }
            current = 0
            return true
        }
        val index = elapsed / duration
        val time = elapsed % duration
        val desired = frames.binarySearchBy(time + 1) { it.until }.let { if (it >= 0) it else -it - 1 }
        if (index == loop && desired == current) return false
        val canvas = Canvas(bitmap)
        if (index != loop) {
            loop = index
            current = -1
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
        for (frameIndex in current + 1..minOf(desired, current + 4)) {
            val previous = frames.getOrNull(frameIndex - 1)
            if (previous?.dispose == true) clear(canvas, previous)
            val frame = frames[frameIndex]
            val alpha = bytes.matches(frame.offset, "ALPH")
            val headerSize = if (alpha) 30 else 12
            val data = ByteBuffer.allocate(headerSize + frame.size).order(ByteOrder.LITTLE_ENDIAN)
            data.put("RIFF".toByteArray()).putInt(headerSize + frame.size - 8).put("WEBP".toByteArray())
            if (alpha) {
                data.put("VP8X".toByteArray()).putInt(10).putInt(0x10)
                for (value in intArrayOf(frame.width - 1, frame.height - 1)) {
                    data.put(value.toByte()).put((value shr 8).toByte()).put((value shr 16).toByte())
                }
            }
            data.put(bytes, frame.offset, frame.size)
            val decoded = checkNotNull(decode(data.array()))
            try {
                check(decoded.width == frame.width && decoded.height == frame.height)
                if (frame.replace) clear(canvas, frame)
                canvas.drawBitmap(decoded, frame.x.toFloat(), frame.y.toFloat(), null)
            } finally { decoded.recycle() }
            current = frameIndex
        }
        return true
    }

    private fun clear(canvas: Canvas, frame: Frame) {
        val save = canvas.save()
        canvas.clipRect(frame.x, frame.y, frame.x + frame.width, frame.y + frame.height)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.restoreToCount(save)
    }

    companion object {
        private const val MAX_SIZE = 2048

        fun open(file: File): WebpTexture? {
            if (file.length() !in 12..(16L * 1024 * 1024)) return null
            val bytes = file.readBytes()
            if (!bytes.matches(0, "RIFF") || !bytes.matches(8, "WEBP")) return null
            val end = 8L + bytes.uint(4, 4)
            if (end > bytes.size || end < 12) return null
            var pos = 12
            var width = 0
            var height = 0
            var duration = 0L
            val frames = mutableListOf<Frame>()
            while (pos + 8 <= end) {
                val size = bytes.uint(pos + 4, 4)
                val data = pos + 8
                val next = data + size + (size and 1L)
                if (next > end) return null
                if (bytes.matches(pos, "VP8X") && size >= 10) {
                    width = bytes.uint(data + 4, 3).toInt() + 1
                    height = bytes.uint(data + 7, 3).toInt() + 1
                }
                if (bytes.matches(pos, "ANMF") && size >= 24) {
                    val x = bytes.uint(data, 3).toInt() * 2
                    val y = bytes.uint(data + 3, 3).toInt() * 2
                    val w = bytes.uint(data + 6, 3).toInt() + 1
                    val h = bytes.uint(data + 9, 3).toInt() + 1
                    if (x + w > width || y + h > height || frames.size >= 1000) return null
                    duration += bytes.uint(data + 12, 3).coerceAtLeast(16L)
                    val flags = bytes[data + 15].toInt()
                    frames += Frame(data + 16, (size - 16).toInt(), x, y, w, h, duration,
                        flags and 2 != 0, flags and 1 != 0)
                }
                pos = next.toInt()
            }
            if (frames.isEmpty()) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                width = bounds.outWidth
                height = bounds.outHeight
            }
            if (width !in 1..MAX_SIZE || height !in 1..MAX_SIZE) return null
            return WebpTexture(bytes, width, height, frames)
        }

        private fun decode(bytes: ByteArray): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..MAX_SIZE || bounds.outHeight !in 1..MAX_SIZE) return null
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

        private fun ByteArray.matches(start: Int, text: String): Boolean =
            start >= 0 && start + text.length <= size && text.indices.all { this[start + it].toInt() == text[it].code }

        private fun ByteArray.uint(start: Int, count: Int): Long {
            var value = 0L
            for (i in 0 until count) value = value or ((this[start + i].toLong() and 255) shl (i * 8))
            return value
        }
    }
}
