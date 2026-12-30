import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing (vitalix pattern): local.properties, then -P, then env. Never committed.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.let { it.inputStream().use(::load) }
}
fun localProp(key: String): String? = localProps.getProperty(key) ?: project.findProperty(key) as String? ?: System.getenv(key)

val versionProps = Properties().apply {
    rootProject.file("version.properties").takeIf { it.exists() }?.let { it.inputStream().use(::load) }
}

android {
    namespace = "com.chapterly.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.chapterly.app"
        minSdk = 30
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"${localProp("CHAPTERLY_SERVER_URL") ?: ""}\"")
        // In-app updates; fastlane puts its .env in the environment, other builds have none and never check.
        buildConfigField("String", "ZEALOT_ENDPOINT", "\"${localProp("ZEALOT_ENDPOINT") ?: ""}\"")
        // shortcut: the configuration cache keeps this until a build input changes; every release changes version.properties.
        buildConfigField("String", "BUILD_TIME", "\"${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}\"")
    }

    // One Zealot channel each (vitalix pattern); separate app IDs, so both install side by side. Same signing key.
    flavorDimensions += "environment"
    productFlavors {
        create("production") {
            dimension = "environment"
            versionCode = versionProps.getProperty("production.versionCode").toInt()
            versionName = versionProps.getProperty("production.versionName")
            manifestPlaceholders["appName"] = "Chapterly"
            buildConfigField("String", "ZEALOT_CHANNEL_KEY", "\"${localProp("ZEALOT_PROD_CHANNEL_KEY") ?: ""}\"")
        }
        create("beta") {
            dimension = "environment"
            applicationIdSuffix = ".beta"
            versionCode = versionProps.getProperty("beta.versionCode").toInt()
            versionName = versionProps.getProperty("beta.versionName")
            manifestPlaceholders["appName"] = "Chapterly Beta"
            buildConfigField("String", "ZEALOT_CHANNEL_KEY", "\"${localProp("ZEALOT_BETA_CHANNEL_KEY") ?: ""}\"")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = localProp("CHAPTERLY_STORE_FILE")?.let(::file)
            storePassword = localProp("CHAPTERLY_STORE_PASSWORD") ?: ""
            keyAlias = localProp("CHAPTERLY_KEY_ALIAS") ?: ""
            keyPassword = localProp("CHAPTERLY_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = false // no R8 keep rules for kotlinx.serialization / Compose yet; APK size is fine for Zealot
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true // Robolectric
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.squareup.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.squareup.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    constraints {
        // Lint's own classpath pulls the same vulnerable versions as AGP: same floors as the root buildscript.
        libs.bundles.buildcp.floors.get().forEach { add("androidLintTool", it) }
    }
}