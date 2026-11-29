// Top-level build file where you can add configuration options common to all sub-projects/modules.
// AGP 9.0–9.5 built-in Kotlin loads KGP 2.2.10 unless a higher plugin is on the buildscript
// classpath. litertlm-android 0.18.1 needs a compiler that can read Kotlin metadata 2.4.0.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
}
