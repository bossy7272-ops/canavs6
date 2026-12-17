plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "PORTAL_URL", "\"https://opushub.in/canvas-field/BZwDLXosve2PGPEoc4Wq\"")
        buildConfigField("String", "API_ORIGIN", "\"https://opushub.in\"")
        buildConfigField("String", "BUSINESS_ID", "\"BZwDLXosve2PGPEoc4Wq\"")
        buildConfigField("String", "BUSINESS_NAME", "\"SOUNDARYA SAPPHIRES\"")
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

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
