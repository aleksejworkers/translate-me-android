import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versions = Properties().apply { rootProject.file("scripts/versions.env").inputStream().use(::load) }

// Android refuses to go back to a lower version, so builds from GitHub and from elsewhere must count the same way.
val commitMinutes = providers.exec { commandLine("git", "log", "-1", "--format=%ct") }
    .standardOutput.asText.get().trim().toLong().div(60).toInt()

// The project's own Telegram key, see docs/TELEGRAM_KEY.md. Without it the app asks the user for a key.
val telegramId = providers.environmentVariable("TELEGRAM_API_ID").getOrElse("").trim()
val telegramHash = providers.environmentVariable("TELEGRAM_API_HASH").getOrElse("").trim()
require(telegramId.isEmpty() && telegramHash.isEmpty() || telegramId.matches(Regex("[0-9]{1,9}")) && telegramHash.matches(Regex("[0-9a-fA-F]{32}"))) {
    "TELEGRAM_API_ID must be a number and TELEGRAM_API_HASH 32 hexadecimal characters"
}

android {
    namespace = "app.translateme"
    // The call library needs 37; targetSdk stays at the tested version.
    compileSdk { version = release(37) { minorApiLevel = 0 } }

    defaultConfig {
        applicationId = "app.translateme"
        minSdk = versions.getProperty("MIN_SDK").toInt()
        targetSdk = 36
        versionCode = commitMinutes
        versionName = "0.2.0"
        buildConfigField("int", "TELEGRAM_API_ID", telegramId.ifEmpty { "0" })
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$telegramHash\"")
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release {
            // The one key of the project, see docs/SIGNING.md. Elsewhere it is the builder's own debug key.
            signingConfig = signingConfigs.getByName("debug")
            // Native code calls back into Kotlin by name; shrinking would save little next to the engines.
            isMinifyEnabled = false
        }
    }
    // Since Android 13 the language of the menu can be chosen in the system settings of the app.
    androidResources { generateLocaleConfig = true }
    // An encrypted block for Google Play, of no use to anybody else.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Compressed libraries halve the download; the phone unpacks them at installation.
    packaging { jniLibs.useLegacyPackaging = true }
    lint { warningsAsErrors = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Downloaded by scripts/fetch-native.sh with a SHA-256 check.
    implementation(files("libs/sherpa-onnx-${versions.getProperty("SHERPA_VERSION")}.aar"))
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Runs the call audio code as the ADB shell user, see docs/CALLS.md.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // The sound of Telegram calls, LGPL-3.0. Signing in is done by TDLib, see scripts/build-telegram.sh.
    implementation("io.github.pytgcalls:ntgcalls:4.0.0-rc04")

    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // android.jar only has stubs of org.json
}
