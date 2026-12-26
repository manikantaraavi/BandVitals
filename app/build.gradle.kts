plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
// The version is the number in version.txt. GitHub makes a release only when that number changes.
val version = providers.fileContents(rootProject.layout.projectDirectory.file("version.txt")).asText.get().trim()
// 2.0.1 becomes 20001: always higher than the version before, so an update installs over it.
val build = version.split(".").map { it.toInt() }.let { (a, b, c) -> require(b < 100 && c < 100) { "version.txt: 99 is the highest" }; a * 10_000 + b * 100 + c }
android {
    namespace = "com.repvitals"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.repvitals"
        minSdk = 26
        targetSdk = 36
        versionCode = build
        versionName = version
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
    testOptions { unitTests { isIncludeAndroidResources = true; all { t -> t.maxParallelForks = 3; t.setForkEvery(1)
        t.testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        // GitHub runs the tests in three groups side by side: SHARD=0, 1 or 2. Each class is in exactly one. Without it, all of them run.
        providers.environmentVariable("SHARD").orNull?.toInt()?.let { n -> t.inputs.property("shard", n); t.include { f -> f.isDirectory || Math.floorMod(f.name.removeSuffix(".class").substringBefore('$').hashCode(), 3) == n } } } } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // Runs a text model that the user picks as a file, on 64-bit phones. It never downloads anything.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
