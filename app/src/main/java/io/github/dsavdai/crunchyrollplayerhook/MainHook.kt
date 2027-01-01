package io.github.dsavdai.crunchyrollplayerhook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPosed / Xposed module entry point for Crunchyroll Android (com.crunchyroll.crunchyroid).
 */
class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TARGET_PACKAGE = "com.crunchyroll.crunchyroid"
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PACKAGE) return
        if (lpparam.processName != TARGET_PACKAGE) return

        LogUtil.i("Loaded into $TARGET_PACKAGE (sourceDir=${lpparam.appInfo?.sourceDir})")

        val appInfo = lpparam.appInfo ?: run {
            LogUtil.e("ApplicationInfo is null; aborting hook initialization")
            return
        }

        runCatching {
            OnlineTranslator.init(appInfo)
            val targets = DexResolver.resolve(appInfo, lpparam.classLoader)
            PlayerBridge.configure(targets)
            LocalizationHook.install(lpparam.classLoader, targets)
            SpeedHook.install(lpparam.classLoader, targets)
            PlayerGestureController.install(lpparam.classLoader, targets)
            LogUtil.i("All Crunchyroll player & localization hooks initialized successfully")
        }.onFailure {
            LogUtil.e("Unexpected failure while initializing Crunchyroll player hooks", it)
        }
    }
}
