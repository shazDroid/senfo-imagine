plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

android {
    namespace = "app.senfo"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.senfo.imagine"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Default server for debug builds; users change it in Settings. Never a key.
        buildConfigField("String", "DEFAULT_PROXY", "\"${providers.gradleProperty("senfo.proxyUrl").getOrElse("")}\"")
    }

    // Release signing comes from the environment (CI secrets or a local keystore), never from the repo.
    // Without it, release builds fall back to the debug key so they still build, and say so.
    val ks = System.getenv("SENFO_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = ks
            storePassword = System.getenv("SENFO_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("SENFO_KEY_ALIAS")
            keyPassword = System.getenv("SENFO_KEY_PASSWORD") ?: System.getenv("SENFO_KEYSTORE_PASSWORD")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").also {
                logger.warn("Senfo: SENFO_KEYSTORE_FILE not set, release build is signed with the debug key (not for the Play Store).")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].java.srcDirs("src/main/kotlin", "../ui/src/main/kotlin")

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("io.github.dokar3:quickjs-kt:1.0.3")

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}
