plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.axionqs.bento"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.axionqs.bento"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1-alpha"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Signed with debug keystore when no release keystore env is provided so CI APKs install immediately.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")
}
