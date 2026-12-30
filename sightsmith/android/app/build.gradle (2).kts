plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.saptam.sightsmith"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.saptam.sightsmith"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// No runtime dependencies on purpose. Plain Android views, no AndroidX, no Compose:
// the download stays small, which is the whole point of the APK.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
