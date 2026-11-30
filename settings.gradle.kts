import java.util.Properties

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "senfo-imagine"

// The Android module needs the Android SDK and Google's Maven repository.
// It is included only when an SDK is configured (Android Studio's local.properties,
// or ANDROID_HOME / ANDROID_SDK_ROOT, as on CI). Everything else builds on any JVM.
fun androidSdkDir(): String? {
    val props = File(rootDir, "local.properties")
    if (props.exists()) {
        val p = Properties().apply { props.inputStream().use { load(it) } }
        p.getProperty("sdk.dir")?.let { return it }
    }
    return System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
}

val withAndroid = androidSdkDir()?.let { File(it).exists() } == true &&
    providers.gradleProperty("senfo.skipAndroid").orNull != "true"

gradle.extra["senfo.withAndroid"] = withAndroid

include(":core", ":desktop")
if (withAndroid) include(":app")
