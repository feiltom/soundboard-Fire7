plugins {
    id("com.android.application")
}

android {
    namespace = "fr.tablette.soundboard"
    // Doit correspondre au tag de l'image ghcr.io/cirruslabs/android-sdk:36
    // (platforms;android-36 + build-tools;36.0.0 préinstallés).
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "fr.tablette.soundboard"
        minSdk = 22          // Fire OS 5 = Android 5.1
        targetSdk = 36
        versionCode = 4
        versionName = "1.3"
    }

    // Clé fixe versionnée dans le projet : chaque build est signé pareil,
    // donc "adb install -r" met à jour l'app sans perdre les sons.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Même clé que le debug : on peut passer de l'un à l'autre sans désinstaller.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // Versions épinglées : les versions plus récentes exigent minSdk 23 / compileSdk 37.
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")

}
