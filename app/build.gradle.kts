plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.aditya.mastercode"
    compileSdk = 34
    defaultConfig {
        applicationId = "dev.aditya.mastercode"
        minSdk = 26; targetSdk = 28
        ndk { abiFilters += "arm64-v8a" }
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionName = "1.0.$versionCode"
    }
    signingConfigs { create("release") {
        storeFile = rootProject.file("release.jks")
        storePassword = System.getenv("KS_PASS")
        keyAlias = "mastercode"
        keyPassword = System.getenv("KS_PASS")
    } }
    buildTypes { release { signingConfig = signingConfigs.getByName("release") } }
    lint { checkReleaseBuilds = false }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
}
