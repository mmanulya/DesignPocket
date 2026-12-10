package com.designpocket.app.ui

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

// Область выбора насыщенности и яркости цвета
class ColorPlane(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hsv = floatArrayOf(280f, 0.5f, 0.8f)

    var onColor: ((Int) -> Unit)? = null

    fun setColorValue(color: Int) {
        Color.colorToHSV(color, hsv)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()

        if (w <= 0 || h <= 0) return

        val hue = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))

        // Горизонтальный градиент для выбора насыщенности
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, w, 0f,
            Color.WHITE,
            hue,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        // Вертикальный градиент для выбора яркости
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.TRANSPARENT,
            Color.BLACK,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Отображение положения выбранного цвета
        val x = (hsv[1] * w).coerceIn(8f, (w - 8).coerceAtLeast(8f))
        val y = ((1 - hsv[2]) * h).coerceIn(8f, (h - 8).coerceAtLeast(8f))

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = Color.BLACK
        canvas.drawCircle(x, y, 10f, paint)

        paint.strokeWidth = 2f
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, 10f, paint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    // Изменение насыщенности и яркости при касании
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN ||
            event.action == MotionEvent.ACTION_MOVE ||
            event.action == MotionEvent.ACTION_UP
        ) {
            parent.requestDisallowInterceptTouchEvent(
                event.action != MotionEvent.ACTION_UP
            )

            if (width > 0 && height > 0) {
                hsv[1] = (event.x / width).coerceIn(0f, 1f)
                hsv[2] = (1 - event.y / height).coerceIn(0f, 1f)

                onColor?.invoke(Color.HSVToColor(hsv))
                invalidate()
            }

            if (event.action == MotionEvent.ACTION_UP) {
                performClick()
            }

            return true
        }

        return super.onTouchEvent(event)
    }
}