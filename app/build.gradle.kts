plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.parcelize")
}

// Release signing. A keystore of your own when these are set: environment
// variables AUSSIE_KEYSTORE_PATH, AUSSIE_KEYSTORE_PASSWORD, AUSSIE_KEY_ALIAS and
// AUSSIE_KEY_PASSWORD, or Gradle properties of the same names with dots for
// underscores. Without one, the debug keystore signs the release build, so it
// can always be installed, including over the debug build it shares a key with (L30).
val releaseStore = (System.getenv("AUSSIE_KEYSTORE_PATH") ?: providers.gradleProperty("aussie.keystore.path").orNull)
    ?.takeIf { it.isNotBlank() }
val releaseStorePass = System.getenv("AUSSIE_KEYSTORE_PASSWORD") ?: providers.gradleProperty("aussie.keystore.password").orNull
val releaseAlias = System.getenv("AUSSIE_KEY_ALIAS") ?: providers.gradleProperty("aussie.key.alias").orNull
val releaseKeyPass = System.getenv("AUSSIE_KEY_PASSWORD") ?: releaseStorePass
val hasReleaseKey = releaseStore != null && releaseStorePass != null && releaseAlias != null && releaseKeyPass != null

android {
    namespace = "com.aussie.tv"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.aussie.tv"
        minSdk = 30
        targetSdk = 37
        versionCode = 79
        versionName = "2.0.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("aussie") {
                storeFile = releaseStore?.let { file(it) }
                storePassword = releaseStorePass
                keyAlias = releaseAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("aussie") else signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
        // The Projectivy wallpaper-provider binder interface (copied contract).
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
                "META-INF/*.version"
            )
        }
    }

    testOptions {
        unitTests.all {
            // Live endpoint smoke tests: -Paussie.live=true (see LivePipelineTest).
            it.systemProperty("aussie.live", providers.gradleProperty("aussie.live").orNull ?: "false")
        }
    }

    lint {
        // An error fails the build: nothing is left to be found on the device later (L30).
        abortOnError = true
        checkReleaseBuilds = false
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    // Material theming subsystems (ColorScheme / Typography / Shapes) only; the
    // app draws its own components, so nothing from M2 is pulled in.
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    // One HTTP client for the app and the player, so Secure DNS covers both.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")

    // YouTube: extraction only, playback stays on Media3.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // Fast setup over Wi-Fi: local HTTP form + QR code.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")

    // Offline-first cache / paging (steps 2-3).
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.paging:paging-runtime:3.3.6")
    implementation("androidx.paging:paging-compose:3.3.6")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for local parser tests; the android.jar copy is a stub.
    testImplementation("org.json:json:20240303")
}
