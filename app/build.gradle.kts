plugins { id("com.android.application") }

android {
    namespace = "com.v3shn.rhythm"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.v3shn.rhythm"
        minSdk = 16
        targetSdk = 34
        versionCode = 11
        versionName = "1.8.1"
    }

    val keyFile = rootProject.file(".signing/rhythm.p12")
    val passwordFile = rootProject.file(".signing/password")
    val localSigning = if (keyFile.isFile && passwordFile.isFile) {
        signingConfigs.create("localRelease") {
            storeFile = keyFile
            storePassword = passwordFile.readText().trim()
            storeType = "PKCS12"
            keyAlias = "rhythm"
            keyPassword = storePassword
            enableV1Signing = true
            enableV2Signing = true
        }
    } else null
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("debug") }
        release {
            signingConfig = localSigning
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    implementation("com.google.android.exoplayer:exoplayer-core:2.17.1")
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:3.12.13")
}


