package com.yoga.intervals

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.min

/**
 * Рисует фигуру по координатам суставов и показывает ВХОД в позу.
 *
 * Экран изучения — единственное место, где на телефон смотрят осознанно, поэтому здесь
 * рисунок уместен. Во время практики этот вид не показывается вообще: там глаза закрыты,
 * и работают только звуковые знаки.
 *
 * Анимация входа — интерполяция между начальным положением и позой. Никаких кадров и
 * файлов: движение получается из тех же двадцати шести чисел.
 */
class PoseView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private var from: Pose? = null
    private var to: Pose? = null
    private var t = 1f
    private var anim: ValueAnimator? = null

    private val near = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = DialView.INK
    }
    private val far = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = DialView.MUTED          // дальняя сторона тусклее — так читается объём
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = DialView.INK
    }
    private val floor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = DialView.EDGE
    }

    /** Показать позу с анимацией входа из её начального положения. */
    fun show(entry: Pose?, pose: Pose, animate: Boolean = true) {
        anim?.cancel()
        to = pose
        from = entry ?: pose
        if (!animate || entry == null) {
            t = 1f
            invalidate()
            return
        }
        t = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            startDelay = 250
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { a ->
                t = a.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** Повторить показ входа — для кнопки «ещё раз» на экране изучения. */
    fun replay() {
        val f = from ?: return
        val p = to ?: return
        show(f, p, animate = f !== p)
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val pose = to ?: return
        val start = from ?: pose
        val pts = if (t >= 1f) pose.joints else start.lerp(pose, t)

        val side = min(width, height).toFloat()
        if (side <= 0f) return
        val pad = side * 0.10f
        val span = side - pad * 2

        // модельные координаты 0..100, начало в левом нижнем углу; на экране Y растёт вниз
        fun px(i: Int) = pad + pts[i * 2] / 100f * span
        fun py(i: Int) = pad + (1f - pts[i * 2 + 1] / 100f) * span

        near.strokeWidth = side * 0.030f
        far.strokeWidth = side * 0.026f
        floor.strokeWidth = side * 0.006f

        val floorY = pad + span
        canvas.drawLine(pad * 0.5f, floorY, side - pad * 0.5f, floorY, floor)

        // сначала дальняя сторона, чтобы ближняя легла поверх
        for (pass in 0..1) {
            for (b in Pose.BONES.indices) {
                val isFar = pose.sideView && b in Pose.FAR_BONES
                if ((pass == 0) != isFar) continue
                val bone = Pose.BONES[b]
                canvas.drawLine(
                    px(bone[0]), py(bone[0]), px(bone[1]), py(bone[1]),
                    if (isFar) far else near
                )
            }
        }

        canvas.drawCircle(px(Pose.HEAD), py(Pose.HEAD), side * 0.045f, headPaint)
    }
}
