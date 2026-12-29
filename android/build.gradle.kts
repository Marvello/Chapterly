buildscript {
    dependencies {
        constraints {
            // AGP 9.5.3 still pulls versions with open GHSA advisories onto the build classpath (vitalix has the same
            // floors). Never in the APK; drop each once AGP ships it.
            libs.bundles.buildcp.floors.get().forEach { classpath(it) }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
