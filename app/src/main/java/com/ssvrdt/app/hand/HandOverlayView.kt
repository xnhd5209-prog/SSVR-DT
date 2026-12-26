package com.ssvrdt.app.hand

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class HandOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var handState: HandState = HandState()

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 56, 189, 248)
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val pinchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 16, 185, 129)
        strokeWidth = 7f
        style = Paint.Style.STROKE
    }

    fun updateHandState(state: HandState) {
        handState = state
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!handState.detected || handState.landmarks.size < 21) return

        val w = width.toFloat()
        val h = height.toFloat()
        val pts = handState.landmarks

        for ((a, b) in CONNECTIONS) {
            val p1 = pts[a]
            val p2 = pts[b]
            canvas.drawLine(p1.first * w, p1.second * h, p2.first * w, p2.second * h, bonePaint)
        }

        for (pt in pts) {
            canvas.drawCircle(pt.first * w, pt.second * h, 7f, jointPaint)
        }

        if (handState.isPinching) {
            pinchPaint.color = Color.argb(240, 16, 185, 129)
            canvas.drawCircle(handState.pinchX * w, handState.pinchY * h, 28f, pinchPaint)
        } else {
            pinchPaint.color = Color.argb(150, 56, 189, 248)
            canvas.drawCircle(handState.pinchX * w, handState.pinchY * h, 20f, pinchPaint)
        }
    }

    companion object {
        private val CONNECTIONS = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 4,
            0 to 5, 5 to 6, 6 to 7, 7 to 8,
            5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16,
            13 to 17, 17 to 18, 18 to 19, 19 to 20,
            0 to 17
        )
    }
}
