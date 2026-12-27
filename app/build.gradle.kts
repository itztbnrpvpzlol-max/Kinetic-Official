import java.net.URL

plugins {
    id("com.android.application") version "8.9.1"
    id("org.jetbrains.kotlin.android") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
}

val interGeneratedRes = layout.buildDirectory.dir("generated/res/inter")
val interGeneratedAssets = layout.buildDirectory.dir("generated/assets/inter")
// CI injects the same private upload key for every APK so Android accepts in-place updates.
val kineticCiKeystore = rootProject.file("app/kinetic-upload.jks")

android {
    namespace = "com.kinetic.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kinetic.app"
        minSdk = 26
        targetSdk = 34
        // CI supplies a unique, monotonically increasing version for every APK build.
        // Local builds retain the last checked-in fallback values.
        versionCode = providers.gradleProperty("KINETIC_VERSION_CODE").orElse("3").get().toInt()
        versionName = providers.gradleProperty("KINETIC_VERSION_NAME").orElse("0.3").get()
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${providers.gradleProperty("KINETIC_GOOGLE_WEB_CLIENT_ID").orElse("852877674611-arfisnhki1lst5o734gmcjoqga2ejk8b.apps.googleusercontent.com").get()}\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3", "-ffast-math")
            }
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
        prefab = true
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    signingConfigs {
        create("ci") {
            storeFile = kineticCiKeystore
            storePassword = System.getenv("KINETIC_KEYSTORE_PASSWORD") ?: ""
            keyAlias = "kinetic-upload"
            keyPassword = System.getenv("KINETIC_KEYSTORE_PASSWORD") ?: ""
        }
    }

    buildTypes {
        debug {
            // Local builds keep Android's normal local debug key; CI uses the persistent key.
            if (kineticCiKeystore.exists()) signingConfig = signingConfigs.getByName("ci")
        }
        // The build CI ships to the phone. NOT debuggable: a debug APK runs Compose, the JVM and every Kotlin loop
        // unoptimized (ART cannot AOT-compile debuggable apps, Compose keeps its runtime sanity checks on), which
        // makes the whole app several times slower than it really is. Same signing key as debug, so it installs
        // over the existing app in place. Code shrinking stays off so reflection / JNI cannot break.
        create("optimized") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
            signingConfig = if (kineticCiKeystore.exists()) signingConfigs.getByName("ci") else signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    sourceSets.getByName("main").res.srcDir(interGeneratedRes)
    sourceSets.getByName("main").assets.srcDir(interGeneratedAssets)
    sourceSets.getByName("main").jniLibs.srcDir("src/main/cpp/ffmpeg/prebuilt")
}

val downloadInterAssets by tasks.registering {
    val fontFile = interGeneratedRes.map { it.file("font/inter_variable.ttf") }
    val licenseFile = interGeneratedAssets.map { it.file("fonts/Inter-OFL.txt") }
    val oswaldFontFile = interGeneratedRes.map { it.file("font/oswald_variable.ttf") }
    val oswaldLicenseFile = interGeneratedAssets.map { it.file("fonts/Oswald-OFL.txt") }
    outputs.files(fontFile, licenseFile, oswaldFontFile, oswaldLicenseFile)

    doLast {
        // GitHub's raw host returns the odd 503, so retry before failing the build.
        fun fetch(address: String): java.io.InputStream {
            var attempt = 1
            while (true) {
                try {
                    return URL(address).openConnection().apply {
                        connectTimeout = 20_000
                        readTimeout = 30_000
                    }.getInputStream()
                } catch (e: java.io.IOException) {
                    if (attempt >= 6) throw e
                    Thread.sleep(attempt * 5_000L)
                    attempt++
                }
            }
        }
        val font = fontFile.get().asFile
        font.parentFile.mkdirs()
        fetch("https://raw.githubusercontent.com/google/fonts/main/ofl/inter/Inter%5Bopsz%2Cwght%5D.ttf")
            .use { input -> font.outputStream().use { output -> input.copyTo(output) } }
        require(font.length() > 100_000L) { "Inter font download was incomplete." }

        val license = licenseFile.get().asFile
        license.parentFile.mkdirs()
        fetch("https://raw.githubusercontent.com/google/fonts/main/ofl/inter/OFL.txt")
            .use { input -> license.outputStream().use { output -> input.copyTo(output) } }
        require(license.length() > 1_000L) { "Inter OFL license download was incomplete." }
        val oswaldFont = oswaldFontFile.get().asFile
        oswaldFont.parentFile.mkdirs()
        fetch("https://raw.githubusercontent.com/google/fonts/main/ofl/oswald/Oswald%5Bwght%5D.ttf")
            .use { input -> oswaldFont.outputStream().use { output -> input.copyTo(output) } }
        require(oswaldFont.length() > 50_000L) { "Oswald font download was incomplete." }

        val oswaldLicense = oswaldLicenseFile.get().asFile
        oswaldLicense.parentFile.mkdirs()
        fetch("https://raw.githubusercontent.com/google/fonts/main/ofl/oswald/OFL.txt")
            .use { input -> oswaldLicense.outputStream().use { output -> input.copyTo(output) } }
        require(oswaldLicense.length() > 1_000L) { "Oswald OFL license download was incomplete." }

    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadInterAssets)
}

dependencies {
    implementation("com.google.mlkit:translate:17.0.3")
    val bom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Media3 1.5.1 requires compileSdk 35.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")

}
