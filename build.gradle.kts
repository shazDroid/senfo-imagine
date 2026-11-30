// Root build. All plugins are loaded once here (one classloader), so the Kotlin
// and Android Gradle plugins can see each other. The Android plugin is only put
// on the classpath when settings.gradle.kts found an Android SDK.
buildscript {
    val withAndroid = (gradle as ExtensionAware).extra["senfo.withAndroid"] as Boolean
    repositories {
        gradlePluginPortal()
        mavenCentral()
        if (withAndroid) google()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21")
        classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.3.21")
        classpath("org.jetbrains.kotlin:kotlin-serialization:2.3.21")
        classpath("org.jetbrains.compose:compose-gradle-plugin:1.9.3")
        if (withAndroid) classpath("com.android.tools.build:gradle:8.7.3")
    }
}

allprojects {
    repositories {
        mavenCentral()
        val withAndroid = (gradle as ExtensionAware).extra["senfo.withAndroid"] as Boolean
        if (withAndroid) google()
    }
}
