# Keep Xposed module entry point declared in assets/xposed_init
-keep class io.github.dsavdai.crunchyrollplayerhook.MainHook {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}

# Keep Xposed API references intact
-dontwarn de.robv.android.xposed.**
-keep class de.robv.android.xposed.** { *; }

# Keep DexKit JNI bridge classes and native methods
-keep class org.luckypray.dexkit.** { *; }
-dontwarn org.luckypray.dexkit.**
