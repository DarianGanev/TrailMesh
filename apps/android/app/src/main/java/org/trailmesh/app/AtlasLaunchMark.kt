package org.trailmesh.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

internal class AtlasLaunchMark(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reveal = Path()
    private val trail = shape {
        moveTo(144f, 76f); lineTo(96f, 131f); lineTo(147f, 131f); lineTo(99f, 193f)
        lineTo(120f, 193f); lineTo(179f, 114f); lineTo(126f, 114f); lineTo(158f, 78f)
    }
    private val leftPeak = shape {
        moveTo(32f, 183f); lineTo(103f, 60f); quadTo(111f, 48f, 122f, 57f)
        lineTo(144f, 76f); lineTo(96f, 131f); lineTo(147f, 131f); lineTo(99f, 193f)
        lineTo(38f, 193f); quadTo(26f, 193f, 32f, 183f)
    }
    private val rightPeak = shape {
        moveTo(174f, 80f); lineTo(233f, 182f); quadTo(240f, 193f, 227f, 193f)
        lineTo(120f, 193f); lineTo(179f, 114f); lineTo(126f, 114f); lineTo(158f, 78f)
        quadTo(167f, 70f, 174f, 80f)
    }
    private val track = PathMeasure(Path().apply {
        moveTo(110f, 194f); lineTo(163f, 123f); lineTo(111f, 123f); lineTo(154f, 74f)
    }, false)
    private var fraction = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private var animation: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (fraction < 1f) animation = ValueAnimator.ofFloat(fraction, 1f).apply {
            duration = 1050
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                fraction = it.animatedFraction
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        animation = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        val scale = minOf(width / 218f, height / 144f)
        canvas.translate((width - 218f * scale) / 2, (height - 144f * scale) / 2)
        canvas.scale(scale, scale)
        canvas.translate(-25f, -51f)
        paint.color = 0xFFC8D3CB.toInt()
        paint.style = Paint.Style.FILL
        canvas.drawPath(leftPeak, paint)
        paint.color = 0xFF678970.toInt()
        canvas.drawPath(rightPeak, paint)
        canvas.clipPath(trail)
        paint.color = 0xFFB8D98C.toInt()
        if (fraction >= 1f) {
            canvas.drawPath(trail, paint)
        } else {
            reveal.rewind()
            track.getSegment(0f, track.length * fraction, reveal, true)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 36f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(reveal, paint)
        }
        canvas.restore()
    }

    private fun shape(draw: Path.() -> Unit) = Path().apply {
        draw()
        close()
    }
}
