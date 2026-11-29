package com.usages.app.feature.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

object WidgetDrawUtils {

    /**
     * Renders an anti-aliased Apple-style pill-capped horizontal progress bar into a Bitmap
     * so Glance widgets display true rounded pill ends reliably on every launcher (including HyperOS).
     */
    fun createPillProgressBitmap(
        progress: Float,
        fillColor: Color,
        trackColor: Color,
        widthPx: Int = 240,
        heightPx: Int = 14
    ): Bitmap {
        val clamped = progress.coerceIn(0f, 1f)
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = heightPx / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor.toArgb()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()),
            radius,
            radius,
            trackPaint
        )

        if (clamped > 0.005f) {
            val fillWidth = (widthPx * clamped).coerceAtLeast(heightPx.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillColor.toArgb()
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(
                RectF(0f, 0f, fillWidth, heightPx.toFloat()),
                radius,
                radius,
                fillPaint
            )
        }
        return bmp
    }
}
