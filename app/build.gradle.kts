import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}


val pocketsphinxAarFile = file("libs/pocketsphinx-android-5prealpha-release.aar")
val preparePocketSphinxAar = tasks.register("preparePocketSphinxAar") {
    outputs.file(pocketsphinxAarFile)
    doLast {
        if (!pocketsphinxAarFile.isFile) {
            pocketsphinxAarFile.parentFile.mkdirs()
            val temporaryFile = File(pocketsphinxAarFile.parentFile, pocketsphinxAarFile.name + ".part")
            val pinnedBase = "https://raw.githubusercontent.com/cmusphinx/pocketsphinx-android-demo/8f5ccb88eb24eb5155f52a7366911e5c615e254e"
            var lastFailure: Exception? = null
            var downloaded = false
            for (attempt in 1..5) {
                var source: HttpURLConnection? = null
                try {
                    source = (URL("$pinnedBase/aars/pocketsphinx-android-5prealpha-release.aar")
                        .openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000
                        readTimeout = 60000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "JARVIS-Android-Builder")
                    }
                    val response = source.responseCode
                    if (response !in 200..299) {
                        throw IOException("PocketSphinx server returned HTTP $response")
                    }
                    source.inputStream.use { input ->
                        temporaryFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (temporaryFile.length() < 1_000_000L) {
                        throw IOException("PocketSphinx AAR download was incomplete")
                    }
                    downloaded = true
                    break
                } catch (error: Exception) {
                    lastFailure = error
                    temporaryFile.delete()
                    if (attempt < 5) {
                        logger.warn("PocketSphinx AAR download attempt $attempt failed: ${error.message}; retrying.")
                        Thread.sleep(2000L * attempt)
                    }
                } finally {
                    source?.disconnect()
                }
            }
            if (!downloaded) {
                throw GradleException(
                    "PocketSphinx AAR could not be downloaded after five attempts.",
                    lastFailure
                )
            }
            if (!temporaryFile.renameTo(pocketsphinxAarFile)) {
                temporaryFile.delete()
                throw GradleException("PocketSphinx AAR could not be saved to app/libs.")
            }
        }
    }
}

tasks.configureEach {
    if (name == "preBuild") dependsOn(preparePocketSphinxAar)
}

android {
    namespace = "com.jarvis.nativeassistant"
    compileSdk = 35
    // Keep the existing signing identity so v2.35.6 installs as an in-place
    // update over v2.35.5. This is a non-debuggable direct-install build,
    // not a Play Store production signing key.
    signingConfigs {
        getByName("debug") {
            storeFile = File(System.getProperty("user.home"), ".android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("directRelease") {
            storeFile = File(System.getProperty("user.home"), ".android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("directRelease")
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    defaultConfig {
        // New install ID avoids signature conflicts with earlier CI debug APKs.
        applicationId = "com.jarvis.nativeassistant.v20"
        minSdk = 26
        targetSdk = 35
        versionCode = 73
        versionName = "2.36.2"
        buildConfigField("String", "JARVIS_BACKEND_TOKEN", "\"\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
dependencies {
    implementation(files("libs/pocketsphinx-android-5prealpha-release.aar"))
    implementation("com.razorpay:checkout:1.6.41")
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    testImplementation("junit:junit:4.13.2")
}
