plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Застосунок для годинника (Wear OS): плитка KSTAR Статус. Той самий applicationId і той самий ключ підпису,
// що й у телефонного застосунку, – інакше Data Layer не передасть дані між ними.
val keyFile = System.getenv("KSTAR_KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }?.let { file(it) } ?: rootProject.file("release.p12")
val keyPass: String? = System.getenv("KSTAR_KEY_PASS")

// versionCode з android/VERSION: 2.7.2 → 20702. Він росте разом з версією і не залежить від лічильника
// запусків GitHub Actions, який почнеться з 1, якщо workflow перейменувати чи створити заново.
val appVersion = rootProject.file("VERSION").readText().trim()
val appVersionCode = appVersion.split(".").map { it.toInt() }.let { p ->
    require(p.size in 1..3) { "android/VERSION має бути у форматі X.Y.Z: $appVersion" }
    val (major, minor, patch) = (p + listOf(0, 0, 0)).take(3)
    require(minor < 100 && patch < 100) { "android/VERSION: друге й третє число мають бути до 99: $appVersion" }
    major * 10000 + minor * 100 + patch
}

android {
    namespace = "io.github.vlgook.kstarstatus.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.vlgook.kstarstatus"
        minSdk = 30
        targetSdk = 34
        versionCode = System.getenv("KSTAR_VERSION_CODE")?.toInt() ?: appVersionCode
        versionName = System.getenv("KSTAR_VERSION_NAME") ?: appVersion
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation("androidx.wear.tiles:tiles:1.6.2")
    implementation("androidx.wear.protolayout:protolayout:1.4.2")
    implementation("androidx.wear.protolayout:protolayout-expression:1.4.2")
    implementation("androidx.wear:wear-remote-interactions:1.1.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("com.google.guava:guava:33.8.0-android")
}
