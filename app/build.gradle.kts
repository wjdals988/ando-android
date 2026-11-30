plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val naverMapClientId = providers.gradleProperty("NAVER_MAP_CLIENT_ID")
    .orElse(providers.environmentVariable("NAVER_MAP_CLIENT_ID"))
    .orElse("")
    .get()
    .trim()
require(naverMapClientId.matches(Regex("[A-Za-z0-9_-]{0,128}"))) {
    "NAVER_MAP_CLIENT_ID must be the Android Maps Client ID from NAVER Cloud Platform."
}

val useNaverMap = naverMapClientId.isNotBlank()
if (useNaverMap) {
    layout.buildDirectory.set(layout.projectDirectory.dir("build/naver"))
}

android {
    sourceSets.named("main") {
        java.srcDir(if (useNaverMap) "src/naver/java" else "src/openMap/java")
    }
    namespace = "com.wjdals988.saferoot"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wjdals988.saferoot"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "1.7.0"
        buildConfigField("String", "NAVER_MAP_CLIENT_ID", "\"$naverMapClientId\"")
    }

    val releaseKeystore = providers.environmentVariable("GILGYEOT_KEYSTORE_PATH")
    if (releaseKeystore.isPresent) {
        signingConfigs.create("upload") {
            storeFile = file(releaseKeystore.get())
            storePassword = providers.environmentVariable("GILGYEOT_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("GILGYEOT_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("GILGYEOT_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
        }
    }
    androidResources {
        noCompress += "gzip"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    if (useNaverMap) implementation("com.naver.maps:map-sdk:3.24.1")

    testImplementation("junit:junit:4.13.2")
}
