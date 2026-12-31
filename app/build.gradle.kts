plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.qsstudio.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.qsstudio.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 59
        versionName = "0.8.1"
    }

    flavorDimensions += "channel"
    productFlavors {
        create("stable") {
            dimension = "channel"
            applicationId = "com.qsstudio.app"
            buildConfigField("boolean", "IS_BETA", "false")
            manifestPlaceholders["appName"] = "QS Studio"
            manifestPlaceholders["configAuthority"] = "com.qsstudio.app.config"
            manifestPlaceholders["updateAuthority"] = "com.qsstudio.app.updateprovider"
        }
        create("beta") {
            dimension = "channel"
            applicationId = "com.qsstudio.beta"
            versionNameSuffix = "-beta"
            buildConfigField("boolean", "IS_BETA", "true")
            manifestPlaceholders["appName"] = "QS Studio Beta"
            manifestPlaceholders["configAuthority"] = "com.qsstudio.beta.config"
            manifestPlaceholders["updateAuthority"] = "com.qsstudio.beta.updateprovider"
        }
    }

    val ksFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
    val hasReleaseKeystore = ksFile != null && ksFile.exists()

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
