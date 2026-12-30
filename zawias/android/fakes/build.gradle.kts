plugins { id("com.android.application") }

android {
    namespace = "atrapa"
    compileSdk = 37
    defaultConfig { minSdk = 28; targetSdk = 36; versionCode = 1; versionName = "1" }
    flavorDimensions += "co"
    productFlavors {
        create("youtube") { dimension = "co"; applicationId = "com.google.android.youtube" }
        create("tiktok") { dimension = "co"; applicationId = "com.zhiliaoapp.musically" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
