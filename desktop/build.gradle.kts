plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// The shared Compose UI lives in ../ui and is compiled by both this desktop module and the Android app.
// This module exists so the UI compiles, renders headless screenshots and runs UI checks on any JVM
// (including CI and cloud sandboxes without the Android SDK).
sourceSets.main { kotlin.srcDir("../ui/src/main/kotlin") }

val cmp = providers.gradleProperty("senfo.cmpVersion").orNull ?: "1.5.12"
val skiko = providers.gradleProperty("senfo.skikoVersion").orNull ?: "0.7.85.4"

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.compose.runtime:runtime-desktop:$cmp")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:$cmp")
    implementation("org.jetbrains.compose.material3:material3-desktop:$cmp")
    implementation("org.jetbrains.compose.ui:ui-desktop:$cmp")
    implementation("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:$skiko")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    testImplementation(kotlin("test"))
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("senfo.shots", rootProject.file("docs/screenshots").absolutePath)
    systemProperty("java.awt.headless", "true")
    systemProperty("senfo.fonts", rootProject.file("app/src/main/res/font").absolutePath)
}
