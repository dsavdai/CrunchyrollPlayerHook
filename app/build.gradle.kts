import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        FileInputStream(file).use { load(it) }
    }
}

fun signingProp(propKey: String, envKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

android {
    namespace = "io.github.dsavdai.crunchyrollplayerhook"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.dsavdai.crunchyrollplayerhook"
        minSdk = 26
        targetSdk = 34
        versionCode = 131
        versionName = "1.3.1"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        val ksPath = signingProp("storeFile", "RELEASE_KEYSTORE_PATH")
        val ksPassword = signingProp("storePassword", "RELEASE_KEYSTORE_PASSWORD")
        val keyAliasVal = signingProp("keyAlias", "RELEASE_KEY_ALIAS")
        val keyPasswordVal = signingProp("keyPassword", "RELEASE_KEY_PASSWORD")
        if (ksPath != null && ksPassword != null && keyAliasVal != null && keyPasswordVal != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = ksPassword
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // Keep libdexkit.so uncompressed inside the APK so LSPosed's ClassLoader
            // can dlopen it directly inside the hooked process.
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "/META-INF/*.version",
                "/META-INF/com/android/build/gradle/*",
                "DebugProbesKt.bin"
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")
    implementation("org.luckypray:dexkit:2.3.1")

    testImplementation("junit:junit:4.13.2")
}
