plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
 namespace = "org.example.codexdock"
 compileSdk = 35
 defaultConfig {
        // Restore after real-device session lifecycle acceptance; see IMPLEMENTATION-STATUS.md.
        buildConfigField("boolean", "IN_APP_UPDATES", "false")
        buildConfigField("boolean", "SCREENSHOT_PROTECTION", "false"); applicationId = "org.example.codexdock"; minSdk = 29; targetSdk = 35; versionCode = 26; versionName = "0.1.25" }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
 buildFeatures { compose = true; buildConfig = true }
}
dependencies {
 implementation("androidx.car.app:app:1.7.0")
 implementation("androidx.car.app:app-projected:1.7.0")
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("org.commonmark:commonmark:0.30.0")
 implementation(platform("androidx.compose:compose-bom:2025.05.01"))
 implementation("androidx.activity:activity-compose:1.10.1")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.foundation:foundation")
 implementation("androidx.compose.ui:ui")
 implementation("com.squareup.okhttp3:okhttp:5.3.0")
 implementation("com.journeyapps:zxing-android-embedded:4.3.0")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")
}
