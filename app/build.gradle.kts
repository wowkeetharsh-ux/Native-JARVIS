plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
}
android {
 namespace = "com.jarvis.nativeassistant"
 compileSdk = 35
 defaultConfig {
  applicationId = "com.jarvis.nativeassistant"
  minSdk = 26
  targetSdk = 35
  versionCode = 1
  versionName = "1.0"
 }
 compileOptions {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
 }
 kotlinOptions {
  jvmTarget = "17"
 }
}
dependencies { implementation("ai.picovoice:porcupine-android:4.0.0") }
