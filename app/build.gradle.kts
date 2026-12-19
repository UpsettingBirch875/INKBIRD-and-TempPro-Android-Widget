plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.probetemps"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.probetemps"
        minSdk = 26
        // Android 11 on purpose: Android only lets apps targeting 11 or lower use the
        // "opportunistic" Bluetooth client the widget rides along with (see GattClient).
        // Raising this makes the widget fall back to a client that holds the connection.
        targetSdk = 30
        versionCode = 10
        versionName = "2.6"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true // for the version shown on the widget and app
    }

    lint {
        // Installed directly, not from Google Play; the old target is deliberate (see targetSdk).
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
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
    testImplementation("junit:junit:4.13.2")
}
