package io.github.dsavdai.crunchyrollplayerhook

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.DynamicDrawableSpan
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Installs full-app Simplified Chinese localization hooks across:
 * 1. Android Resources (XML layouts, Menus, Dialogs, Snackbars, Compose stringResource()).
 * 2. Android TextView.setText / setHint — including Spanned/SpannableString texts used on
 *    ShowPageActivity & WatchScreenActivity (preserving font/color spans and trailing
 *    ClickableSpan such as CollapsibleTextView's "More" / "Less" toggle), plus async online
 *    translation with disk caching for anime synopses, episode descriptions, and detail titles.
 * 3. Jetpack Compose AnnotatedString & AndroidParagraphIntrinsics (resolved via DexKit so it
 *    survives R8 obfuscation).
 */
internal object LocalizationHook {

    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingViewOriginals = Collections.synchronizedMap(WeakHashMap<TextView, String>())
    private val isApplyingInternalText = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private data class SplitSpannedText(
        val bodyText: String,
        val trailingLinkText: String?,
        val trailingClickSpan: ClickableSpan?,
        val trailingLinkStart: Int,
        val sourceSpanned: Spanned?,
    )

    fun install(classLoader: ClassLoader, targets: ResolvedTargets) {
        if (!installed.compareAndSet(false, true)) return

        hookResources()
        hookTextView()
        hookDetailActivitySweep()
        hookComposeText(classLoader, targets)
        LogUtil.i("Simplified Chinese UI & synopsis localization hooks installed")
    }

    private fun hookResources() {
        val resourceHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val resId = param.args.firstOrNull() as? Int ?: return
                // Skip Android system framework resources (package 0x01).
                if ((resId ushr 24) == 0x01) return

                val result = param.result as? CharSequence ?: return
                if (hasInlineDrawableSpan(result)) return

                ZhLocalizationDict.translate(result)?.let { translated ->
                    param.result = rebuildWithFullRangeSpans(result, translated)
                }
            }
        }

        val methods = listOf(
            "getText" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!),
            "getText" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, CharSequence::class.java),
            "getString" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!),
            "getString" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Array<Any>::class.java),
            "getQuantityText" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
            "getQuantityString" to arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
            "getQuantityString" to arrayOf<Class<*>>(
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Array<Any>::class.java,
            ),
        )

        for ((name, params) in methods) {
            runCatching {
                XposedHelpers.findAndHookMethod(Resources::class.java, name, *params, resourceHook)
            }.onFailure {
                LogUtil.w("Failed to hook Resources.$name", it)
            }
        }
    }

    private fun hookTextView() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                TextView::class.java,
                "setText",
                CharSequence::class.java,
                TextView.BufferType::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isApplyingInternalText.get() == true) return
                        val tv = param.thisObject as? TextView ?: return
                        if (tv is EditText) return
                        if (isInsidePlayerHudOrVideoSurface(tv)) return

                        val text = param.args.firstOrNull() as? CharSequence ?: return
                        if (text.isEmpty() || hasInlineDrawableSpan(text)) return

                        val replaced = processTextForView(tv, text)
                        if (replaced != null) {
                            param.args[0] = replaced
                        }
                    }
                }
            )
        }.onFailure { LogUtil.w("Failed to hook TextView.setText", it) }

        runCatching {
            XposedHelpers.findAndHookMethod(
                TextView::class.java,
                "setHint",
                CharSequence::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val hint = param.args.firstOrNull() as? CharSequence ?: return
                        if (hint.isEmpty() || hasInlineDrawableSpan(hint)) return
                        ZhLocalizationDict.translate(hint)?.let { translated ->
                            param.args[0] = rebuildWithFullRangeSpans(hint, translated)
                        }
                    }
                }
            )
        }.onFailure { LogUtil.w("Failed to hook TextView.setHint", it) }
    }

    /**
     * Sweeps ShowPageActivity / WatchScreenActivity TextViews after layout binds so custom
     * views like CollapsibleTextView (which may build or update SpannableStringBuilder after
     * measurement) always receive translated UI labels and synopses.
     */
    @Volatile
    private var currentActivityIsDetail = false

    private fun hookDetailActivitySweep() {
        runCatching {
            XposedBridge.hookAllMethods(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    val isDetail = isDetailActivityName(act.javaClass.name)
                    currentActivityIsDetail = isDetail
                    if (!isDetail) return

                    val actRef = WeakReference(act)
                    for (delayMs in longArrayOf(350L, 1100L, 2400L)) {
                        mainHandler.postDelayed({
                            val a = actRef.get() ?: return@postDelayed
                            if (a.isFinishing || a.isDestroyed) return@postDelayed
                            val decor = a.window?.decorView ?: return@postDelayed
                            sweepViewTreeForTranslation(decor)
                        }, delayMs)
                    }
                }
            })
        }.onFailure { LogUtil.w("Failed to install detail activity sweep hook", it) }
    }

    private fun sweepViewTreeForTranslation(view: View) {
        if (view is TextView && view !is EditText && !isInsidePlayerHudOrVideoSurface(view)) {
            val current = view.text
            if (!current.isNullOrEmpty() && !hasInlineDrawableSpan(current)) {
                val replaced = processTextForView(view, current)
                if (replaced != null && replaced.toString() != current.toString()) {
                    applyTranslatedTextSafely(view, replaced)
                }
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                sweepViewTreeForTranslation(view.getChildAt(i))
            }
        }
    }

    /**
     * Synchronous fast path (offline dictionary -> translation cache) + async online fallback
     * for Show Detail synopses, episode descriptions, and multi-word detail text.
     */
    private fun processTextForView(tv: TextView, source: CharSequence): CharSequence? {
        val split = splitTrailingClickableSpan(source)
        val rawBody = split.bodyText

        // 1. Offline dictionary (0ms)
        ZhLocalizationDict.translate(rawBody)?.let { translatedBody ->
            pendingViewOriginals.remove(tv)
            return reassembleText(split, translatedBody)
        }

        // 2. Disk/memory cache from previous online translations (0ms)
        val trimmedBody = rawBody.trim()
        OnlineTranslator.getCached(trimmedBody)?.let { cachedBody ->
            pendingViewOriginals.remove(tv)
            val preserved = ZhLocalizationDict.preserveOuterWhitespace(rawBody, trimmedBody, cachedBody)
            return reassembleText(split, preserved)
        }

        // 3. Async online translation for synopses & dynamic detail content
        val isDetail = isViewInDetailScreen(tv)
        if (ZhLocalizationDict.isEligibleForOnlineTranslation(rawBody, isDetailScreen = isDetail)) {
            val originalFull = source.toString()
            pendingViewOriginals[tv] = originalFull
            val tvRef = WeakReference(tv)
            OnlineTranslator.translateAsync(trimmedBody) { translatedBody ->
                val targetView = tvRef.get() ?: return@translateAsync
                if (!targetView.isAttachedToWindow) return@translateAsync
                // Guard against RecyclerView item recycling overwriting another row's text.
                if (pendingViewOriginals[targetView] != originalFull) return@translateAsync
                if (targetView.text?.toString() != originalFull) return@translateAsync

                pendingViewOriginals.remove(targetView)
                val preserved = ZhLocalizationDict.preserveOuterWhitespace(rawBody, trimmedBody, translatedBody)
                val rebuilt = reassembleText(split, preserved)
                applyTranslatedTextSafely(targetView, rebuilt)
            }
        } else {
            pendingViewOriginals.remove(tv)
        }
        return null
    }

    private fun applyTranslatedTextSafely(tv: TextView, text: CharSequence) {
        isApplyingInternalText.set(true)
        try {
            tv.text = text
        } catch (_: Throwable) {
            // Never crash host UI on exotic custom TextView implementations.
        } finally {
            isApplyingInternalText.set(false)
        }
    }

    private fun hookComposeText(classLoader: ClassLoader, targets: ResolvedTargets) {
        val candidates = linkedSetOf(
            "androidx.compose.ui.text.AnnotatedString",
            "androidx.compose.ui.text.platform.AndroidParagraphIntrinsics",
        )
        targets.composeAnnotatedStringClass?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
        targets.composeParagraphIntrinsicsClass?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }

        for (className in candidates) {
            val clazz = runCatching { XposedHelpers.findClass(className, classLoader) }.getOrNull()
                ?: continue
            var hooked = 0
            for (ctor in clazz.declaredConstructors) {
                val params = ctor.parameterTypes
                if (params.isEmpty() || params[0] != String::class.java) continue
                runCatching {
                    XposedBridge.hookMethod(ctor, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val text = param.args.firstOrNull() as? String ?: return
                            // Only rewrite when span/paragraph/placeholder lists are empty so
                            // changing string length can never violate Compose range bounds.
                            for (i in 1 until param.args.size) {
                                val arg = param.args[i]
                                if (arg is List<*> && arg.isNotEmpty()) return
                            }

                            val translated = ZhLocalizationDict.translate(text)
                                ?: OnlineTranslator.getCached(text.trim())?.let { cached ->
                                    ZhLocalizationDict.preserveOuterWhitespace(text, text.trim(), cached)
                                }
                            if (translated != null) {
                                param.args[0] = translated
                            } else if (ZhLocalizationDict.isEligibleForOnlineTranslation(
                                    text,
                                    isDetailScreen = currentActivityIsDetail
                                )
                            ) {
                                OnlineTranslator.prefetch(text)
                            }
                        }
                    })
                    hooked++
                }
            }
            if (hooked > 0) {
                LogUtil.i("Hooked $hooked Compose text constructor(s) on $className")
            }
        }
    }

    /**
     * Detects a trailing ClickableSpan (e.g., CollapsibleTextView's "... More" / "Show More" / "Less")
     * so we can translate the synopsis body and link text independently while keeping the exact
     * native click handler intact.
     */
    private fun splitTrailingClickableSpan(cs: CharSequence): SplitSpannedText {
        if (cs !is Spanned) {
            return SplitSpannedText(cs.toString(), null, null, -1, null)
        }
        val clicks = runCatching { cs.getSpans(0, cs.length, ClickableSpan::class.java) }.getOrNull()
        if (clicks != null && clicks.size == 1) {
            val span = clicks[0]
            val start = cs.getSpanStart(span)
            val end = cs.getSpanEnd(span)
            if (start > 0 && end >= cs.length - 2 && (end - start) <= 24) {
                val body = cs.subSequence(0, start).toString()
                val link = cs.subSequence(start, end).toString()
                return SplitSpannedText(body, link, span, start, cs)
            }
        }
        return SplitSpannedText(cs.toString(), null, null, -1, cs)
    }

    private fun reassembleText(split: SplitSpannedText, translatedBody: String): CharSequence {
        val linkText = split.trailingLinkText
        val clickSpan = split.trailingClickSpan
        val sourceSpanned = split.sourceSpanned

        if (linkText != null && clickSpan != null && sourceSpanned != null) {
            val translatedLink = ZhLocalizationDict.translate(linkText) ?: linkText
            val combined = translatedBody + translatedLink
            val out = SpannableString(combined)
            copyFullRangeStyleSpans(sourceSpanned, out, translatedBody.length)

            val linkStart = translatedBody.length
            val linkEnd = combined.length
            val flags = sourceSpanned.getSpanFlags(clickSpan)
            out.setSpan(clickSpan, linkStart, linkEnd, flags)

            // Copy non-clickable style spans that applied to the trailing link (e.g. orange color/bold).
            val linkSpans = runCatching {
                sourceSpanned.getSpans(split.trailingLinkStart, sourceSpanned.length, Any::class.java)
            }.getOrNull() ?: emptyArray()
            for (span in linkSpans) {
                if (span is ClickableSpan || span is DynamicDrawableSpan) continue
                val s = sourceSpanned.getSpanStart(span)
                val e = sourceSpanned.getSpanEnd(span)
                if (s >= split.trailingLinkStart && e <= sourceSpanned.length) {
                    runCatching { out.setSpan(span, linkStart, linkEnd, sourceSpanned.getSpanFlags(span)) }
                }
            }
            return out
        }

        return if (sourceSpanned != null) {
            rebuildWithFullRangeSpans(sourceSpanned, translatedBody)
        } else {
            translatedBody
        }
    }

    private fun rebuildWithFullRangeSpans(source: CharSequence, translated: String): CharSequence {
        if (source !is Spanned) return translated
        val spans = runCatching { source.getSpans(0, source.length, Any::class.java) }.getOrNull()
        if (spans.isNullOrEmpty()) return translated

        val out = SpannableString(translated)
        copyFullRangeStyleSpans(source, out, translated.length)
        return out
    }

    private fun copyFullRangeStyleSpans(source: Spanned, target: SpannableString, targetEnd: Int) {
        val srcLen = source.length
        val spans = runCatching { source.getSpans(0, srcLen, Any::class.java) }.getOrNull() ?: return
        for (span in spans) {
            if (span is ClickableSpan || span is DynamicDrawableSpan) continue
            val s = source.getSpanStart(span)
            val e = source.getSpanEnd(span)
            if (s == 0 && e == srcLen && targetEnd > 0) {
                runCatching { target.setSpan(span, 0, targetEnd, source.getSpanFlags(span)) }
            }
        }
    }

    private fun hasInlineDrawableSpan(cs: CharSequence): Boolean {
        if (cs.indexOf('\uFFFC') >= 0) return true
        if (cs is Spanned) {
            val drawables = runCatching {
                cs.getSpans(0, cs.length, DynamicDrawableSpan::class.java)
            }.getOrNull()
            if (!drawables.isNullOrEmpty()) return true
        }
        return false
    }

    private fun isInsidePlayerHudOrVideoSurface(view: View): Boolean {
        val tagStr = view.tag?.toString()
        if (tagStr != null && tagStr.startsWith("cr_hook_")) return true
        var p = view.parent
        var depth = 0
        while (p is View && depth < 6) {
            val pTag = p.tag?.toString()
            if (pTag != null && pTag.startsWith("cr_hook_")) return true
            p = p.parent
            depth++
        }
        return false
    }

    private fun isViewInDetailScreen(view: View): Boolean {
        val clsName = view.javaClass.name
        if (clsName.contains("Collapsible", ignoreCase = true) ||
            clsName.contains("Summary", ignoreCase = true) ||
            clsName.contains("ShowPage", ignoreCase = true) ||
            clsName.contains("WatchScreen", ignoreCase = true)
        ) {
            return true
        }
        val actName = unwrapActivity(view.context)?.javaClass?.name ?: return false
        return isDetailActivityName(actName)
    }

    private fun isDetailActivityName(className: String): Boolean {
        return className.contains("ShowPage", ignoreCase = true) ||
            className.contains("WatchScreen", ignoreCase = true) ||
            className.contains("Series", ignoreCase = true) ||
            className.contains("Detail", ignoreCase = true) ||
            className.contains("Episode", ignoreCase = true)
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
}
