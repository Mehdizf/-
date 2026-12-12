package com.aquaponics.motortimer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

class RotaryKnobView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var progress: Int = 80
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
            onProgressChanged?.invoke(field)
        }

    var onProgressChanged: ((Int) -> Unit)? = null

    private val startAngle = 135f
    private val sweepAngle = 270f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#CFD8DC")
    }

    private val activeArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#00695C")
    }

    private val knobBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
        setShadowLayer(12f, 0f, 4f, Color.parseColor("#33000000"))
    }

    private val knobBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#B0BEC5")
    }

    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#0277BD")
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#004D40")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#546E7A")
        textAlign = Paint.Align.CENTER
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f

        val strokeW = size * 0.075f
        trackPaint.strokeWidth = strokeW
        activeArcPaint.strokeWidth = strokeW
        indicatorPaint.strokeWidth = size * 0.032f

        val arcRadius = size * 0.40f
        val arcRect = RectF(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius)

        canvas.drawArc(arcRect, startAngle, sweepAngle, false, trackPaint)

        val currentSweep = sweepAngle * (progress / 100f)
        canvas.drawArc(arcRect, startAngle, currentSweep, false, activeArcPaint)

        val knobRadius = size * 0.29f
        canvas.drawCircle(cx, cy, knobRadius, knobBodyPaint)
        canvas.drawCircle(cx, cy, knobRadius, knobBorderPaint)

        val angleRad = Math.toRadians((startAngle + currentSweep).toDouble())
        val innerR = knobRadius * 0.52f
        val outerR = knobRadius * 0.86f
        val x1 = cx + (innerR * cos(angleRad)).toFloat()
        val y1 = cy + (innerR * sin(angleRad)).toFloat()
        val x2 = cx + (outerR * cos(angleRad)).toFloat()
        val y2 = cy + (outerR * sin(angleRad)).toFloat()
        canvas.drawLine(x1, y1, x2, y2, indicatorPaint)

        textPaint.textSize = size * 0.145f
        canvas.drawText("$progress%", cx, cy + size * 0.03f, textPaint)

        subTextPaint.textSize = size * 0.072f
        canvas.drawText("PWM", cx, cy + size * 0.14f, subTextPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val dx = x - cx
        val dy = y - cy

        var touchAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (touchAngle < 0) touchAngle += 360f

        var relAngle = touchAngle - startAngle
        if (relAngle < 0) relAngle += 360f

        if (relAngle <= sweepAngle) {
            progress = ((relAngle / sweepAngle) * 100f).roundToInt()
        } else {
            val midGap = sweepAngle + (360f - sweepAngle) / 2f
            progress = if (relAngle < midGap) 100 else 0
        }
    }
}
