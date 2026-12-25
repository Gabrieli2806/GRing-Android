import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.gabrieli2806.gring"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.gabrieli2806.gring"
        minSdk = 26
        targetSdk = 37
        // Health Connect needs 26; the ring needs Bluetooth LE.
        versionCode = rootProject.extra["appVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String
    }

    signingConfigs {
        create("release") {
            // Keystore lives outside the repo (see apps/CLAUDE.md, "Firma de release").
            val f = File(System.getProperty("user.home"), ".gabrieli2806/signing/keystore.properties")
            if (f.exists()) {
                val p = Properties().apply { f.inputStream().use { load(it) } }
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            val release = signingConfigs.getByName("release")
            if (release.storeFile != null) signingConfig = release
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The Rust core's Kotlin bindings, written by core/build-android.sh.
    sourceSets["main"].kotlin.directories.add("src/main/generated")

    defaultConfig.ndk { abiFilters += listOf("arm64-v8a", "x86_64") }

    // The app speaks these two; the libraries bring dozens.
    androidResources.localeFilters += listOf("en", "es")

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":shared"))

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Installs the baseline profiles that Compose ships, also for adb or sideloaded installs.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    // No Material: GRing draws its own design system (see CLAUDE.md).
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // Fold posture and hinge position (WindowInfoTracker / FoldingFeature) for the two-pane layouts.
    implementation("androidx.window:window:1.5.1")

    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // The WebSocket to GPulse on the PC.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // UniFFI's Kotlin bindings call the Rust core through JNA.
    implementation("net.java.dev.jna:jna:5.19.1@aar")

    testImplementation("junit:junit:4.13.2")
    // android.jar only has stubs of org.json; the unit tests run the real thing.
    testImplementation("org.json:json:20261213")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
