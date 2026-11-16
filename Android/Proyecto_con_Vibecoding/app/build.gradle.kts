plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.nexoriego.iot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexoriego.iot"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "3.0"
    }

    buildFeatures {
        viewBinding = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.constraintlayout)
    implementation(libs.lifecycle.livedata)
    implementation(libs.paho.mqtt)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
