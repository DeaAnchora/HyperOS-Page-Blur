plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chiha.hyperos.pageblur"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.chiha.hyperos.pageblur"
        minSdk = 34 // Authenticated ordered broadcasts use Android 14 sender identity.
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }
    val localKeystore = rootProject.file(".signing/pageblur-local.jks")
    val appSigning = if (localKeystore.exists()) {
        signingConfigs.create("local") {
            storeFile = localKeystore
            storePassword = "android"
            keyAlias = "pageblur"
            keyPassword = "android"
        }
    } else {
        signingConfigs.getByName("debug")
    }
    buildTypes {
        debug { signingConfig = appSigning }
        release {
            signingConfig = appSigning
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")
    testImplementation("junit:junit:4.13.2")
}
