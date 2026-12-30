package ly.anoma.hex.keyboard

import ly.anoma.hex.speech.PromptInspector
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.AnimationUtils
import ly.anoma.hex.R
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The dots and the line of type travel one column per microphone update. */
internal class DotScopeView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val ink = context.getColor(R.color.ink)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
    private val lettering by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(resources.getFont(R.font.inter_variable), 500, false)
            textSize = 16f * density
        }
    }
    private val path = Path()
    private var levels = FloatArray(0)
    private var crests = FloatArray(0)
    private var tick = 0
    private var lastUpdate = 0L
    private var shown: PromptInspector.Pass? = null
    private var line: String? = null
    private var lineWidth = 0f
    private var firstTick = 0
    private var fade = 0f

    fun hidePrompt() {
        if (line == null) return
        shown = null
        line = null
        invalidate()
    }

    fun clear() {
        hidePrompt()
        tick = 0
        levels.fill(0f)
        invalidate()
    }

    fun push(rms: Float, prompt: PromptInspector.Pass? = null) {
        lastUpdate = AnimationUtils.currentAnimationTimeMillis()
        tick++
        if (prompt !== shown) {
            // A continuation changes the tail. Keep the leading terms in motion.
            if (shown?.number == 0 || shown?.text.isNullOrEmpty()) firstTick = tick
            shown = prompt
            line = when {
                prompt == null -> null
                prompt.number == 0 -> prompt.text.ifEmpty { context.getString(R.string.qwen_listening) }
                prompt.text.isEmpty() -> context.getString(R.string.qwen_no_prompt)
                else -> prompt.text
            }
            lineWidth = line?.let { lettering.measureText(it) } ?: 0f
        }
        if (levels.isNotEmpty()) {
            levels.copyInto(levels, 0, 1, levels.size)
            levels[levels.lastIndex] = (sqrt(rms.coerceAtLeast(0f)) * 3.2f).coerceIn(0f, 1f)
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        hidePrompt()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || w == oldw) return
        val columns = (w / (density * 5f)).toInt().coerceAtLeast(1)
        crests = FloatArray(columns)
        // One previous column for interpolation, plus neighbors for smoothing.
        levels = FloatArray(columns + 3)
        fade = minOf(18f * density, w * .12f)
        val edge = fade / w
        val clear = ink and 0x00ffffff
        lettering.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(clear, ink, ink, clear), floatArrayOf(0f, edge, 1f - edge, 1f), Shader.TileMode.CLAMP)
    }

    private fun envelope(i: Int) = (levels[i] + 2f * levels[i + 1] + levels[i + 2]) * .25f

    override fun onDraw(canvas: Canvas) {
        if (crests.isEmpty() || width == 0) return
        val text = line
        // This is the live audio meter. Its clock is the incoming sample,
        // independent of the system transition animation duration scale.
        val animate = shown?.number != 0 && !shown?.text.isNullOrEmpty()
        // The recorder posts roughly every 80 ms. Interpolate just this step so
        // neither the wave nor the words drift on their own if capture stalls.
        val phase = if (animate)
            ((AnimationUtils.currentAnimationTimeMillis() - lastUpdate) / 80f).coerceIn(0f, 1f) else 1f
        val step = width.toFloat() / crests.size
        val row = density * 3.6f
        val middle = height * .5f
        for (i in crests.indices) {
            val level = envelope(i) * (1f - phase) + envelope(i + 1) * phase
            crests[i] = level * sin((i + tick - 1 + phase) * .32f) * 2.65f
        }
        if (text != null && lineWidth > 0f) {
            if (animate) {
                val travel = tick - firstTick + phase
                drawPrompt(canvas, text, step, middle, row, travel)
                if (phase < 1f) postInvalidateOnAnimation()
            } else {
                lettering.alpha = 148
                canvas.drawText(text, maxOf(fade, (width - lineWidth) / 2f),
                    middle - (lettering.ascent() + lettering.descent()) / 2f, lettering)
            }
        }
        val radius = density * .95f
        for (x in crests.indices) {
            for (y in -3..3) {
                val edge = (1f - abs(y - crests[x])).coerceIn(0f, 1f)
                // A flat meter otherwise strikes through every word on wide screens.
                val intensity = if (text == null) 220f else 56f + 120f * (abs(crests[x]) / 2.65f)
                paint.alpha = (22 + intensity * edge).toInt()
                canvas.drawCircle((x + .5f) * step, middle + y * row, radius, paint)
            }
        }
    }

    private fun drawPrompt(canvas: Canvas, text: String, step: Float, middle: Float, row: Float, travel: Float) {
        // Offset the baseline along a softened version of the same contour.
        // Midpoint quadratics keep neighboring glyphs from twisting at sharp peaks.
        path.rewind()
        val amplitude = row * .60f
        path.moveTo(0f, middle + crests.first() * amplitude)
        for (i in 0 until crests.lastIndex) {
            path.quadTo((i + .5f) * step, middle + crests[i] * amplitude, (i + 1f) * step,
                middle + (crests[i] + crests[i + 1]) * .5f * amplitude)
        }
        path.lineTo(width.toFloat(), middle + crests.last() * amplitude)
        // Repeat on ultrawide displays so there is a copy near each active window.
        val copies = (width / maxOf(480f * density, lineWidth + 64f * density)).toInt().coerceAtLeast(1)
        val pitch = maxOf(width.toFloat() / copies, lineWidth + 36f * density)
        val origin = maxOf(fade * 2, (pitch - lineWidth) / 2f)
        val start = origin - travel * step % pitch
        val baseline = -(lettering.ascent() + lettering.descent()) * .5f
        lettering.alpha = (148f * (travel / 3f).coerceAtMost(1f)).toInt()
        var x = start
        while (x < width * 1.05f) {
            if (x + lineWidth > 0f) canvas.drawTextOnPath(text, path, x, baseline, lettering)
            x += pitch
        }
    }
}
