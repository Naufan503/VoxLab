plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.voxlab.studio"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.voxlab.studio"
        minSdk = 24            // Android 7.0+
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        // Tanpa abiFilters: arm64-v8a, armeabi-v7a, x86, x86_64 semua ikut (tidak terkunci ke satu CPU)
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // supaya APK release langsung bisa dipasang; ganti untuk rilis publik
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
