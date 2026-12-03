plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jarvis.nativeassistant"
    compileSdk = 35

    defaultConfig {
        // New install ID avoids signature conflicts with earlier CI debug APKs.
        applicationId = "com.jarvis.nativeassistant.v12"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.3"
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
}
