plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Every commit is a newer version, here and on GitHub, so an update always installs over the one before.
val build = runCatching { providers.exec { commandLine("git", "rev-list", "--count", "HEAD"); isIgnoreExitValue = true }.standardOutput.asText.get().trim().toInt() }.getOrDefault(1)
android {
    namespace = "com.repvitals"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.repvitals"
        minSdk = 26
        targetSdk = 36
        versionCode = build
        versionName = "2.0.${(build - 23).coerceAtLeast(0)}" // commit 23 is 2.0.0; release.sh and build.yml count the same way
    }
    buildTypes {
        release {
            // Signed with this PC's debug key: fine for sideloading, not for the Play Store.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // Three files: 64-bit phones (nearly all since 2017), older 32-bit phones, and one that runs on every phone.
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a"); isUniversalApk = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The AI engine's code is large, so it is packed: smaller downloads, unpacked once at install.
    packaging { jniLibs { useLegacyPackaging = true } }
    buildFeatures { compose = true }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxParallelForks = 3; it.setForkEvery(1) } } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // Runs a text model that the user picks as a file, on 64-bit phones. It never downloads anything.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
