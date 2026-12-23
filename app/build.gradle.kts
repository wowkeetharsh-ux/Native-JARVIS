plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jarvis.nativeassistant"
    compileSdk = 35
    defaultConfig {
        // New install ID avoids signature conflicts with earlier CI debug APKs.
        applicationId = "com.jarvis.nativeassistant.v20"
        minSdk = 26
        targetSdk = 35
        versionCode = 58
        versionName = "2.32.1"
        buildConfigField("String", "JARVIS_BACKEND_TOKEN", "\"\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(files("libs/pocketsphinx-android-5prealpha-release.aar"))
    implementation("com.razorpay:checkout:1.6.41")
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
