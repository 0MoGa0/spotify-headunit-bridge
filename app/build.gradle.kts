plugins {
    id("com.android.application")
}

android {
    namespace = "de.dermogga.hubridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.dermogga.hubridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "0.4.1"
        manifestPlaceholders["redirectSchemeName"] = "hubridge"
        manifestPlaceholders["redirectHostName"] = "callback"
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
    // Spotify App Remote SDK (Apache-2.0), fetched by tools/fetch_spotify_sdk.sh
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation(files("libs/spotify-auth-release-2.1.0.aar"))
    implementation("androidx.browser:browser:1.8.0")
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}
