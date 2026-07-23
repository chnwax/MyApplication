plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    id("org.jetbrains.kotlin.plugin.parcelize") version "1.9.23" apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}