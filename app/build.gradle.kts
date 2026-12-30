plugins {
    id("com.android.application")
}

android {
    namespace = "com.kalotrapezis.catboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kalotrapezis.catboard"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // live transcription's WebSocket
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own, only a stub in unit tests
}
