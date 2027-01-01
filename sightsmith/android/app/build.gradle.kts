plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.saptam.sightsmith"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "dev.saptam.sightsmith"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // The model runner is compiled for phones only: no emulator, no x86 laptop.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // llama.cpp, built from source at a pinned tag (see app/src/main/cpp/CMakeLists.txt).
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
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
        unitTests.isIncludeAndroidResources = true
    }
}

// The first screen is built from files that ship inside the APK. If they are ever
// missing, fail the build here instead of on the person's phone.
val verifyBundledAssets by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val required = listOf("display.ttf", "reading.ttf", "system-prompt.txt")
    doLast {
        val dir = assetsDir.asFile
        if (!dir.isDirectory) throw GradleException("assets folder is missing: ${dir.path}")
        val broken = required.filter { name ->
            val file = File(dir, name)
            !file.isFile || file.length() == 0L
        }
        if (broken.isNotEmpty()) {
            throw GradleException("bundled files missing or empty: ${broken.joinToString()}")
        }
    }
}

tasks.named("preBuild") { dependsOn(verifyBundledAssets) }

// No runtime dependencies on purpose. Plain Android views, no AndroidX, no Compose:
// the download stays small, which is the whole point of the APK.
dependencies {
    testImplementation("junit:junit:4.13.2")
    // Render the real screens on the JVM for screenshots. Test-only: none of this
    // reaches the APK.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
