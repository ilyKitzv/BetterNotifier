import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.handheldnotify"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.handheldnotify"
        // TYPE_APPLICATION_OVERLAY requires API 26. The device API level is not assumed;
        // API-dependent calls are guarded at runtime.
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"
    }

    // The release key lives outside version control: keystore.properties and release.jks in
    // the project root (both git-ignored). Without them a release build is left unsigned.
    val keystoreFile = rootProject.file("keystore.properties")
    val keystore = Properties().apply {
        if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) }
    }

    signingConfigs {
        if (keystoreFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// No library dependencies on purpose: platform APIs only (Kotlin stdlib is added by the plugin).
// JUnit is for the unit tests only and is not part of the app.
dependencies {
    testImplementation("junit:junit:4.13.2")
}

