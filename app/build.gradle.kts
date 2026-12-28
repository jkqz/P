plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.prismo"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.prismo"
        minSdk = 29
        targetSdk = 35
        // CI passes the build number so every release is newer than the last.
        val build = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.2.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GitHub repo ("owner/name") whose releases the in-app updater checks.
        val updateRepo = (findProperty("updateRepo") as String?) ?: "jkqz/P"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    signingConfigs {
        // Updates only install over an app signed with the same key, so releases
        // use a fixed keystore supplied by CI. Without one we fall back to the debug key.
        val keystore = System.getenv("PRISMO_KEYSTORE_FILE")
        if (keystore != null && file(keystore).exists()) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("PRISMO_KEYSTORE_PASSWORD")
                keyAlias = "prismo"
                keyPassword = System.getenv("PRISMO_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Built for the Galaxy S24 Ultra and other 64-bit ARM phones only. This drops the
            // ML Kit native libraries for 32-bit ARM and x86, roughly half the APK. Debug builds
            // keep every ABI so the x86_64 emulator tests still run.
            ndk {
                abiFilters += "arm64-v8a"
            }
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // The person models are memory-mapped straight from the APK.
        noCompress += "tflite"
    }

    packaging {
        jniLibs {
            // Compress native libraries in the APK. A smaller update download beats
            // the slightly faster load of uncompressed libraries.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":imagefx"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.play.services)
    implementation(libs.mlkit.face)
    implementation(libs.tflite)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
