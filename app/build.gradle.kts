plugins {
    id("com.android.application")
}

android {
    namespace = "de.moga.hubridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.moga.hubridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.media:media:1.8.0")
    testImplementation("junit:junit:4.13.2")
}
