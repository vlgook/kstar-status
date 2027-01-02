plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Підпис релізу: файл із KSTAR_KEYSTORE_FILE (секрет CI) або android/release.p12, пароль – KSTAR_KEY_PASS
val keyFile = System.getenv("KSTAR_KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }?.let { file(it) } ?: rootProject.file("release.p12")
val keyPass: String? = System.getenv("KSTAR_KEY_PASS")

// Код сторінки статусів вшивається в APK: dash.html, disclaimer.js і chart.umd.js з кореня репозиторію та web/android.js.
// Застосунок віддає їх WebView замість GitHub Pages (BundledWeb.kt), тож вони потрапляють до користувачів
// лише з новою версією APK.
abstract class BundleWebTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val dash: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val disclaimer: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val androidJs: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val chartJs: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile.resolve("kstar-status")
        out.deleteRecursively()
        dash.get().asFile.copyTo(out.resolve("dash.html"))
        disclaimer.get().asFile.copyTo(out.resolve("disclaimer.js"))
        androidJs.get().asFile.copyTo(out.resolve("android/web/android.js"))
        chartJs.get().asFile.copyTo(out.resolve("chart.umd.js"))
    }
}

val bundleWeb = tasks.register<BundleWebTask>("bundleWeb") {
    dash.set(rootProject.file("../dash.html"))
    disclaimer.set(rootProject.file("../disclaimer.js"))
    androidJs.set(rootProject.file("web/android.js"))
    chartJs.set(rootProject.file("../chart.umd.js"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleWeb, BundleWebTask::outputDir)
    }
}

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
    namespace = "io.github.vlgook.kstarstatus"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.vlgook.kstarstatus"
        minSdk = 26
        targetSdk = 35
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
    testOptions {
        unitTests.isReturnDefaultValues = true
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
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    // play-services-wearable тягне старий fragment; ActivityResult API потребує fragment ≥ 1.3
    implementation("androidx.fragment:fragment-ktx:1.9.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
