plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

// Set by the release workflow from the tag, e.g. "1.2.3". Parts after the first stay below 100.
val releaseVersion = providers.environmentVariable("RELEASE_VERSION").orNull
val releaseKeystore = providers.environmentVariable("RELEASE_KEYSTORE").orNull

android {
    namespace = "app.glow"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.glow"
        minSdk = 31
        targetSdk = 37
        versionCode = releaseVersion?.split(".")?.fold(0) { code, part -> code * 100 + part.toInt() } ?: 1
        versionName = releaseVersion ?: "dev"
    }
    // Without the keystore, release builds stay unsigned.
    if (releaseKeystore != null) {
        buildTypes.getByName("release").signingConfig = signingConfigs.create("release") {
            storeFile = file(releaseKeystore)
            storePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").get()
            keyAlias = "glow"
            keyPassword = storePassword
        }
    }
    buildFeatures { compose = true }
    testOptions.unitTests.isIncludeAndroidResources = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.13.1")
    // Up to 1.1, closing a menu with a back swipe crashes the app. Drop these once activity brings 1.2.
    implementation("androidx.navigationevent:navigationevent:1.2.0")
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    // Alpha, and only for the room widget with sliders. Versions may break the document format.
    implementation("androidx.compose.remote:remote-creation:1.0.0-alpha26")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk9:1.11.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.room3:room3-runtime:3.0.3")
    ksp("androidx.room3:room3-compiler:3.0.3")
    implementation("com.google.dagger:hilt-android:2.61")
    ksp("com.google.dagger:hilt-compiler:2.61")
    // Hilt 2.61 bundles a reader that stops at Kotlin 2.4. Drop this once Hilt supports 2.5.
    ksp("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
