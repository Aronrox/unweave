import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keys = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.aronrox.unweave"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.aronrox.unweave"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.4"
    }
    // Built files carry the version, such as Unweave-1.4-release.apk.
    base.archivesName = "Unweave-${defaultConfig.versionName}"
    signingConfigs {
        if (!keys.isEmpty) create("release") {
            storeFile = rootProject.file(keys.getProperty("file"))
            storePassword = keys.getProperty("password")
            keyAlias = keys.getProperty("alias")
            keyPassword = keys.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.maxHeapSize = "2g"; it.testLogging.showStandardStreams = true } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
