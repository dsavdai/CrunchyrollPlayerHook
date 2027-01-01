package io.github.dsavdai.crunchyrollplayerhook

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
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
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unlocks Crunchyroll's native playback-speed menu and expands its selectable options
 * to include 1.25x, 1.5x, 1.75x, and 2.0x alongside the built-in slower speeds.
 *
 * Also provides an automatic fallback speed chip on the player view ONLY if Crunchyroll's
 * native speed menu classes were not resolved (e.g., on a heavily refactored future release).
 */
internal object SpeedHook {

    private const val FALLBACK_CHIP_TAG = "cr_hook_fallback_speed_chip"
    private const val BRAND_ORANGE = 0xFFF47521.toInt()
    private const val CHIP_IDLE_MS = 2800L

    private val nativeSpeedHooksInstalled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        val flagHooked = hookPlaybackSpeedConfig(classLoader, targets.playbackSpeedConfigClass)
        val vmHooked = hookSpeedViewModels(classLoader, targets.speedViewModelClasses)
        if (vmHooked) {
            nativeSpeedHooksInstalled.set(true)
        }
        LogUtil.i("SpeedHook installed: flagHooked=$flagHooked, vmHooked=$vmHooked")
    }

    fun isNativeMenuHookActive(): Boolean = nativeSpeedHooksInstalled.get()

    private fun hookPlaybackSpeedConfig(classLoader: ClassLoader, className: String?): Boolean {
        if (className.isNullOrBlank()) {
            LogUtil.w("PlaybackSpeedConfigurationImpl class not resolved")
            return false
        }
        return runCatching {
            val clazz = XposedHelpers.findClass(className, classLoader)
            val flagMethods = DexResolver.findBooleanFlagMethods(clazz)
            if (flagMethods.isEmpty()) {
                LogUtil.w("No boolean flag getters found on $className")
                return false
            }
            for (method in flagMethods) {
                XposedBridge.hookMethod(method, XC_MethodReplacement.returnConstant(true))
                LogUtil.i("Hooked speed feature flag ${clazz.name}.${method.name}() -> true")
            }
            true
        }.onFailure { LogUtil.e("Failed to hook PlaybackSpeedConfigurationImpl ($className)", it) }
            .getOrDefault(false)
    }

    private fun hookSpeedViewModels(classLoader: ClassLoader, classNames: List<String>): Boolean {
        if (classNames.isEmpty()) {
            LogUtil.w("No candidate PlayerSettingsViewModel classes resolved for speed list")
            return false
        }
        var hookedCount = 0
        for (className in classNames) {
            runCatching {
                val clazz = XposedHelpers.findClass(className, classLoader)
                XposedBridge.hookAllConstructors(clazz, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val instance = param.thisObject ?: return
                        replaceSpeedListInInstance(instance)
                    }
                })
                hookedCount++
                LogUtil.i("Hooked speed ViewModel candidate constructors on $className")
            }.onFailure { LogUtil.w("Failed to hook speed ViewModel candidate $className", it) }
        }
        return hookedCount > 0
    }

    /**
     * Walks fields of a constructed ViewModel instance and expands any direct List<Float>,
     * LiveData/MutableLiveData<List<Float>>, or StateFlow<List<Float>> matching Crunchyroll's
     * default playback-speed table.
     */
    private fun replaceSpeedListInInstance(instance: Any): Boolean {
        var replaced = false
        var cls: Class<*>? = instance.javaClass
        while (cls != null && cls != Any::class.java) {
            for (field in cls.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val value = runCatching {
                    field.isAccessible = true
                    field.get(instance)
                }.getOrNull() ?: continue

                // Case 1: Direct List<Float> field on the ViewModel.
                if (value is List<*> && SpeedListTransform.isExpandableSpeedList(value)) {
                    @Suppress("UNCHECKED_CAST")
                    val expanded = SpeedListTransform.expandSpeedList(value as List<Float>)
                    if (runCatching { field.set(instance, expanded); true }.getOrDefault(false)) {
                        LogUtil.i("Expanded direct speed list on ${cls.name}.${field.name} -> $expanded")
                        replaced = true
                    }
                    continue
                }

                // Case 2: LiveData / MutableLiveData / StateFlow / wrapper holding the List<Float>.
                if (tryExpandInsideHolder(value, "${cls.name}.${field.name}")) {
                    replaced = true
                }
            }
            cls = cls.superclass
        }
        return replaced
    }

    private fun tryExpandInsideHolder(holder: Any, debugPath: String): Boolean {
        val holderClass = holder.javaClass
        val name = holderClass.name
        // Skip obvious primitive wrappers, Android views, collections, and strings.
        if (name.startsWith("java.lang.") || holder is View || holder is Context) return false

        // 2a. Walk declared fields of holder and its superclasses (e.g., LiveData.mData).
        var replacedField = false
        var c: Class<*>? = holderClass
        while (c != null && c != Any::class.java) {
            for (f: Field in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                val inner = runCatching {
                    f.isAccessible = true
                    f.get(holder)
                }.getOrNull()
                if (inner is List<*> && SpeedListTransform.isExpandableSpeedList(inner)) {
                    @Suppress("UNCHECKED_CAST")
                    val expanded = SpeedListTransform.expandSpeedList(inner as List<Float>)
                    val ok = runCatching {
                        f.set(holder, expanded)
                        true
                    }.getOrDefault(false)
                    if (ok) {
                        LogUtil.i("Expanded holder field $debugPath (${c.name}.${f.name}) -> $expanded")
                        replacedField = true
                    }
                }
            }
            c = c.superclass
        }
        if (replacedField) return true

        // 2b. Check MutableStateFlow / LiveData getter + setter (setValue / postValue).
        val currentList = readListFromGetter(holder) ?: return false
        if (!SpeedListTransform.isExpandableSpeedList(currentList)) return false

        @Suppress("UNCHECKED_CAST")
        val expanded = SpeedListTransform.expandSpeedList(currentList as List<Float>)
        for (setterName in listOf("setValue", "postValue")) {
            val invoked = runCatching {
                val setter = holderClass.methods.firstOrNull {
                    it.name == setterName && it.parameterTypes.size == 1
                } ?: return@runCatching false
                setter.invoke(holder, expanded)
                true
            }.getOrDefault(false)
            if (invoked) {
                LogUtil.i("Expanded holder via $debugPath.$setterName() -> $expanded")
                return true
            }
        }
        return false
    }

    private fun readListFromGetter(holder: Any): List<*>? {
        for (method in holder.javaClass.methods) {
            if (method.parameterTypes.isNotEmpty()) continue
            if (Modifier.isStatic(method.modifiers)) continue
            if (method.name == "getValue" || method.name.length == 1) {
                val res = runCatching { method.invoke(holder) }.getOrNull()
                if (res is List<*>) return res
            }
        }
        return null
    }

    /**
     * Fallback speed selector chip attached to the player view ONLY when the native speed menu
     * hooks could not be installed. Ensures the user can always pick 1.25x..2.0x even if a
     * future Crunchyroll release rewrites its settings ViewModel completely.
     */
    fun attachFallbackSpeedChipIfNeeded(
        activity: Activity,
        playerView: ViewGroup,
        playerProvider: () -> Any?,
    ) {
        if (nativeSpeedHooksInstalled.get()) return
        if (playerView.findViewWithTag<View>(FALLBACK_CHIP_TAG) != null) return

        playerView.post {
            if (nativeSpeedHooksInstalled.get()) return@post
            if (playerView.findViewWithTag<View>(FALLBACK_CHIP_TAG) != null) return@post

            val ctx = playerView.context
            val chip = TextView(ctx).apply {
                tag = FALLBACK_CHIP_TAG
                text = SpeedListTransform.formatSpeed(PlayerBridge.getTrackedBaseSpeed())
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 12f), dp(ctx, 5f), dp(ctx, 12f), dp(ctx, 5f))
                elevation = dp(ctx, 12f).toFloat()
                background = GradientDrawable().apply {
                    setColor(0x99000000.toInt())
                    cornerRadius = dp(ctx, 16f).toFloat()
                    setStroke(dp(ctx, 1f), 0x44FFFFFF)
                }
            }

            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply {
                topMargin = dp(ctx, 14f)
            }

            val dimRunnable = Runnable {
                chip.animate().alpha(0.28f).setDuration(260L).start()
            }
            val wakeChip = {
                chip.animate().cancel()
                chip.alpha = 1f
                mainHandler.removeCallbacks(dimRunnable)
                mainHandler.postDelayed(dimRunnable, CHIP_IDLE_MS)
            }

            val chipRef = java.lang.ref.WeakReference(chip)
            val actRef = java.lang.ref.WeakReference(activity)
            PlayerBridge.addSpeedChangeListener { newSpeed ->
                val targetChip = chipRef.get() ?: return@addSpeedChangeListener
                mainHandler.post {
                    targetChip.text = SpeedListTransform.formatSpeed(newSpeed)
                }
            }

            chip.setOnClickListener {
                wakeChip()
                val act = actRef.get() ?: return@setOnClickListener
                showSpeedPickerDialog(act, playerProvider) { selected ->
                    chipRef.get()?.text = SpeedListTransform.formatSpeed(selected)
                }
            }

            runCatching {
                playerView.addView(chip, lp)
                mainHandler.postDelayed(dimRunnable, CHIP_IDLE_MS)
            }.onFailure { LogUtil.w("Failed to attach fallback speed chip", it) }
        }
    }

    private fun showSpeedPickerDialog(
        activity: Activity,
        playerProvider: () -> Any?,
        onSelected: (Float) -> Unit,
    ) {
        runCatching {
            val current = PlayerBridge.getCurrentSpeed(playerProvider())
            val speeds = SpeedListTransform.REQUIRED_SPEEDS
            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF1A1A1E.toInt())
                setPadding(dp(activity, 12f), dp(activity, 14f), dp(activity, 12f), dp(activity, 14f))
            }

            val title = TextView(activity).apply {
                text = "播放倍速"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(dp(activity, 12f), dp(activity, 4f), dp(activity, 12f), dp(activity, 10f))
            }
            container.addView(title)

            lateinit var dialog: AlertDialog
            for (spd in speeds) {
                val isSelected = kotlin.math.abs(spd - current) < 0.02f
                val row = TextView(activity).apply {
                    text = if (isSelected) "●  ${SpeedListTransform.formatSpeed(spd)}" else "    ${SpeedListTransform.formatSpeed(spd)}"
                    setTextColor(if (isSelected) BRAND_ORANGE else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setPadding(dp(activity, 14f), dp(activity, 11f), dp(activity, 14f), dp(activity, 11f))
                    setOnClickListener {
                        PlayerBridge.setPlaybackSpeed(playerProvider(), spd, isTemporary = false)
                        onSelected(spd)
                        dialog.dismiss()
                    }
                }
                container.addView(row)
            }

            dialog = AlertDialog.Builder(activity)
                .setView(container)
                .create()
            dialog.show()
        }.onFailure { LogUtil.w("Failed to show fallback speed picker dialog", it) }
    }

    private fun dp(ctx: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics).toInt()
}
