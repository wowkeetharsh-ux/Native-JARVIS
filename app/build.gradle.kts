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
        versionCode = 15
        versionName = "2.3"
        buildConfigField("String", "JARVIS_BACKEND_URL", "\"https://jarvis-ai-backend.onrender.com\"")
        buildConfigField("String", "JARVIS_BACKEND_TOKEN", "\"REPLACE_WITH_RENDER_TOKEN\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(files("libs/pocketsphinx-android-5prealpha-release.aar"))
    testImplementation("junit:junit:4.13.2")
}
