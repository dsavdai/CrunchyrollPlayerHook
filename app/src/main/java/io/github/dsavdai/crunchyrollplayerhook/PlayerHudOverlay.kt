package io.github.dsavdai.crunchyrollplayerhook

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/**
 * Self-contained programmatic HUD overlay rendered inside Crunchyroll's player view.
 * Uses Canvas-drawn icons and GradientDrawables with zero external module resource lookups
 * so it can never collide with Crunchyroll's resource table.
 */
internal class PlayerHudOverlay(private val parent: ViewGroup) {

    private enum class IconKind {
        BRIGHTNESS,
        VOLUME,
        VOLUME_MUTED,
        SPEED,
        PLAY,
        PAUSE,
    }

    private companion object {
        const val CENTER_HUD_TAG = "cr_hook_center_hud"
        const val SPEED_PILL_TAG = "cr_hook_speed_pill"
        const val BRAND_ORANGE = 0xFFF47521.toInt()
        const val CARD_BG = 0xCC14141A.toInt()
        const val TRACK_BG = 0x3DFFFFFF
    }

    private val ctx: Context = parent.context
    private val mainHandler = Handler(Looper.getMainLooper())

    private var centerCard: LinearLayout? = null
    private var iconView: HudIconView? = null
    private var primaryText: TextView? = null
    private var secondaryText: TextView? = null
    private var progressBar: HudProgressBar? = null

    private var speedPill: LinearLayout? = null
    private var speedIcon: HudIconView? = null
    private var speedTitleText: TextView? = null
    private var speedHintText: TextView? = null

    private val hideCenterRunnable = Runnable {
        centerCard?.animate()
            ?.alpha(0f)
            ?.setDuration(200L)
            ?.withEndAction { centerCard?.visibility = View.GONE }
            ?.start()
    }

    private val hideSpeedPillRunnable = Runnable {
        speedPill?.animate()
            ?.alpha(0f)
            ?.setDuration(180L)
            ?.withEndAction { speedPill?.visibility = View.GONE }
            ?.start()
    }

    fun showBrightness(fraction: Float) {
        ensureCenterCard()
        hideSpeedPillImmediate()
        mainHandler.removeCallbacks(hideCenterRunnable)

        val pct = (fraction.coerceIn(0f, 1f) * 100f).toInt()
        iconView?.apply {
            visibility = View.VISIBLE
            setKind(IconKind.BRIGHTNESS)
        }
        primaryText?.apply {
            text = "$pct%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        secondaryText?.visibility = View.GONE
        progressBar?.apply {
            visibility = View.VISIBLE
            setProgress(fraction)
        }
        showViewSmooth(centerCard)
    }

    fun showVolume(fraction: Float) {
        ensureCenterCard()
        hideSpeedPillImmediate()
        mainHandler.removeCallbacks(hideCenterRunnable)

        val pct = (fraction.coerceIn(0f, 1f) * 100f).toInt()
        iconView?.apply {
            visibility = View.VISIBLE
            setKind(if (pct == 0) IconKind.VOLUME_MUTED else IconKind.VOLUME)
        }
        primaryText?.apply {
            text = "$pct%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        secondaryText?.visibility = View.GONE
        progressBar?.apply {
            visibility = View.VISIBLE
            setProgress(fraction)
        }
        showViewSmooth(centerCard)
    }

    fun showPlayPause(isPlaying: Boolean) {
        ensureCenterCard()
        hideSpeedPillImmediate()
        mainHandler.removeCallbacks(hideCenterRunnable)

        iconView?.apply {
            visibility = View.VISIBLE
            setKind(if (isPlaying) IconKind.PLAY else IconKind.PAUSE)
        }
        primaryText?.apply {
            text = if (isPlaying) "继续播放" else "已暂停"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        secondaryText?.visibility = View.GONE
        progressBar?.visibility = View.GONE
        showViewSmooth(centerCard)
    }

    fun showSeek(targetMs: Long, durationMs: Long, deltaMs: Long, progressFraction: Float) {
        ensureCenterCard()
        hideSpeedPillImmediate()
        mainHandler.removeCallbacks(hideCenterRunnable)

        iconView?.visibility = View.GONE
        primaryText?.apply {
            text = GestureLogic.formatDeltaMs(deltaMs)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        }
        secondaryText?.apply {
            visibility = View.VISIBLE
            text = "${GestureLogic.formatTimeMs(targetMs)} / ${GestureLogic.formatTimeMs(durationMs)}"
        }
        progressBar?.apply {
            visibility = View.VISIBLE
            setProgress(progressFraction)
        }
        showViewSmooth(centerCard)
    }

    fun showLongPressSpeed(currentSpeed: Float, baseSpeed: Float, hasSlid: Boolean) {
        ensureSpeedPill()
        hideCenterImmediate()
        mainHandler.removeCallbacks(hideSpeedPillRunnable)

        speedIcon?.setKind(IconKind.SPEED)
        speedTitleText?.text = SpeedListTransform.formatSpeed(currentSpeed)
        speedHintText?.text = if (hasSlid) {
            "松手恢复 ${SpeedListTransform.formatSpeed(baseSpeed)}"
        } else {
            "◄ 左右滑动调速 ►"
        }
        showViewSmooth(speedPill)
    }

    fun hideDelayed(delayMs: Long = 450L) {
        mainHandler.removeCallbacks(hideCenterRunnable)
        mainHandler.removeCallbacks(hideSpeedPillRunnable)
        if (centerCard?.visibility == View.VISIBLE) {
            mainHandler.postDelayed(hideCenterRunnable, delayMs)
        }
        if (speedPill?.visibility == View.VISIBLE) {
            mainHandler.postDelayed(hideSpeedPillRunnable, delayMs.coerceAtMost(200L))
        }
    }

    fun hideImmediate() {
        mainHandler.removeCallbacks(hideCenterRunnable)
        mainHandler.removeCallbacks(hideSpeedPillRunnable)
        hideCenterImmediate()
        hideSpeedPillImmediate()
    }

    private fun hideCenterImmediate() {
        centerCard?.animate()?.cancel()
        centerCard?.visibility = View.GONE
        centerCard?.alpha = 0f
    }

    private fun hideSpeedPillImmediate() {
        speedPill?.animate()?.cancel()
        speedPill?.visibility = View.GONE
        speedPill?.alpha = 0f
    }

    private fun showViewSmooth(view: View?) {
        view ?: return
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(90L).start()
        } else if (view.alpha < 1f) {
            view.alpha = 1f
        }
    }

    private var hudContainer: FrameLayout? = null

    private fun resolveHudContainer(): FrameLayout {
        if (parent is FrameLayout) return parent
        hudContainer?.let { if (it.parent === parent) return it }
        val existing = parent.findViewWithTag<FrameLayout>("cr_hook_hud_host")
        if (existing != null) {
            hudContainer = existing
            return existing
        }
        val host = FrameLayout(ctx).apply {
            tag = "cr_hook_hud_host"
            isClickable = false
            isFocusable = false
            elevation = dpf(16f)
        }
        runCatching {
            parent.addView(
                host,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            )
        }
        hudContainer = host
        return host
    }

    private fun ensureCenterCard() {
        val host = resolveHudContainer()
        if (centerCard != null && centerCard?.parent === host) return

        // Remove any stale HUD left from an earlier session on the same view.
        host.findViewWithTag<View>(CENTER_HUD_TAG)?.let { host.removeView(it) }

        val card = LinearLayout(ctx).apply {
            tag = CENTER_HUD_TAG
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
            visibility = View.GONE
            alpha = 0f
            elevation = dpf(16f)
            setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            background = GradientDrawable().apply {
                setColor(CARD_BG)
                cornerRadius = dpf(16f)
                setStroke(dp(1f), 0x26FFFFFF)
            }
        }

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val icon = HudIconView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f)).apply {
                marginEnd = dp(8f)
            }
        }
        val title = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
        }
        headerRow.addView(icon)
        headerRow.addView(title)
        card.addView(headerRow)

        val subtitle = TextView(ctx).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4f)
            }
        }
        card.addView(subtitle)

        val bar = HudProgressBar(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(136f), dp(4f)).apply {
                topMargin = dp(10f)
            }
        }
        card.addView(bar)

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
        runCatching { host.addView(card, lp) }

        centerCard = card
        iconView = icon
        primaryText = title
        secondaryText = subtitle
        progressBar = bar
    }

    private fun ensureSpeedPill() {
        val host = resolveHudContainer()
        if (speedPill != null && speedPill?.parent === host) return

        host.findViewWithTag<View>(SPEED_PILL_TAG)?.let { host.removeView(it) }

        val pill = LinearLayout(ctx).apply {
            tag = SPEED_PILL_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
            isFocusable = false
            visibility = View.GONE
            alpha = 0f
            elevation = dpf(18f)
            setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
            background = GradientDrawable().apply {
                setColor(CARD_BG)
                cornerRadius = dpf(24f)
                setStroke(dp(1f), 0x80F47521.toInt())
            }
        }

        val icon = HudIconView(ctx).apply {
            setKind(IconKind.SPEED)
            layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f)).apply {
                marginEnd = dp(6f)
            }
        }

        val title = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }

        val divider = View(ctx).apply {
            setBackgroundColor(0x40FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(1f), dp(14f)).apply {
                marginStart = dp(10f)
                marginEnd = dp(10f)
            }
        }

        val hint = TextView(ctx).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }

        pill.addView(icon)
        pill.addView(title)
        pill.addView(divider)
        pill.addView(hint)

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply {
            topMargin = dp(26f)
        }
        runCatching { host.addView(pill, lp) }

        speedPill = pill
        speedIcon = icon
        speedTitleText = title
        speedHintText = hint
    }

    private fun dp(value: Float): Int = dpf(value).toInt()
    private fun dpf(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics)

    private class HudProgressBar(context: Context) : View(context) {
        private var progress = 0f
        private val rect = RectF()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TRACK_BG }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BRAND_ORANGE }

        fun setProgress(value: Float) {
            progress = value.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)
            if (progress > 0f) {
                rect.set(0f, 0f, (w * progress).coerceAtLeast(h), h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        }
    }

    private class HudIconView(context: Context) : View(context) {
        private var kind: IconKind = IconKind.BRIGHTNESS
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BRAND_ORANGE
            style = Paint.Style.FILL
        }
        private val path = Path()
        private val arcRect = RectF()

        fun setKind(newKind: IconKind) {
            if (kind != newKind) {
                kind = newKind
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val size = minOf(w, h)
            strokePaint.strokeWidth = size * 0.095f

            when (kind) {
                IconKind.BRIGHTNESS -> drawSun(canvas, cx, cy, size)
                IconKind.VOLUME -> drawSpeaker(canvas, size, muted = false)
                IconKind.VOLUME_MUTED -> drawSpeaker(canvas, size, muted = true)
                IconKind.SPEED -> drawFastForward(canvas, size)
                IconKind.PLAY -> drawPlay(canvas, size)
                IconKind.PAUSE -> drawPause(canvas, size)
            }
        }

        private fun drawPlay(canvas: Canvas, size: Float) {
            path.reset()
            path.moveTo(size * 0.26f, size * 0.16f)
            path.lineTo(size * 0.84f, size * 0.50f)
            path.lineTo(size * 0.26f, size * 0.84f)
            path.close()
            canvas.drawPath(path, accentPaint)
        }

        private fun drawPause(canvas: Canvas, size: Float) {
            val r = size * 0.08f
            arcRect.set(size * 0.22f, size * 0.18f, size * 0.42f, size * 0.82f)
            canvas.drawRoundRect(arcRect, r, r, fillPaint)
            arcRect.set(size * 0.58f, size * 0.18f, size * 0.78f, size * 0.82f)
            canvas.drawRoundRect(arcRect, r, r, fillPaint)
        }

        private fun drawSun(canvas: Canvas, cx: Float, cy: Float, size: Float) {
            canvas.drawCircle(cx, cy, size * 0.21f, fillPaint)
            val rInner = size * 0.31f
            val rOuter = size * 0.44f
            for (i in 0 until 8) {
                val angle = Math.toRadians(i * 45.0)
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                canvas.drawLine(
                    cx + rInner * cosA,
                    cy + rInner * sinA,
                    cx + rOuter * cosA,
                    cy + rOuter * sinA,
                    strokePaint,
                )
            }
        }

        private fun drawSpeaker(canvas: Canvas, size: Float, muted: Boolean) {
            path.reset()
            path.moveTo(size * 0.14f, size * 0.38f)
            path.lineTo(size * 0.32f, size * 0.38f)
            path.lineTo(size * 0.54f, size * 0.20f)
            path.lineTo(size * 0.54f, size * 0.80f)
            path.lineTo(size * 0.32f, size * 0.62f)
            path.lineTo(size * 0.14f, size * 0.62f)
            path.close()
            canvas.drawPath(path, fillPaint)

            if (muted) {
                val x1 = size * 0.64f
                val x2 = size * 0.88f
                val y1 = size * 0.38f
                val y2 = size * 0.62f
                canvas.drawLine(x1, y1, x2, y2, strokePaint)
                canvas.drawLine(x2, y1, x1, y2, strokePaint)
            } else {
                arcRect.set(size * 0.44f, size * 0.30f, size * 0.72f, size * 0.70f)
                canvas.drawArc(arcRect, -45f, 90f, false, strokePaint)
                arcRect.set(size * 0.44f, size * 0.16f, size * 0.86f, size * 0.84f)
                canvas.drawArc(arcRect, -45f, 90f, false, strokePaint)
            }
        }

        private fun drawFastForward(canvas: Canvas, size: Float) {
            path.reset()
            // Left chevron triangle
            path.moveTo(size * 0.10f, size * 0.22f)
            path.lineTo(size * 0.50f, size * 0.50f)
            path.lineTo(size * 0.10f, size * 0.78f)
            path.close()
            // Right chevron triangle
            path.moveTo(size * 0.48f, size * 0.22f)
            path.lineTo(size * 0.88f, size * 0.50f)
            path.lineTo(size * 0.48f, size * 0.78f)
            path.close()
            canvas.drawPath(path, accentPaint)
        }
    }
}
