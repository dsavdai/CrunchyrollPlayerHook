package io.github.dsavdai.crunchyrollplayerhook

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * Thread-safe, R8-resilient bridge for interacting with Crunchyroll's Media3 / ExoPlayer instance.
 * Supports reading/setting playback speed (via setPlaybackSpeed or PlaybackParameters fallback),
 * tracking the user's base speed across native menu changes, toggling play/pause across R8 builds,
 * and seeking.
 */
internal object PlayerBridge {

    private data class PlayerAccessors(
        val setPlaybackSpeed: Method?,
        val getPlaybackParameters: Method?,
        val setPlaybackParameters: Method?,
        val parametersCtor: Constructor<*>?,
        val parametersSpeedField: Field?,
        val getCurrentPosition: Method?,
        val getDuration: Method?,
        val seekTo: Method?,
        val isPlaying: Method?,
        val getPlayWhenReady: Method?,
        val play: Method?,
        val pause: Method?,
        val setPlayWhenReady: Method?,
        val getApplicationLooper: Method?,
    )

    private val accessorCache = ConcurrentHashMap<Class<*>, PlayerAccessors>()
    private val hookedPlayerClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val speedListeners = CopyOnWriteArrayList<(Float) -> Unit>()

    @Volatile
    private var resolvedSetPlayWhenReadyName: String? = null

    @Volatile
    private var resolvedGetPlayWhenReadyName: String? = null

    @Volatile
    private var lastCapturedPlayer: WeakReference<Any> = WeakReference(null)

    @Volatile
    private var trackedBaseSpeed: Float = 1.0f

    @Volatile
    private var internalSpeedDepth: Int = 0

    @Volatile
    private var isTemporaryBoostActive: Boolean = false

    fun configure(targets: ResolvedTargets) {
        resolvedSetPlayWhenReadyName = targets.setPlayWhenReadyMethod
        resolvedGetPlayWhenReadyName = targets.getPlayWhenReadyMethod
        accessorCache.clear()
        LogUtil.i(
            "PlayerBridge configured: setPlayWhenReady=${targets.setPlayWhenReadyMethod}, " +
                "getPlayWhenReady=${targets.getPlayWhenReadyMethod}"
        )
    }

    fun addSpeedChangeListener(listener: (Float) -> Unit) {
        speedListeners.addIfAbsent(listener)
    }

    fun getTrackedBaseSpeed(): Float = trackedBaseSpeed

    fun registerPlayer(player: Any?) {
        if (player == null) return
        lastCapturedPlayer = WeakReference(player)
        ensurePlayerSpeedHooks(player)
        readLiveSpeedInternal(player)?.let { speed ->
            if (!isTemporaryBoostActive && speed in 0.2f..8.0f) {
                trackedBaseSpeed = speed
            }
        }
    }

    /**
     * Resolves the active Media3/ExoPlayer instance from the player view, activity view hierarchy,
     * or the last player captured via setPlayer hooks.
     */
    fun resolvePlayer(playerView: View?, activity: Activity?): Any? {
        extractPlayerFromView(playerView)?.let {
            registerPlayer(it)
            return it
        }
        val decor = activity?.window?.decorView
        if (decor != null) {
            findPlayerInTree(decor)?.let {
                registerPlayer(it)
                return it
            }
        }
        return lastCapturedPlayer.get()
    }

    /**
     * Returns the current playback speed from ExoPlayer (preferring live PlaybackParameters.speed),
     * falling back to [trackedBaseSpeed].
     */
    fun getCurrentSpeed(player: Any?): Float {
        if (player != null) {
            readLiveSpeedInternal(player)?.let { speed ->
                if (speed in 0.2f..8.0f) return speed
            }
        }
        return trackedBaseSpeed
    }

    /**
     * Sets playback speed on the ExoPlayer instance while preserving audio pitch (1.0f).
     * When [isTemporary] is false, updates [trackedBaseSpeed] and notifies speed listeners.
     */
    fun setPlaybackSpeed(player: Any?, speed: Float, isTemporary: Boolean): Boolean {
        val clamped = speed.coerceIn(0.25f, 8.0f)
        if (!isTemporary) {
            trackedBaseSpeed = clamped
            isTemporaryBoostActive = false
            notifySpeedListeners(clamped)
        } else {
            isTemporaryBoostActive = true
        }
        if (player == null) return false

        val accessors = resolveAccessors(player.javaClass)
        val action: () -> Boolean = {
            internalSpeedDepth++
            try {
                applySpeedDirect(player, accessors, clamped)
            } finally {
                internalSpeedDepth--
            }
        }

        val looper = getApplicationLooper(player, accessors)
        if (looper != null && Looper.myLooper() != looper) {
            Handler(looper).post { action() }
            return true
        }
        return action()
    }

    /**
     * Restores the base speed after a temporary long-press speed boost ends.
     */
    fun restoreSpeedAfterTempBoost(player: Any?, baseSpeed: Float): Boolean {
        isTemporaryBoostActive = false
        val clamped = baseSpeed.coerceIn(0.25f, 8.0f)
        trackedBaseSpeed = clamped
        notifySpeedListeners(clamped)
        if (player == null) return false

        val accessors = resolveAccessors(player.javaClass)
        val action: () -> Boolean = {
            internalSpeedDepth++
            try {
                applySpeedDirect(player, accessors, clamped)
            } finally {
                internalSpeedDepth--
            }
        }

        val looper = getApplicationLooper(player, accessors)
        if (looper != null && Looper.myLooper() != looper) {
            Handler(looper).post { action() }
            return true
        }
        return action()
    }

    /**
     * Toggles play/pause on the active player instance using:
     * 1. DexKit-resolved / Media3 `setPlayWhenReady(boolean)` & `play()`/`pause()` on ExoPlayer.
     * 2. Fallback: Crunchyroll's native Play/Pause button `performClick()`.
     * 3. Fallback: `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY / PAUSE)`.
     *
     * Returns the new playing state (`true` = playing, `false` = paused), or `null` if all tiers failed.
     */
    fun togglePlayPause(player: Any?, playerView: ViewGroup? = null, activity: Activity? = null): Boolean? {
        if (player != null) {
            val accessors = resolveAccessors(player.javaClass)
            val currentlyPlaying = readPlayWhenReadyOrPlaying(player, accessors)
            if (currentlyPlaying != null) {
                val nextPlaying = !currentlyPlaying
                val looper = getApplicationLooper(player, accessors)
                val applied = if (looper != null && Looper.myLooper() != looper) {
                    val hasCallable = accessors.setPlayWhenReady != null ||
                        (if (nextPlaying) accessors.play != null else accessors.pause != null)
                    if (hasCallable) {
                        Handler(looper).post { applyPlayStateDirect(player, accessors, nextPlaying) }
                        true
                    } else {
                        false
                    }
                } else {
                    applyPlayStateDirect(player, accessors, nextPlaying)
                }
                if (applied) {
                    return nextPlaying
                }
                // Direct ExoPlayer call unavailable (e.g. heavily obfuscated): try native button or media key.
                if (clickNativePlayPauseButton(playerView) || dispatchMediaPlayPause(activity, nextPlaying)) {
                    return nextPlaying
                }
                return null
            }
        }

        // Last resort when player state couldn't be read directly.
        if (clickNativePlayPauseButton(playerView)) {
            return null
        }
        return null
    }

    private fun readPlayWhenReadyOrPlaying(player: Any, accessors: PlayerAccessors): Boolean? {
        accessors.getPlayWhenReady?.let { m ->
            val v = runCatching { m.invoke(player) as? Boolean }.getOrNull()
            if (v != null) return v
        }
        accessors.isPlaying?.let { m ->
            val v = runCatching { m.invoke(player) as? Boolean }.getOrNull()
            if (v != null) return v
        }
        return null
    }

    private fun applyPlayStateDirect(player: Any, accessors: PlayerAccessors, play: Boolean): Boolean {
        // Prefer setPlayWhenReady(boolean) (resolved via DexKit from BasePlayer.pause())
        // because R8 often strips/renames play() while keeping pause().
        accessors.setPlayWhenReady?.let { setter ->
            val ok = runCatching {
                setter.invoke(player, play)
                true
            }.onFailure { LogUtil.w("${setter.name}($play) failed", it) }.getOrDefault(false)
            if (ok) return true
        }
        val direct = if (play) accessors.play else accessors.pause
        if (direct != null) {
            return runCatching {
                direct.invoke(player)
                true
            }.onFailure { LogUtil.w("${direct.name}() failed", it) }.getOrDefault(false)
        }
        return false
    }

    private fun clickNativePlayPauseButton(root: ViewGroup?): Boolean {
        if (root == null) return false
        val btn = findNativePlayPauseButton(root, depth = 0) ?: return false
        return runCatching {
            val clicked = btn.performClick()
            if (clicked) LogUtil.i("Toggled playback via native button ${btn.javaClass.simpleName}")
            clicked
        }.getOrDefault(false)
    }

    private fun findNativePlayPauseButton(group: ViewGroup, depth: Int): View? {
        if (depth > 14) return null
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i) ?: continue
            if (isLikelyNativePlayPauseButton(child)) {
                return child
            }
            if (child is ViewGroup) {
                findNativePlayPauseButton(child, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun isLikelyNativePlayPauseButton(view: View): Boolean {
        if (!view.isEnabled || !view.hasOnClickListeners()) return false
        val desc = view.contentDescription?.toString()?.trim()?.lowercase()
        if (desc == "play" || desc == "pause" || desc == "play / pause" ||
            desc == "play/pause" || desc == "播放" || desc == "暂停"
        ) {
            return true
        }
        if (view.id != View.NO_ID) {
            val entryName = runCatching { view.resources.getResourceEntryName(view.id) }
                .getOrNull()?.lowercase()
            if (entryName != null && (
                    entryName == "exo_play_pause" ||
                    entryName == "exo_play" ||
                    entryName == "exo_pause" ||
                    entryName.contains("play_pause") ||
                    entryName.contains("playpause") ||
                    entryName == "play_button" ||
                    entryName == "pause_button"
                )
            ) {
                return true
            }
        }
        return false
    }

    private fun dispatchMediaPlayPause(activity: Activity?, play: Boolean): Boolean {
        if (activity == null) return false
        return runCatching {
            val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val keyCode = if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0))
            LogUtil.i("Toggled playback via AudioManager media key=$keyCode")
            true
        }.getOrDefault(false)
    }

    fun getCurrentPosition(player: Any?): Long? {
        if (player == null) return null
        val method = resolveAccessors(player.javaClass).getCurrentPosition ?: return null
        return runCatching { (method.invoke(player) as? Number)?.toLong() }.getOrNull()
    }

    fun getDuration(player: Any?): Long? {
        if (player == null) return null
        val method = resolveAccessors(player.javaClass).getDuration ?: return null
        return runCatching {
            val dur = (method.invoke(player) as? Number)?.toLong() ?: return null
            if (dur <= 0L || dur == Long.MIN_VALUE + 1L) null else dur
        }.getOrNull()
    }

    fun seekTo(player: Any?, positionMs: Long): Boolean {
        if (player == null) return false
        val accessors = resolveAccessors(player.javaClass)
        val method = accessors.seekTo ?: return false
        val safePos = positionMs.coerceAtLeast(0L)
        val looper = getApplicationLooper(player, accessors)
        if (looper != null && Looper.myLooper() != looper) {
            Handler(looper).post {
                runCatching { method.invoke(player, safePos) }
                    .onFailure { LogUtil.w("seekTo failed on player looper", it) }
            }
            return true
        }
        return runCatching {
            method.invoke(player, safePos)
            true
        }.onFailure { LogUtil.w("seekTo failed", it) }.getOrDefault(false)
    }

    private fun applySpeedDirect(player: Any, accessors: PlayerAccessors, speed: Float): Boolean {
        // 1. Prefer setPlaybackSpeed(float) on public BasePlayer / Player interface.
        accessors.setPlaybackSpeed?.let { method ->
            val ok = runCatching {
                method.invoke(player, speed)
                true
            }.onFailure { LogUtil.w("setPlaybackSpeed failed on ${player.javaClass.name}", it) }
                .getOrDefault(false)
            if (ok) return true
        }

        // 2. Fallback: construct PlaybackParameters(speed, 1.0f) and call setPlaybackParameters.
        val ctor = accessors.parametersCtor
        val setter = accessors.setPlaybackParameters
        if (ctor != null && setter != null) {
            return runCatching {
                val params = ctor.newInstance(speed, 1.0f)
                setter.invoke(player, params)
                true
            }.onFailure { LogUtil.w("setPlaybackParameters failed on ${player.javaClass.name}", it) }
                .getOrDefault(false)
        }
        return false
    }

    private fun readLiveSpeedInternal(player: Any): Float? {
        val accessors = resolveAccessors(player.javaClass)
        val getter = accessors.getPlaybackParameters ?: return null
        val speedField = accessors.parametersSpeedField ?: return null
        return runCatching {
            val params = getter.invoke(player) ?: return null
            val speed = speedField.getFloat(params)
            if (speed.isFinite() && speed > 0f) speed else null
        }.getOrNull()
    }

    private fun ensurePlayerSpeedHooks(player: Any) {
        val cls = player.javaClass
        if (!hookedPlayerClasses.add(cls)) return

        val accessors = resolveAccessors(cls)
        // Hook concrete setPlaybackSpeed(float) so native speed-menu updates stay synced.
        runCatching {
            val concreteSpeedMethod = findDeclaredMethodInHierarchy(
                cls,
                "setPlaybackSpeed",
                Float::class.javaPrimitiveType!!
            )
            if (concreteSpeedMethod != null) {
                XposedBridge.hookMethod(concreteSpeedMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (internalSpeedDepth > 0 || isTemporaryBoostActive) return
                        val s = param.args.firstOrNull() as? Float ?: return
                        if (s in 0.2f..8.0f && abs(s - trackedBaseSpeed) > 0.005f) {
                            trackedBaseSpeed = s
                            notifySpeedListeners(s)
                        }
                    }
                })
            }
        }

        // Hook concrete setPlaybackParameters(PlaybackParameters) as well.
        val paramsSetter = accessors.setPlaybackParameters
        val speedField = accessors.parametersSpeedField
        if (paramsSetter != null && speedField != null) {
            runCatching {
                val paramType = paramsSetter.parameterTypes.firstOrNull() ?: return@runCatching
                val concreteParamsMethod = findDeclaredMethodInHierarchy(cls, paramsSetter.name, paramType)
                    ?: return@runCatching
                XposedBridge.hookMethod(concreteParamsMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (internalSpeedDepth > 0 || isTemporaryBoostActive) return
                        val paramsObj = param.args.firstOrNull() ?: return
                        val s = runCatching { speedField.getFloat(paramsObj) }.getOrNull() ?: return
                        if (s in 0.2f..8.0f && abs(s - trackedBaseSpeed) > 0.005f) {
                            trackedBaseSpeed = s
                            notifySpeedListeners(s)
                        }
                    }
                })
            }
        }
    }

    private fun notifySpeedListeners(speed: Float) {
        for (listener in speedListeners) {
            runCatching { listener(speed) }
        }
    }

    private fun extractPlayerFromView(view: View?): Any? {
        if (view == null) return null
        // 1. Standard Media3 / ExoPlayer PlayerView.getPlayer()
        runCatching {
            val getter = findPublicMethod(view.javaClass, "getPlayer")
            val result = getter?.invoke(view)
            if (result != null) return result
        }
        // 2. Fallback: inspect fields in PlayerView hierarchy for a Player-shaped object.
        var c: Class<*>? = view.javaClass
        while (c != null && c != View::class.java && c != Any::class.java) {
            for (field in c.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val typeName = field.type.name
                if (typeName.contains("media3", ignoreCase = true) ||
                    typeName.contains("exoplayer", ignoreCase = true)
                ) {
                    val value = runCatching {
                        field.isAccessible = true
                        field.get(view)
                    }.getOrNull()
                    if (value != null && looksLikePlayer(value.javaClass)) {
                        return value
                    }
                }
            }
            c = c.superclass
        }
        return null
    }

    private fun findPlayerInTree(view: View): Any? {
        extractPlayerFromView(view)?.let { return it }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findPlayerInTree(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun looksLikePlayer(cls: Class<*>): Boolean {
        val acc = resolveAccessors(cls)
        return acc.setPlaybackSpeed != null || acc.setPlaybackParameters != null
    }

    private fun getApplicationLooper(player: Any, accessors: PlayerAccessors): Looper? {
        val method = accessors.getApplicationLooper ?: return null
        return runCatching { method.invoke(player) as? Looper }.getOrNull()
    }

    private fun resolveAccessors(cls: Class<*>): PlayerAccessors {
        return accessorCache.computeIfAbsent(cls) { target ->
            val setSpeed = findPublicMethod(target, "setPlaybackSpeed", Float::class.javaPrimitiveType!!)
                ?: findDeclaredMethodInHierarchy(target, "setPlaybackSpeed", Float::class.javaPrimitiveType!!)
                    ?.apply { isAccessible = true }

            val paramsTriple = resolvePlaybackParametersTriple(target)
            val getPos = findPublicMethod(target, "getCurrentPosition")
                ?: findDeclaredMethodInHierarchy(target, "getCurrentPosition")?.apply { isAccessible = true }
            val getDur = findPublicMethod(target, "getDuration")
                ?: findDeclaredMethodInHierarchy(target, "getDuration")?.apply { isAccessible = true }
            val seekTo = findPublicMethod(target, "seekTo", Long::class.javaPrimitiveType!!)
                ?: findDeclaredMethodInHierarchy(target, "seekTo", Long::class.javaPrimitiveType!!)
                    ?.apply { isAccessible = true }
            val isPlaying = findMethodByNames(
                target,
                listOf("isPlaying"),
                expectedReturnType = Boolean::class.javaPrimitiveType!!
            )
            val getPlayWhenReady = findMethodByNames(
                target,
                listOfNotNull(resolvedGetPlayWhenReadyName, "getPlayWhenReady") +
                    if (isPlaying == null) listOf("e2", "p2", "l2", "f2", "i3", "L") else emptyList(),
                expectedReturnType = Boolean::class.javaPrimitiveType!!
            )
            val play = findMethodByNames(
                target,
                listOf("play"),
                expectedReturnType = Void.TYPE
            )
            val pause = findMethodByNames(
                target,
                listOf("pause"),
                expectedReturnType = Void.TYPE
            )
            val setPlayWhenReady = findMethodByNames(
                target,
                listOfNotNull(resolvedSetPlayWhenReadyName, "setPlayWhenReady", "M2", "L2"),
                Boolean::class.javaPrimitiveType!!,
                expectedReturnType = Void.TYPE
            )
            val getLooper = findPublicMethod(target, "getApplicationLooper")
                ?: findDeclaredMethodInHierarchy(target, "getApplicationLooper")?.apply { isAccessible = true }

            LogUtil.i(
                "Resolved accessors for ${target.name}: " +
                    "isPlaying=${isPlaying?.name}, getPlayWhenReady=${getPlayWhenReady?.name}, " +
                    "play=${play?.name}, pause=${pause?.name}, setPlayWhenReady=${setPlayWhenReady?.name}"
            )

            PlayerAccessors(
                setPlaybackSpeed = setSpeed,
                getPlaybackParameters = paramsTriple?.first,
                setPlaybackParameters = paramsTriple?.second,
                parametersCtor = paramsTriple?.third?.first,
                parametersSpeedField = paramsTriple?.third?.second,
                getCurrentPosition = getPos,
                getDuration = getDur,
                seekTo = seekTo,
                isPlaying = isPlaying,
                getPlayWhenReady = getPlayWhenReady,
                play = play,
                pause = pause,
                setPlayWhenReady = setPlayWhenReady,
                getApplicationLooper = getLooper,
            )
        }
    }

    private fun findMethodByNames(
        target: Class<*>,
        names: List<String>,
        vararg params: Class<*>,
        expectedReturnType: Class<*>? = null,
    ): Method? {
        for (name in names.distinct()) {
            val pub = findPublicMethod(target, name, *params)
            if (pub != null && (expectedReturnType == null || pub.returnType == expectedReturnType)) {
                return pub
            }
            val decl = findDeclaredMethodInHierarchy(target, name, *params)
            if (decl != null && (expectedReturnType == null || decl.returnType == expectedReturnType)) {
                decl.isAccessible = true
                return decl
            }
        }
        return null
    }

    /**
     * Finds (getPlaybackParameters, setPlaybackParameters, (PlaybackParameters(float, float) ctor, speed field))
     * purely by structural shape so it survives R8 renaming of Media3 Player / PlaybackParameters.
     */
    private fun resolvePlaybackParametersTriple(
        playerClass: Class<*>
    ): Triple<Method, Method, Pair<Constructor<*>, Field>>? {
        for (owner in publicHierarchyTypes(playerClass)) {
            for (getter in owner.methods) {
                if (getter.parameterTypes.isNotEmpty()) continue
                val candidate = getter.returnType
                if (candidate.isPrimitive || candidate.isInterface) continue
                if (!Modifier.isPublic(candidate.modifiers)) continue

                val ctor = runCatching {
                    candidate.getConstructor(
                        Float::class.javaPrimitiveType,
                        Float::class.javaPrimitiveType
                    )
                }.getOrNull() ?: continue

                val floatFields = candidate.fields.filter {
                    it.type == Float::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers)
                }
                if (floatFields.size < 2) continue

                val speedField = floatFields.firstOrNull { it.name == "speed" } ?: floatFields.first()
                speedField.isAccessible = true

                val setter = owner.methods.firstOrNull { m ->
                    m.returnType == Void.TYPE &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == candidate &&
                        Modifier.isPublic(m.declaringClass.modifiers)
                } ?: continue

                return Triple(getter, setter, ctor to speedField)
            }
        }
        return null
    }

    private fun publicHierarchyTypes(start: Class<*>): List<Class<*>> {
        val result = ArrayList<Class<*>>()
        val visited = HashSet<Class<*>>()
        var c: Class<*>? = start
        while (c != null && c != Any::class.java) {
            if (Modifier.isPublic(c.modifiers) && visited.add(c)) {
                result.add(c)
            }
            for (iface in c.interfaces) {
                if (Modifier.isPublic(iface.modifiers) && visited.add(iface)) {
                    result.add(iface)
                }
            }
            c = c.superclass
        }
        return result
    }

    private fun findPublicMethod(target: Class<*>, name: String, vararg params: Class<*>): Method? {
        for (owner in publicHierarchyTypes(target)) {
            val found = runCatching { owner.getMethod(name, *params) }.getOrNull()
            if (found != null && Modifier.isPublic(found.declaringClass.modifiers)) {
                return found
            }
        }
        return null
    }

    private fun findDeclaredMethodInHierarchy(
        target: Class<*>,
        name: String,
        vararg params: Class<*>
    ): Method? {
        var c: Class<*>? = target
        while (c != null && c != Any::class.java) {
            val found = runCatching { c.getDeclaredMethod(name, *params) }.getOrNull()
            if (found != null) return found
            c = c.superclass
        }
        return null
    }
}
