plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Підпис релізу: ключ android/release.p12, пароль – із секрету KSTAR_KEY_PASS у GitHub Actions
val keyFile = rootProject.file("release.p12")
val keyPass: String? = System.getenv("KSTAR_KEY_PASS")

android {
    namespace = "io.github.vlgook.kstarstatus"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.vlgook.kstarstatus"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("KSTAR_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("KSTAR_VERSION_NAME") ?: "1.0.0"
    }

    signingConfigs {
        if (keyFile.exists() && !keyPass.isNullOrEmpty()) {
            create("release") {
                storeFile = keyFile
                storePassword = keyPass
                keyAlias = "kstar"
                keyPassword = keyPass
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    // play-services-wearable тягне старий fragment; ActivityResult API потребує fragment ≥ 1.3
    implementation("androidx.fragment:fragment-ktx:1.8.5")
}
