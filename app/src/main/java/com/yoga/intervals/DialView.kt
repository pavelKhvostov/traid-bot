package com.yoga.intervals

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Циферблат: дуга по кругу и огромная цифра в центре.
 *
 * Требование, из которого выросла вся вёрстка: читать надо с коврика, с расстояния
 * двух метров, лёжа, без очков. Поэтому цифра занимает почти весь круг, начертание
 * тонкое (толстое на таком кегле слепит), а дуга — единственный цветной элемент.
 */
class DialView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : View(context, attrs, defStyle) {

    companion object {
        val INK = Color.parseColor("#F2EDE4")
        val MUTED = Color.parseColor("#8A8377")
        val EDGE = Color.parseColor("#2B2721")
        val BRASS = Color.parseColor("#C9A227")
        val BRASS_DIM = Color.parseColor("#6E5A16")
        val GROUND = Color.parseColor("#14120F")
    }

    var progress: Float = 0f
    var bigText: String = "30"
    var subText: String = ""
    var prep: Boolean = false
    /** Вспышка на ударе: 1.0 сразу после удара, гаснет к нулю. */
    var flash: Float = 0f

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = EDGE
    }
    private val sweep = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = BRASS
    }
    private val bloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = BRASS
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = INK
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MUTED
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }

    private val oval = RectF()

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val side = min(w, h)
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        val stroke = side * 0.014f
        val pad = stroke * 2f
        oval.set(pad, pad, side - pad, side - pad)

        track.strokeWidth = stroke
        sweep.strokeWidth = stroke
        sweep.color = if (prep) BRASS_DIM else BRASS

        canvas.drawOval(oval, track)
        if (progress > 0f) {
            canvas.drawArc(oval, -90f, 360f * progress, false, sweep)
        }

        // волна наружу в момент удара — видно даже если звук не расслышали
        if (flash > 0f) {
            bloom.strokeWidth = stroke * 0.6f
            bloom.alpha = (200 * flash).toInt().coerceIn(0, 255)
            val grow = side * 0.055f * (1f - flash)
            canvas.drawOval(
                oval.left - grow, oval.top - grow,
                oval.right + grow, oval.bottom + grow, bloom
            )
        }

        big.textSize = side * 0.40f
        big.color = if (prep) MUTED else INK
        val fm = big.fontMetrics
        val cy = side / 2f - (fm.ascent + fm.descent) / 2f - side * 0.035f
        canvas.drawText(bigText, side / 2f, cy, big)

        if (subText.isNotEmpty()) {
            sub.textSize = side * 0.055f
            canvas.drawText(subText, side / 2f, cy + side * 0.20f, sub)
        }
    }
}
