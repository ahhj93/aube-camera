plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.aube.camera"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.aube.camera"
        minSdk = 24 // Android 7.0
        targetSdk = 35
        versionCode = 4
        versionName = "1.2.0"
    }

    // Release key, provided by the release workflow. It is a standard Android debug keystore, hence the
    // well-known passwords: the file itself is the secret and must never be committed.
    val releaseKeystore = System.getenv("AUBE_KEYSTORE")
    if (releaseKeystore != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseKeystore)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Without the release key, fall back to the local debug key: good enough to sideload the APK.
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    lint { checkReleaseBuilds = false }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8) }
}

dependencies {
    // No third-party runtime dependency: the Android framework and the Kotlin standard library only.
    implementation(project(":shared"))
}
