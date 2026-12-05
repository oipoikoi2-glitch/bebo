plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nini.commentary"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nini.commentary"
        minSdk = 21
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
        // Fixed channels file URL, set in gradle.properties (channelsUrl=...)
        val channelsUrl = (project.findProperty("channelsUrl") as String?)?.trim() ?: ""
        buildConfigField("String", "DEFAULT_UPDATE_URL", "\"$channelsUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the release APK installs directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        disable += "UnsafeOptInUsageError"
        abortOnError = false
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.core:core-ktx:1.13.1")
}
