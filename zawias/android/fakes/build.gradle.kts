plugins { id("com.android.application") }

android {
    namespace = "atrapa"
    compileSdk = 37
    defaultConfig { minSdk = 28; targetSdk = 36; versionCode = 1; versionName = "1" }
    flavorDimensions += "co"
    productFlavors {
        create("youtube") { dimension = "co"; applicationId = "com.google.android.youtube" }
        create("tiktok") { dimension = "co"; applicationId = "com.zhiliaoapp.musically" }
        // Mod o obcej nazwie, z tymi samymi oknami w środku.
        create("mod") { dimension = "co"; applicationId = "you.tiktok.mod" }
    }
    sourceSets.getByName("mod") { java.directories.add("src/tiktok/java"); manifest.srcFile("src/tiktok/AndroidManifest.xml") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
