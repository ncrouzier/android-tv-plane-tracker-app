plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "tv.overhead"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "tv.overhead"
        minSdk = 23
        targetSdk = 36
        // GitHub numbers its builds; anything else is a development build.
        val build = System.getenv("BUILD_NUMBER")?.toIntOrNull()
        versionCode = build ?: 1
        versionName = if (build == null) "1.0-dev" else "1.0.$build"
    }
    // The permanent key, when SIGNING_KEY_FILE and SIGNING_KEY_PASSWORD are set (see README).
    val keyFile = System.getenv("SIGNING_KEY_FILE").orEmpty()
    if (keyFile.isNotEmpty()) signingConfigs.create("permanent") {
        storeFile = file(keyFile)
        storeType = "PKCS12"
        storePassword = System.getenv("SIGNING_KEY_PASSWORD")
        keyAlias = "overhead"
        keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the permanent key, the debug key still gives an APK that can be sideloaded.
            signingConfig = signingConfigs.getByName(if (keyFile.isNotEmpty()) "permanent" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g"; it.maxParallelForks = 2 }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2025.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
