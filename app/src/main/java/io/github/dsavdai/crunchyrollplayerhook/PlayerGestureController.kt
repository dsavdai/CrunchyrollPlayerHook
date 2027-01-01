package io.github.dsavdai.crunchyrollplayerhook

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.AbsSeekBar
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Hooks Crunchyroll's player view (InternalPlayerViewLayout / Media3 PlayerView) to add:
 * 1. Long-press anywhere on the open video canvas -> 2x current playback speed
 *    + horizontal slide while holding -> fine-tune temporary speed in 0.25x steps.
 * 2. Normal horizontal swipe -> smooth video seek with live time & progress HUD.
 * 3. Left-half vertical swipe -> window brightness adjustment.
 * 4. Right-half vertical swipe -> media volume adjustment.
 */
internal object PlayerGestureController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessions = WeakHashMap<View, GestureSession>()
    private val hookedViewClasses = Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )
    private val hookedSetPlayerClasses = Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )

    @Volatile
    private var activityPauseHooked = false

    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        installActivityPauseSafetyHook()

        val primaryClass = targets.internalPlayerViewClass
        var hookedPrimary = false
        if (!primaryClass.isNullOrBlank()) {
            hookedPrimary = hookPlayerViewClass(classLoader, primaryClass)
        }

        // Also hook standard Media3 / ExoPlayer PlayerView if primary class could not be loaded.
        if (!hookedPrimary) {
            val fallbacks = listOf(
                "com.crunchyroll.player.presentation.playerview.InternalPlayerViewLayout",
                "androidx.media3.ui.PlayerView",
                "com.google.android.exoplayer2.ui.StyledPlayerView",
                "com.google.android.exoplayer2.ui.PlayerView",
            )
            for (name in fallbacks) {
                if (hookPlayerViewClass(classLoader, name)) {
                    break
                }
            }
        }
    }

    private fun installActivityPauseSafetyHook() {
        if (activityPauseHooked) return
        activityPauseHooked = true
        runCatching {
            XposedBridge.hookAllMethods(Activity::class.java, "onPause", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    synchronized(sessions) {
                        for (session in sessions.values) {
                            if (session.activityRef.get() === act) {
                                session.cancelActiveGesture(restoreSpeed = true)
                            }
                        }
                    }
                }
            })
        }.onFailure { LogUtil.w("Failed to install Activity.onPause safety hook", it) }
    }

    private fun hookPlayerViewClass(classLoader: ClassLoader, className: String): Boolean {
        if (!hookedViewClasses.add(className)) return true
        val clazz = runCatching { XposedHelpers.findClass(className, classLoader) }.getOrNull()
            ?: return false

        // 1. Capture ExoPlayer / Media3 Player via setPlayer(...) across hierarchy.
        hookSetPlayerInHierarchy(clazz)

        // 2. Attach / detach session lifecycle on player view.
        runCatching {
            val attachMethod = findDeclaredOrInheritedMethod(clazz, "onAttachedToWindow")
            if (attachMethod != null) {
                XposedBridge.hookMethod(attachMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val view = param.thisObject as? ViewGroup ?: return
                        if (!clazz.isInstance(view)) return
                        val act = unwrapActivity(view.context) ?: return
                        getOrCreateSession(view, act)
                        SpeedHook.attachFallbackSpeedChipIfNeeded(act, view) {
                            PlayerBridge.resolvePlayer(view, act)
                        }
                    }
                })
            }
        }.onFailure { LogUtil.w("Failed to hook onAttachedToWindow on $className", it) }

        runCatching {
            val detachMethod = findDeclaredOrInheritedMethod(clazz, "onDetachedFromWindow")
            if (detachMethod != null) {
                XposedBridge.hookMethod(detachMethod, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val view = param.thisObject as? View ?: return
                        if (!clazz.isInstance(view)) return
                        val session = synchronized(sessions) { sessions.remove(view) }
                        session?.cancelActiveGesture(restoreSpeed = true)
                    }
                })
            }
        }.onFailure { LogUtil.w("Failed to hook onDetachedFromWindow on $className", it) }

        // 3. Intercept touch events cleanly via dispatchTouchEvent on the player view.
        val dispatchMethod = findDeclaredOrInheritedMethod(
            clazz,
            "dispatchTouchEvent",
            MotionEvent::class.java
        )
        if (dispatchMethod == null) {
            LogUtil.w("dispatchTouchEvent not found on $className")
            return false
        }

        XposedBridge.hookMethod(dispatchMethod, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val view = param.thisObject as? ViewGroup ?: return
                if (!clazz.isInstance(view)) return
                val event = param.args.firstOrNull() as? MotionEvent ?: return
                val act = unwrapActivity(view.context) ?: return
                val session = getOrCreateSession(view, act)
                if (session.onDispatchTouchEvent(event)) {
                    param.result = true
                }
            }
        })

        LogUtil.i("Installed player gesture hooks on $className")
        return true
    }

    private fun hookSetPlayerInHierarchy(startClass: Class<*>) {
        var c: Class<*>? = startClass
        while (c != null && c != ViewGroup::class.java && c != View::class.java && c != Any::class.java) {
            if (hookedSetPlayerClasses.add(c.name)) {
                for (method in c.declaredMethods) {
                    if (method.name == "setPlayer" && method.parameterTypes.size == 1) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val player = param.args.firstOrNull()
                                    if (player != null) {
                                        PlayerBridge.registerPlayer(player)
                                    }
                                }
                            })
                            LogUtil.i("Hooked ${c.name}.setPlayer(...) for player capture")
                        }
                    }
                }
            }
            c = c.superclass
        }
    }

    private fun getOrCreateSession(view: ViewGroup, activity: Activity): GestureSession {
        synchronized(sessions) {
            val existing = sessions[view]
            if (existing != null) {
                existing.activityRef = WeakReference(activity)
                return existing
            }
            val created = GestureSession(view, activity)
            sessions[view] = created
            return created
        }
    }

    private fun findDeclaredOrInheritedMethod(
        start: Class<*>,
        name: String,
        vararg params: Class<*>
    ): java.lang.reflect.Method? {
        var c: Class<*>? = start
        while (c != null && c != Any::class.java) {
            val m = runCatching { c.getDeclaredMethod(name, *params) }.getOrNull()
            if (m != null) return m
            c = c.superclass
        }
        return null
    }

    private fun unwrapActivity(context: Context?): Activity? {
        var current = context
        var depth = 0
        while (current is ContextWrapper && depth < 12) {
            if (current is Activity) return current
            current = current.baseContext
            depth++
        }
        return current as? Activity
    }

    private class GestureSession(
        playerView: ViewGroup,
        activity: Activity,
    ) {
        private val viewRef = WeakReference(playerView)
        var activityRef = WeakReference(activity)
        private val hud = PlayerHudOverlay(playerView)
        private val viewConfig = ViewConfiguration.get(playerView.context)
        private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
        private val density = playerView.resources.displayMetrics.density.coerceAtLeast(1f)
        private val doubleTapSlopPx = maxOf(viewConfig.scaledDoubleTapSlop.toFloat(), 120f * density)

        private var mode = GestureMode.IDLE
        private var isPassingSyntheticEvent = false

        private var downX = 0f
        private var downY = 0f
        private var gestureAnchorX = 0f
        private var gestureAnchorY = 0f
        private var lastX = 0f
        private var lastY = 0f

        // Global double-tap pause/resume & deferred single-tap confirmation state
        private var hasPendingSingleTap = false
        private var pendingTapX = 0f
        private var pendingTapY = 0f
        private var pendingTapUpTimeMs = 0L

        // Brightness state
        private var startBrightness = 0.5f

        // Volume state
        private var startVolume = 0
        private var minVolume = 0
        private var maxVolume = 15
        private var lastAppliedVolume = -1

        // Seek state
        private var seekStartPosMs = 0L
        private var seekDurationMs = 0L
        private var seekTargetMs = 0L

        // Long-press 2x + slide speed state
        private var baseSpeedBeforeLongPress = 1.0f
        private var longPressInitialSpeed = 2.0f
        private var currentTempSpeed = 2.0f
        private var longPressAnchorX = 0f
        private var hasSlidDuringLongPress = false

        private val singleTapConfirmRunnable = Runnable {
            if (!hasPendingSingleTap) return@Runnable
            hasPendingSingleTap = false
            val view = viewRef.get() ?: return@Runnable
            if (!view.isAttachedToWindow) return@Runnable
            dispatchSyntheticSingleTap(view, pendingTapX, pendingTapY)
        }

        private val longPressRunnable = Runnable {
            val view = viewRef.get() ?: return@Runnable
            val act = activityRef.get() ?: return@Runnable
            if (mode != GestureMode.PENDING) return@Runnable

            val player = PlayerBridge.resolvePlayer(view, act)
            if (player == null) {
                mode = GestureMode.IGNORED
                return@Runnable
            }

            mode = GestureMode.LONG_PRESS_SPEED
            baseSpeedBeforeLongPress = PlayerBridge.getCurrentSpeed(player)
            longPressInitialSpeed = GestureLogic.computeLongPressInitialSpeed(baseSpeedBeforeLongPress)
            currentTempSpeed = longPressInitialSpeed
            longPressAnchorX = lastX
            hasSlidDuringLongPress = false

            runCatching { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            PlayerBridge.setPlaybackSpeed(player, currentTempSpeed, isTemporary = true)
            hud.showLongPressSpeed(currentTempSpeed, baseSpeedBeforeLongPress, hasSlid = false)
        }

        fun onDispatchTouchEvent(ev: MotionEvent): Boolean {
            if (isPassingSyntheticEvent) return false
            val view = viewRef.get() ?: return false
            val act = activityRef.get() ?: return false

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    downX = ev.x
                    downY = ev.y
                    gestureAnchorX = ev.x
                    gestureAnchorY = ev.y
                    lastX = ev.x
                    lastY = ev.y

                    if (ev.pointerCount > 1 ||
                        GestureLogic.isInEdgeExclusionZone(ev.x, ev.y, view.width, view.height, density) ||
                        isTouchOnInteractiveControl(view, ev.x, ev.y)
                    ) {
                        cancelPendingSingleTap()
                        mode = GestureMode.IGNORED
                        return false
                    }

                    // Global double-tap anywhere on open canvas -> toggle Play/Pause
                    // and block Crunchyroll's built-in left/right double-tap seek completely.
                    if (hasPendingSingleTap &&
                        GestureLogic.isDoubleTap(
                            firstX = pendingTapX,
                            firstY = pendingTapY,
                            firstUpTimeMs = pendingTapUpTimeMs,
                            secondX = ev.x,
                            secondY = ev.y,
                            secondDownTimeMs = ev.eventTime,
                            maxSlopPx = doubleTapSlopPx,
                        )
                    ) {
                        cancelPendingSingleTap()
                        mode = GestureMode.DOUBLE_TAP
                        val player = PlayerBridge.resolvePlayer(view, act)
                        val isNowPlaying = PlayerBridge.togglePlayPause(player, view, act)
                        if (isNowPlaying != null) {
                            runCatching { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                            hud.showPlayPause(isNowPlaying)
                            hud.hideDelayed(550L)
                        }
                        return true
                    }

                    // Any second tap outside double-tap threshold cancels the earlier pending tap.
                    cancelPendingSingleTap()
                    mode = GestureMode.PENDING
                    prepareBrightnessAndVolumeState(act)
                    mainHandler.postDelayed(longPressRunnable, GestureLogic.LONG_PRESS_DELAY_MS)
                    // Consume open-canvas ACTION_DOWN so Crunchyroll never sees Tap 1 before we
                    // confirm it is a single-tap (prevents native double-tap seek and control flicker).
                    return true
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    cancelActiveGesture(restoreSpeed = true)
                    mode = GestureMode.IGNORED
                    return false
                }

                MotionEvent.ACTION_MOVE -> {
                    lastX = ev.x
                    lastY = ev.y
                    if (mode == GestureMode.IDLE || mode == GestureMode.IGNORED) {
                        return false
                    }
                    if (mode == GestureMode.DOUBLE_TAP) {
                        return true
                    }

                    val dx = ev.x - downX
                    val dy = ev.y - downY

                    if (mode == GestureMode.PENDING) {
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                            mainHandler.removeCallbacks(longPressRunnable)
                            val next = GestureLogic.classifyDrag(downX, dx, dy, view.width, touchSlop)
                            if (next == GestureMode.PENDING) {
                                return true
                            }
                            if (next == GestureMode.SEEK) {
                                val player = PlayerBridge.resolvePlayer(view, act)
                                val pos = PlayerBridge.getCurrentPosition(player)
                                val dur = PlayerBridge.getDuration(player)
                                if (player == null || pos == null || dur == null || dur <= 0L) {
                                    mode = GestureMode.IGNORED
                                    return true
                                }
                                seekStartPosMs = pos
                                seekDurationMs = dur
                                seekTargetMs = pos
                            }
                            gestureAnchorX = ev.x
                            gestureAnchorY = ev.y
                            mode = next
                        } else {
                            return true
                        }
                    }

                    when (mode) {
                        GestureMode.LONG_PRESS_SPEED -> {
                            handleLongPressSlide(view, act, ev.x)
                            return true
                        }
                        GestureMode.SEEK -> {
                            handleSeekMove(view, ev.x - gestureAnchorX)
                            return true
                        }
                        GestureMode.BRIGHTNESS -> {
                            handleBrightnessMove(view, act, gestureAnchorY - ev.y)
                            return true
                        }
                        GestureMode.VOLUME -> {
                            handleVolumeMove(view, act, gestureAnchorY - ev.y)
                            return true
                        }
                        else -> return false
                    }
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    val previousMode = mode
                    mode = GestureMode.IDLE

                    return when (previousMode) {
                        GestureMode.PENDING -> {
                            // Defer forwarding single-tap until double-tap window expires.
                            hasPendingSingleTap = true
                            pendingTapX = downX
                            pendingTapY = downY
                            pendingTapUpTimeMs = ev.eventTime
                            mainHandler.postDelayed(
                                singleTapConfirmRunnable,
                                GestureLogic.DOUBLE_TAP_TIMEOUT_MS
                            )
                            true
                        }
                        GestureMode.DOUBLE_TAP -> true
                        GestureMode.LONG_PRESS_SPEED -> {
                            val player = PlayerBridge.resolvePlayer(view, act)
                            PlayerBridge.restoreSpeedAfterTempBoost(player, baseSpeedBeforeLongPress)
                            hud.hideImmediate()
                            true
                        }
                        GestureMode.SEEK -> {
                            val player = PlayerBridge.resolvePlayer(view, act)
                            if (seekDurationMs > 0L) {
                                PlayerBridge.seekTo(player, seekTargetMs)
                            }
                            hud.hideDelayed(450L)
                            true
                        }
                        GestureMode.BRIGHTNESS, GestureMode.VOLUME -> {
                            hud.hideDelayed(450L)
                            true
                        }
                        else -> false
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    val wasConsuming = mode == GestureMode.PENDING ||
                        mode == GestureMode.DOUBLE_TAP ||
                        mode == GestureMode.LONG_PRESS_SPEED ||
                        mode == GestureMode.SEEK ||
                        mode == GestureMode.BRIGHTNESS ||
                        mode == GestureMode.VOLUME
                    cancelActiveGesture(restoreSpeed = true)
                    return wasConsuming
                }
            }
            return false
        }

        fun cancelActiveGesture(restoreSpeed: Boolean) {
            mainHandler.removeCallbacks(longPressRunnable)
            cancelPendingSingleTap()
            val prev = mode
            mode = GestureMode.IDLE
            if (restoreSpeed && prev == GestureMode.LONG_PRESS_SPEED) {
                val player = PlayerBridge.resolvePlayer(viewRef.get(), activityRef.get())
                PlayerBridge.restoreSpeedAfterTempBoost(player, baseSpeedBeforeLongPress)
            }
            hud.hideImmediate()
        }

        private fun cancelPendingSingleTap() {
            hasPendingSingleTap = false
            mainHandler.removeCallbacks(singleTapConfirmRunnable)
        }

        private fun dispatchSyntheticSingleTap(view: ViewGroup, x: Float, y: Float) {
            val downTime = SystemClock.uptimeMillis()
            val downEv = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
            val upEv = MotionEvent.obtain(downTime, downTime + 15L, MotionEvent.ACTION_UP, x, y, 0)
            isPassingSyntheticEvent = true
            try {
                view.dispatchTouchEvent(downEv)
                view.dispatchTouchEvent(upEv)
            } catch (_: Throwable) {
                // Ignore if host view throws on synthetic tap.
            } finally {
                isPassingSyntheticEvent = false
                downEv.recycle()
                upEv.recycle()
            }
        }

        private fun handleLongPressSlide(view: ViewGroup, act: Activity, currentX: Float) {
            val dxFromAnchor = currentX - longPressAnchorX
            val newSpeed = GestureLogic.computeLongPressSlideSpeed(
                initialBoostSpeed = longPressInitialSpeed,
                dxFromAnchorPx = dxFromAnchor,
                density = density,
            )
            if (abs(dxFromAnchor / density) > GestureLogic.LONG_PRESS_DEADZONE_DP) {
                hasSlidDuringLongPress = true
            }
            if (abs(newSpeed - currentTempSpeed) > 0.005f) {
                currentTempSpeed = newSpeed
                val player = PlayerBridge.resolvePlayer(view, act)
                PlayerBridge.setPlaybackSpeed(player, currentTempSpeed, isTemporary = true)
                runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
            hud.showLongPressSpeed(currentTempSpeed, baseSpeedBeforeLongPress, hasSlidDuringLongPress)
        }

        private fun handleSeekMove(view: ViewGroup, dx: Float) {
            val result = GestureLogic.computeSeekTarget(
                startPosMs = seekStartPosMs,
                durationMs = seekDurationMs,
                dxPx = dx,
                viewWidth = view.width,
            )
            seekTargetMs = result.targetMs
            hud.showSeek(
                targetMs = result.targetMs,
                durationMs = seekDurationMs,
                deltaMs = result.deltaMs,
                progressFraction = result.progressFraction,
            )
        }

        private fun handleBrightnessMove(view: ViewGroup, act: Activity, dyUp: Float) {
            val next = GestureLogic.computeBrightness(startBrightness, dyUp, view.height)
            runCatching {
                act.window?.let { window ->
                    val attrs = window.attributes
                    attrs.screenBrightness = next
                    window.attributes = attrs
                }
            }
            hud.showBrightness(next)
        }

        private fun handleVolumeMove(view: ViewGroup, act: Activity, dyUp: Float) {
            val result = GestureLogic.computeVolume(
                startVol = startVolume,
                minVol = minVolume,
                maxVol = maxVolume,
                dyUpPx = dyUp,
                viewHeight = view.height,
            )
            if (result.targetVolume != lastAppliedVolume) {
                lastAppliedVolume = result.targetVolume
                runCatching {
                    val am = act.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    am?.setStreamVolume(AudioManager.STREAM_MUSIC, result.targetVolume, 0)
                }
            }
            hud.showVolume(result.fraction)
        }

        private fun prepareBrightnessAndVolumeState(act: Activity) {
            val am = act.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            maxVolume = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
            minVolume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { am?.getStreamMinVolume(AudioManager.STREAM_MUSIC) ?: 0 }.getOrDefault(0)
            } else {
                0
            }
            startVolume = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            lastAppliedVolume = startVolume

            val lp = act.window?.attributes
            startBrightness = if (lp != null && lp.screenBrightness >= 0f) {
                lp.screenBrightness.coerceIn(GestureLogic.MIN_BRIGHTNESS, GestureLogic.MAX_BRIGHTNESS)
            } else {
                readSystemBrightnessNormalized(act)
            }
        }

        private fun readSystemBrightnessNormalized(act: Activity): Float {
            return runCatching {
                val maxResId = act.resources.getIdentifier(
                    "config_screenBrightnessSettingMaximum",
                    "integer",
                    "android"
                )
                val maxSetting = if (maxResId != 0) {
                    act.resources.getInteger(maxResId).coerceAtLeast(255)
                } else {
                    255
                }
                val raw = Settings.System.getInt(
                    act.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    maxSetting / 2
                )
                (raw.toFloat() / maxSetting.toFloat()).coerceIn(
                    GestureLogic.MIN_BRIGHTNESS,
                    GestureLogic.MAX_BRIGHTNESS
                )
            }.getOrDefault(0.5f)
        }

        /**
         * Returns true if the touch lands on a visible interactive control (button, seekbar,
         * skip intro chip, scrollable settings list, etc.) rather than the open video canvas.
         */
        private fun isTouchOnInteractiveControl(root: ViewGroup, x: Float, y: Float): Boolean {
            val rootW = root.width
            val rootH = root.height
            return hitTestsInteractiveChild(root, x, y, rootW, rootH, depth = 0)
        }

        private fun hitTestsInteractiveChild(
            group: ViewGroup,
            x: Float,
            y: Float,
            rootW: Int,
            rootH: Int,
            depth: Int,
        ): Boolean {
            if (depth > 14) return false
            for (i in group.childCount - 1 downTo 0) {
                val child = group.getChildAt(i) ?: continue
                if (child.visibility != View.VISIBLE || child.alpha <= 0.05f) continue

                val childX = x - child.left + group.scrollX - child.translationX
                val childY = y - child.top + group.scrollY - child.translationY
                if (childX < 0f || childY < 0f || childX >= child.width || childY >= child.height) {
                    continue
                }

                if (isDedicatedInteractiveWidget(child, rootW, rootH)) {
                    return true
                }
                if (child is ViewGroup) {
                    if (hitTestsInteractiveChild(child, childX, childY, rootW, rootH, depth + 1)) {
                        return true
                    }
                }
            }
            return false
        }

        private fun isDedicatedInteractiveWidget(view: View, rootW: Int, rootH: Int): Boolean {
            if (view is AbsSeekBar ||
                view is Button ||
                view is ImageButton ||
                view is CompoundButton ||
                view is EditText ||
                view is AbsListView ||
                view is ScrollView
            ) {
                return true
            }
            val clsName = view.javaClass.name
            if (clsName.contains("TimeBar", ignoreCase = true) ||
                clsName.contains("SeekBar", ignoreCase = true) ||
                clsName.contains("Scrubber", ignoreCase = true) ||
                clsName.contains("Slider", ignoreCase = true) ||
                clsName.contains("RecyclerView", ignoreCase = true) ||
                clsName.contains("NestedScrollView", ignoreCase = true) ||
                clsName.contains("BottomSheet", ignoreCase = true) ||
                clsName.contains("SkipButton", ignoreCase = true)
            ) {
                return true
            }

            // For ViewGroup containers (e.g. PlayerControls, center overlay wrapper, gradient bars),
            // only treat compact button-sized containers (<= 180dp x 72dp, such as skip pills or
            // icon wrappers) as interactive widgets. Larger containers must recurse into children
            // so empty space remains responsive to global double-tap resume even while paused.
            if (view is ViewGroup) {
                val maxBtnW = 180f * density
                val maxBtnH = 72f * density
                if (view.isClickable && view.width in 1..maxBtnW.toInt() && view.height in 1..maxBtnH.toInt()) {
                    return true
                }
                return false
            }

            // Leaf clickable views (ImageView icons, TextView chips, etc.) are interactive unless
            // they are large background scrims or tall left/right tap zones.
            val isLargeCanvasScrim = rootW > 0 && rootH > 0 &&
                view.height >= rootH * 0.45f && view.width >= rootW * 0.25f
            if (view.isClickable && !isLargeCanvasScrim) {
                return true
            }
            return false
        }
    }
}
