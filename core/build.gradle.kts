plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation("io.github.dokar3:quickjs-kt:1.0.3")
    implementation("com.anthropic:anthropic-java:3.3.0")
}

tasks.test { useJUnitPlatform() }

tasks.withType<Test>().configureEach {
    systemProperty("senfo.shots", rootProject.file("docs/screenshots").absolutePath)
}
