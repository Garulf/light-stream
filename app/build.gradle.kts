plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseVersion = "0.1.0" // x-release-please-version
val preview = providers.gradleProperty("previewNumber").orNull?.toInt()
val (major, minor, patch) = releaseVersion.split('.').map(String::toInt)
require(major in 0..209 && minor in 0..99 && patch in 0..99)
require(preview == null || preview in 1..999)
val stableCode = (major * 10_000 + minor * 100 + patch) * 1_000

android {
    namespace = "com.garulf.lightstream"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "com.garulf.lightstream"
        minSdk = 26
        targetSdk = 35
        versionCode = stableCode + (preview?.let { it - 1_000 } ?: 0)
        versionName = releaseVersion + (preview?.let { "-rc.$it" } ?: "")
        buildConfigField("String", "UPDATE_REPO", "\"Garulf/light-stream\"")
    }

    buildTypes {
        release {
            if (providers.environmentVariable("ANDROID_USER_HOME").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    packaging.resources.excludes += "META-INF/versions/*/OSGI-INF/MANIFEST.MF"
    packaging.resources.merges += "META-INF/LICENSE.md"
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.bouncycastle:bctls-jdk18on:1.87")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
