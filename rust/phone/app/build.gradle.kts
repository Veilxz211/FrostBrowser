plugins { id("com.android.application") }

// Frost in Rust. Kotlin here only owns the window and Gecko, whose interface exists in Java alone.
val rust = projectDir.resolve("../..")
val target = providers.gradleProperty("frost.abi").getOrElse("arm64-v8a")
val triple = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android").getValue(target)

android {
    namespace = "app.frost.phone"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.frost.phone"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        ndk { abiFilters += target }
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    // the icon and the page helper are the ones of the other Frost
    sourceSets["main"].res.srcDir(rootDir.resolve("app/src/main/res"))
    sourceSets["main"].assets.srcDir(rootDir.resolve("app/src/main/assets"))
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("rust").get().asFile)
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("org.mozilla.geckoview:geckoview-$target:161.0.20261118180411")
    implementation("androidx.core:core-ktx:1.16.0")
}

val ndk = providers.environmentVariable("ANDROID_NDK_HOME").orElse(providers.gradleProperty("frost.ndk"))
val buildRust = tasks.register<Exec>("buildRust") {
    val bin = File(ndk.getOrElse(""), "toolchains/llvm/prebuilt/linux-x86_64/bin")
    workingDir = rust
    environment("CARGO_TARGET_${triple.uppercase().replace('-', '_')}_LINKER", File(bin, "${triple}26-clang").path)
    // Android 15+ on newer phones loads libraries in 16 kB pages
    environment("CARGO_TARGET_${triple.uppercase().replace('-', '_')}_RUSTFLAGS", "-Clink-arg=-Wl,-z,max-page-size=16384")
    commandLine("cargo", "build", "--release", "-p", "frost-phone", "--target", triple)
    val so = rust.resolve("target/$triple/release/libfrost_phone.so")
    val to = layout.buildDirectory.file("rust/$target/libfrost_phone.so").get().asFile
    doLast { to.parentFile.mkdirs(); so.copyTo(to, overwrite = true) }
}
tasks.named("preBuild") { dependsOn(buildRust) }
