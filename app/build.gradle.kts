import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.frost.browser"
    // GeckoView 161 requires compileSdk 37.2; Compose requires AGP 9.1+.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.frost.browser"
        minSdk = 26
        targetSdk = 36
        versionCode = 26
        versionName = "0.19.0"
        // -Pfrost.idSuffix=.preview builds a copy that installs next to the real Frost (own tabs and settings)
        providers.gradleProperty("frost.idSuffix").orNull.let { suffix ->
            if (suffix != null) applicationIdSuffix = suffix
            manifestPlaceholders["label"] = if (suffix != null) "Frost β" else "Frost"
        }
        ndk { abiFilters += listOf("arm64-v8a") }

        // Links shown in Settings -> "O Froście". Set them in gradle.properties
        // (frost.supportUrl=https://github.com/sponsors/<you>, frost.sourceUrl=…, frost.privacyUrl=…); empty = hidden.
        buildConfigField("String", "SUPPORT_URL", "\"${providers.gradleProperty("frost.supportUrl").getOrElse("")}\"")
        buildConfigField("String", "SOURCE_URL", "\"${providers.gradleProperty("frost.sourceUrl").getOrElse("")}\"")
        buildConfigField("String", "PRIVACY_URL", "\"${providers.gradleProperty("frost.privacyUrl").getOrElse("")}\"")
    }

    // Release signing: keystore.properties next to this project (never commit it), e.g.
    //   storeFile=C:/Users/you/frost-release.jks
    //   storePassword=…  keyAlias=frost  keyPassword=…
    val keystoreFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystoreFile.exists()) create("release") {
            val k = Properties().apply { keystoreFile.inputStream().use { load(it) } }
            storeFile = file(k.getProperty("storeFile"))
            storePassword = k.getProperty("storePassword")
            keyAlias = k.getProperty("keyAlias")
            keyPassword = k.getProperty("keyPassword")
        }
    }

    // Two editions from one code base:
    //  - play: the public one (GitHub, Google Play, F-Droid); no Firefox account,
    //    bookmarks/history/passwords stay on the phone
    //  - personal: own builds that sync through a Firefox account. Its OAuth client ID is not in
    //    this repository: put frost.personalFxaClientId=… into local.properties (never committed).
    //    Without it the personal build behaves exactly like play.
    val localProps = Properties().apply {
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    flavorDimensions += "edition"
    productFlavors {
        create("personal") {
            dimension = "edition"
            // same key as play, so either edition updates the other in place (tabs and settings stay)
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            buildConfigField("String", "FXA_CLIENT_ID", "\"${localProps.getProperty("frost.personalFxaClientId", "")}\"")
        }
        create("play") {
            dimension = "edition"
            // public releases: own key from keystore.properties (debug key when it is missing, e.g. CI)
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            buildConfigField("String", "FXA_CLIENT_ID", "\"${providers.gradleProperty("frost.fxaClientId").getOrElse("")}\"")
        }
    }

    buildTypes {
        release {
            // R8 stays off: the AI SDK (Jackson + Kotlin reflection) and Mozilla's Rust bridges
            // break under shrinking, and the engine is ~95% of the size anyway.
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        // compressed native libs: the APK file is ~half the size (handy for sending it around)
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/INDEX.LIST",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

configurations.configureEach {
    // GeckoView already ships Glean inside libxul.so; the standalone native lib clashes with it.
    exclude(group = "org.mozilla.telemetry", module = "glean-native")
}

dependencies {
    // Firefox engine (Gecko), arm64 phones
    implementation("org.mozilla.geckoview:geckoview-arm64-v8a:161.0.20261118180411")

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    // Frosted glass: backdrop blur (Android 12+), refraction and light on the edges (13+)
    implementation("dev.chrisbanes.haze:haze-android:2.3.0")
    implementation("dev.chrisbanes.haze:haze-blur-android:2.3.0")

    // Firefox Account + Sync (history, bookmarks, tabs) – shared with Zen/Firefox on the PC.
    // Versions match GeckoView 161.
    implementation("org.mozilla.components:service-firefox-accounts:161.0")
    implementation("org.mozilla.components:browser-storage-sync:161.0")
    implementation("org.mozilla.components:concept-base:161.0")
    implementation("org.mozilla.components:concept-toolbar:161.0")
    // Rust components (FxA, places) need init + an HTTP client before their first call.
    implementation("org.mozilla.components:support-appservices:161.0")
    implementation("org.mozilla.components:lib-fetch-httpurlconnection:161.0")
    // Passwords: encrypted logins database, synced like the rest
    implementation("org.mozilla.components:service-sync-logins:161.0")
    implementation("org.mozilla.components:lib-dataprotect:161.0")
    implementation("org.mozilla.components:concept-storage:161.0")
    implementation("androidx.lifecycle:lifecycle-process:2.11.0")

    // Pinch to summarize
    implementation("com.anthropic:anthropic-java:3.14.0")
    implementation("org.jsoup:jsoup:1.21.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
