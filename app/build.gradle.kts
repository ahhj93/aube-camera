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
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Clé de débogage locale : suffisante pour installer l'APK à la main, pas pour le Play Store.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    // Aucune dépendance à l'exécution : uniquement le framework Android.
    testImplementation("junit:junit:4.13.2")
}
