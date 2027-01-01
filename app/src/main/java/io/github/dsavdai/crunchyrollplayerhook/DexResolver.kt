package io.github.dsavdai.crunchyrollplayerhook

import android.content.pm.ApplicationInfo
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.reflect.Modifier
import java.util.Properties

internal data class ResolvedTargets(
    val playbackSpeedConfigClass: String?,
    val speedViewModelClasses: List<String>,
    val internalPlayerViewClass: String?,
    val composeAnnotatedStringClass: String?,
    val composeParagraphIntrinsicsClass: String?,
    val setPlayWhenReadyMethod: String?,
    val getPlayWhenReadyMethod: String?,
)

/**
 * Resolves R8-obfuscated Crunchyroll classes and methods using DexKit 2.x bytecode fingerprints
 * and caches results per installed APK version so subsequent launches skip DEX scanning.
 */
internal object DexResolver {

    private const val CACHE_FILE_NAME = "cr_player_hook_dex_v3.properties"
    private const val CACHE_SCHEMA = "3"
    private const val FALLBACK_PLAYER_VIEW_CLASS =
        "com.crunchyroll.player.presentation.playerview.InternalPlayerViewLayout"
    private const val FALLBACK_COMPOSE_ANNOTATED_STRING =
        "androidx.compose.ui.text.AnnotatedString"
    private const val FALLBACK_COMPOSE_PARAGRAPH_INTRINSICS =
        "androidx.compose.ui.text.platform.AndroidParagraphIntrinsics"

    private val EXCLUDED_PACKAGES = listOf(
        "android.",
        "androidx.",
        "com.google.",
        "kotlin.",
        "kotlinx.",
        "com.airbnb.",
        "com.facebook.",
        "okhttp3.",
        "okio.",
        "io.reactivex.",
        "com.bumptech.",
        "coil.",
        "org.apache.",
        "com.squareup.",
        "com.amazon.",
        "com.braze.",
        "com.datadog.",
        "com.conviva.",
        "com.appsflyer.",
        "com.sentry.",
        "io.sentry.",
    )

    fun resolve(appInfo: ApplicationInfo, classLoader: ClassLoader): ResolvedTargets {
        val apkFile = File(appInfo.sourceDir)
        val apkSignature = buildString {
            append(CACHE_SCHEMA)
            append('|')
            append(appInfo.sourceDir)
            append('|')
            append(apkFile.lastModified())
            append('|')
            append(apkFile.length())
        }

        readCache(appInfo, apkSignature)?.let { cached ->
            LogUtil.i("Loaded cached DexKit targets: $cached")
            return cached
        }

        val resolved = scanWithDexKit(appInfo.sourceDir, classLoader)
        if (resolved != null) {
            writeCache(appInfo, apkSignature, resolved)
            LogUtil.i("Resolved DexKit targets: $resolved")
            return resolved
        }

        LogUtil.w("DexKit unavailable; falling back to default class names")
        return ResolvedTargets(
            playbackSpeedConfigClass = null,
            speedViewModelClasses = emptyList(),
            internalPlayerViewClass = FALLBACK_PLAYER_VIEW_CLASS,
            composeAnnotatedStringClass = FALLBACK_COMPOSE_ANNOTATED_STRING,
            composeParagraphIntrinsicsClass = FALLBACK_COMPOSE_PARAGRAPH_INTRINSICS,
            setPlayWhenReadyMethod = null,
            getPlayWhenReadyMethod = null,
        )
    }

    private fun scanWithDexKit(sourceDir: String, classLoader: ClassLoader): ResolvedTargets? {
        val loaded = runCatching { System.loadLibrary("dexkit") }
            .onFailure { LogUtil.w("Failed to load libdexkit.so", it) }
            .isSuccess
        if (!loaded) return null

        val bridge = runCatching { DexKitBridge.create(classLoader, true) }
            .recoverCatching { DexKitBridge.create(sourceDir) }
            .onFailure { LogUtil.e("Failed to create DexKitBridge", it) }
            .getOrNull() ?: return null

        return bridge.use { dex ->
            val speedConfigClass = findPlaybackSpeedConfigClass(dex)
            val viewModelClasses = findSpeedViewModelClasses(dex)
            val playerViewClass = findInternalPlayerViewClass(dex) ?: FALLBACK_PLAYER_VIEW_CLASS
            val annotatedStringClass = findComposeAnnotatedStringClass(dex)
                ?: FALLBACK_COMPOSE_ANNOTATED_STRING
            val paragraphIntrinsicsClass = findComposeParagraphIntrinsicsClass(dex)
                ?: FALLBACK_COMPOSE_PARAGRAPH_INTRINSICS
            val setPlayWhenReadyMethod = findSetPlayWhenReadyMethodName(dex)
            val getPlayWhenReadyMethod = findGetPlayWhenReadyMethodName(dex)

            ResolvedTargets(
                playbackSpeedConfigClass = speedConfigClass,
                speedViewModelClasses = viewModelClasses,
                internalPlayerViewClass = playerViewClass,
                composeAnnotatedStringClass = annotatedStringClass,
                composeParagraphIntrinsicsClass = paragraphIntrinsicsClass,
                setPlayWhenReadyMethod = setPlayWhenReadyMethod,
                getPlayWhenReadyMethod = getPlayWhenReadyMethod,
            )
        }
    }

    private fun findPlaybackSpeedConfigClass(dex: DexKitBridge): String? {
        return runCatching {
            dex.findMethod {
                matcher {
                    returnType = "java.lang.String"
                    paramTypes()
                    usingStrings("PlaybackSpeedConfigurationImpl(isEnabled=")
                }
            }.firstOrNull()?.declaredClassName
        }.onFailure { LogUtil.w("findPlaybackSpeedConfigClass failed", it) }.getOrNull()
    }

    private fun findSpeedViewModelClasses(dex: DexKitBridge): List<String> {
        val strictMatches = runCatching {
            dex.findMethod {
                excludePackages(EXCLUDED_PACKAGES)
                matcher {
                    name = "<init>"
                    returnType = "void"
                    usingNumbers(1.0f, 0.75f, 0.5f)
                    invokeMethods {
                        add {
                            declaredClass = "java.lang.Float"
                            name = "valueOf"
                            paramTypes("float")
                        }
                    }
                }
            }.map { it.declaredClassName }.distinct()
        }.onFailure { LogUtil.w("strict speed ViewModel search failed", it) }.getOrDefault(emptyList())

        if (strictMatches.isNotEmpty()) {
            return strictMatches.take(8)
        }

        return runCatching {
            dex.findMethod {
                excludePackages(EXCLUDED_PACKAGES)
                matcher {
                    name = "<init>"
                    returnType = "void"
                    usingNumbers(1.0f, 0.75f, 0.5f)
                }
            }.map { it.declaredClassName }.distinct().take(8)
        }.onFailure { LogUtil.w("fallback speed ViewModel search failed", it) }.getOrDefault(emptyList())
    }

    private fun findInternalPlayerViewClass(dex: DexKitBridge): String? {
        return runCatching {
            dex.findMethod {
                matcher {
                    returnType = "void"
                    paramTypes("boolean")
                    usingStrings("getAdViewGroup(...)")
                }
            }.firstOrNull()?.declaredClassName
        }.onFailure { LogUtil.w("findInternalPlayerViewClass failed", it) }.getOrNull()
    }

    /**
     * Resolves R8-obfuscated Player.setPlayWhenReady(boolean) directly from BasePlayer.pause(),
     * whose body is a single call `setPlayWhenReady(false)`.
     */
    private fun findSetPlayWhenReadyMethodName(dex: DexKitBridge): String? {
        return runCatching {
            val pauseMethods = dex.findMethod {
                matcher {
                    name = "pause"
                    returnType = "void"
                    paramTypes()
                    invokeMethods {
                        add {
                            returnType = "void"
                            paramTypes("boolean")
                        }
                    }
                }
            }
            val preferred = pauseMethods.firstOrNull {
                it.declaredClassName.contains("media3", ignoreCase = true) ||
                    it.declaredClassName.contains("exoplayer", ignoreCase = true)
            } ?: pauseMethods.firstOrNull { it.invokes.size <= 3 }

            preferred?.invokes?.firstOrNull { inv ->
                inv.returnTypeName == "void" && inv.paramTypeNames == listOf("boolean")
            }?.name
        }.onFailure { LogUtil.w("findSetPlayWhenReadyMethodName failed", it) }.getOrNull()
    }

    /**
     * Resolves R8-obfuscated Player.getPlayWhenReady() directly from BasePlayer.isPlaying(),
     * whose only zero-arg boolean invocation is `getPlayWhenReady()`.
     */
    private fun findGetPlayWhenReadyMethodName(dex: DexKitBridge): String? {
        return runCatching {
            val isPlayingMethods = dex.findMethod {
                matcher {
                    name = "isPlaying"
                    returnType = "boolean"
                    paramTypes()
                    invokeMethods {
                        add {
                            returnType = "boolean"
                            paramTypes()
                        }
                    }
                }
            }
            val preferred = isPlayingMethods.firstOrNull {
                it.declaredClassName.contains("media3", ignoreCase = true) ||
                    it.declaredClassName.contains("exoplayer", ignoreCase = true)
            } ?: isPlayingMethods.firstOrNull { it.invokes.size in 1..4 }

            preferred?.invokes?.firstOrNull { inv ->
                inv.returnTypeName == "boolean" &&
                    inv.paramTypeNames.isEmpty() &&
                    inv.name != "isPlaying"
            }?.name
        }.onFailure { LogUtil.w("findGetPlayWhenReadyMethodName failed", it) }.getOrNull()
    }

    /**
     * Locates Jetpack Compose AnnotatedString even when R8 renames classes under androidx.compose.ui.text.
     */
    private fun findComposeAnnotatedStringClass(dex: DexKitBridge): String? {
        return runCatching {
            dex.findClass {
                searchPackages("androidx.compose.ui.text")
                matcher {
                    interfaces {
                        add("java.lang.CharSequence")
                    }
                    usingStrings("should be less than or equal to end")
                }
            }.firstOrNull()?.name
        }.onFailure { LogUtil.w("findComposeAnnotatedStringClass failed", it) }.getOrNull()
    }

    /**
     * Locates Jetpack Compose AndroidParagraphIntrinsics even when R8 obfuscates the class name.
     */
    private fun findComposeParagraphIntrinsicsClass(dex: DexKitBridge): String? {
        return runCatching {
            dex.findClass {
                searchPackages("androidx.compose.ui.text.platform")
                matcher {
                    fields {
                        addForType("java.lang.String")
                        addForType("java.util.List")
                    }
                    methods {
                        add {
                            name = "<init>"
                            returnType = "void"
                            usingStrings("text")
                        }
                    }
                }
            }.firstOrNull()?.name
        }.onFailure { LogUtil.w("findComposeParagraphIntrinsicsClass failed", it) }.getOrNull()
    }

    private fun cacheFile(appInfo: ApplicationInfo): File? {
        val dataDir = appInfo.dataDir ?: return null
        val cacheDir = File(dataDir, "cache")
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        return File(cacheDir, CACHE_FILE_NAME)
    }

    private fun readCache(appInfo: ApplicationInfo, expectedSig: String): ResolvedTargets? {
        return runCatching {
            val file = cacheFile(appInfo) ?: return null
            if (!file.isFile) return null
            val props = Properties()
            FileInputStream(file).use { props.load(it) }
            if (props.getProperty("sig") != expectedSig) return null

            val speedConfig = props.getProperty("speedConfig")?.takeIf { it.isNotBlank() }
            val viewModels = props.getProperty("viewModels")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
            val playerView = props.getProperty("playerView")?.takeIf { it.isNotBlank() }
                ?: FALLBACK_PLAYER_VIEW_CLASS
            val annotatedString = props.getProperty("composeAnnotatedString")?.takeIf { it.isNotBlank() }
                ?: FALLBACK_COMPOSE_ANNOTATED_STRING
            val paragraphIntrinsics = props.getProperty("composeParagraphIntrinsics")?.takeIf { it.isNotBlank() }
                ?: FALLBACK_COMPOSE_PARAGRAPH_INTRINSICS
            val setPlayWhenReady = props.getProperty("setPlayWhenReady")?.takeIf { it.isNotBlank() }
            val getPlayWhenReady = props.getProperty("getPlayWhenReady")?.takeIf { it.isNotBlank() }

            ResolvedTargets(
                playbackSpeedConfigClass = speedConfig,
                speedViewModelClasses = viewModels,
                internalPlayerViewClass = playerView,
                composeAnnotatedStringClass = annotatedString,
                composeParagraphIntrinsicsClass = paragraphIntrinsics,
                setPlayWhenReadyMethod = setPlayWhenReady,
                getPlayWhenReadyMethod = getPlayWhenReady,
            )
        }.getOrNull()
    }

    private fun writeCache(appInfo: ApplicationInfo, sig: String, targets: ResolvedTargets) {
        runCatching {
            val file = cacheFile(appInfo) ?: return
            val props = Properties().apply {
                setProperty("sig", sig)
                setProperty("speedConfig", targets.playbackSpeedConfigClass.orEmpty())
                setProperty("viewModels", targets.speedViewModelClasses.joinToString(","))
                setProperty("playerView", targets.internalPlayerViewClass.orEmpty())
                setProperty("composeAnnotatedString", targets.composeAnnotatedStringClass.orEmpty())
                setProperty("composeParagraphIntrinsics", targets.composeParagraphIntrinsicsClass.orEmpty())
                setProperty("setPlayWhenReady", targets.setPlayWhenReadyMethod.orEmpty())
                setProperty("getPlayWhenReady", targets.getPlayWhenReadyMethod.orEmpty())
            }
            FileOutputStream(file).use { props.store(it, "CrunchyrollPlayerHook DexKit Cache v3") }
        }.onFailure { LogUtil.w("Failed to persist DexKit cache", it) }
    }

    fun findBooleanFlagMethods(clazz: Class<*>): List<java.lang.reflect.Method> {
        return clazz.declaredMethods.filter { method ->
            method.parameterTypes.isEmpty() &&
                (method.returnType == Boolean::class.javaPrimitiveType || method.returnType == Boolean::class.javaObjectType) &&
                !Modifier.isStatic(method.modifiers) &&
                !method.isSynthetic &&
                !method.isBridge
        }
    }
}
