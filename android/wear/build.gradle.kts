plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Застосунок для годинника (Wear OS): плитка KSTAR Статус. Той самий applicationId і той самий ключ підпису,
// що й у телефонного застосунку, – інакше Data Layer не передасть дані між ними.
val keyFile = rootProject.file("release.p12")
val keyPass: String? = System.getenv("KSTAR_KEY_PASS")

android {
    namespace = "io.github.vlgook.kstarstatus.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.vlgook.kstarstatus"
        minSdk = 30
        targetSdk = 34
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.wear.protolayout:protolayout-expression:1.2.1")
    implementation("androidx.wear:wear-remote-interactions:1.1.0")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("com.google.guava:guava:33.3.1-android")
}
