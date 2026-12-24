plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.udprdp.sender"
    compileSdk = 35
    testOptions.unitTests.isIncludeAndroidResources = true
    buildFeatures { aidl = true }
    defaultConfig {
        applicationId = "com.udprdp.sender"
        minSdk = 29
        targetSdk = 35
        versionCode = providers.gradleProperty("versionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("versionName").orElse("1.0.1").get()
    }
    // CI signs the unsigned APK with the permanent release certificate and lineage.
    buildTypes {
        debug { signingConfig = null }
        release { signingConfig = null; isMinifyEnabled = false }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation(project(":common"))
    implementation(project(":receiver"))
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
