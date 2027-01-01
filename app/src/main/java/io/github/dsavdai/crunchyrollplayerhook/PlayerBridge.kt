package io.github.dsavdai.crunchyrollplayerhook

import android.app.Activity
import android.os.Handler
import android.os.Looper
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
 * tracking the user's base speed across native menu changes, and seeking.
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
    private var lastCapturedPlayer: WeakReference<Any> = WeakReference(null)

    @Volatile
    private var trackedBaseSpeed: Float = 1.0f

    @Volatile
    private var internalSpeedDepth: Int = 0

    @Volatile
    private var isTemporaryBoostActive: Boolean = false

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
     * Toggles play/pause on the active player instance.
     * Returns the new playing state (`true` = playing, `false` = paused), or `null` if unavailable.
     */
    fun togglePlayPause(player: Any?): Boolean? {
        if (player == null) return null
        val accessors = resolveAccessors(player.javaClass)
        val currentlyPlaying = readPlayWhenReadyOrPlaying(player, accessors) ?: return null
        val nextPlaying = !currentlyPlaying

        val apply: () -> Boolean = {
            applyPlayStateDirect(player, accessors, nextPlaying)
        }

        val looper = getApplicationLooper(player, accessors)
        if (looper != null && Looper.myLooper() != looper) {
            Handler(looper).post { apply() }
            return nextPlaying
        }
        return if (apply()) nextPlaying else null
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
        val primary = if (play) accessors.play else accessors.pause
        if (primary != null) {
            val ok = runCatching {
                primary.invoke(player)
                true
            }.onFailure { LogUtil.w("${primary.name}() failed", it) }.getOrDefault(false)
            if (ok) return true
        }
        val setter = accessors.setPlayWhenReady ?: return false
        return runCatching {
            setter.invoke(player, play)
            true
        }.onFailure { LogUtil.w("setPlayWhenReady($play) failed", it) }.getOrDefault(false)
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
            val isPlaying = findPublicMethod(target, "isPlaying")
                ?: findDeclaredMethodInHierarchy(target, "isPlaying")?.apply { isAccessible = true }
            val getPlayWhenReady = findPublicMethod(target, "getPlayWhenReady")
                ?: findDeclaredMethodInHierarchy(target, "getPlayWhenReady")?.apply { isAccessible = true }
            val play = findPublicMethod(target, "play")
                ?: findDeclaredMethodInHierarchy(target, "play")?.apply { isAccessible = true }
            val pause = findPublicMethod(target, "pause")
                ?: findDeclaredMethodInHierarchy(target, "pause")?.apply { isAccessible = true }
            val setPlayWhenReady = findPublicMethod(target, "setPlayWhenReady", Boolean::class.javaPrimitiveType!!)
                ?: findDeclaredMethodInHierarchy(target, "setPlayWhenReady", Boolean::class.javaPrimitiveType!!)
                    ?.apply { isAccessible = true }
            val getLooper = findPublicMethod(target, "getApplicationLooper")
                ?: findDeclaredMethodInHierarchy(target, "getApplicationLooper")?.apply { isAccessible = true }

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
