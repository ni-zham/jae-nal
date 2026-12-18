import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Stamped by .github/workflows/release.yml so every tag gets a monotonically
// increasing versionCode: -PversionCode=123 -PversionName=0.3.0
val appVersionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
val appVersionName = (findProperty("versionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.2.0"

android {
    namespace = "com.stlyz.jaenal"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.stlyz.jaenal"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildFeatures {
        compose = true
    }

    // Release signing is opt-in: either android/keystore.properties (see
    // keystore.properties.example) or JAENAL_KEYSTORE* environment variables.
    // Without either, release builds stay unsigned so a plain clone can still
    // build debug APKs without any secret on the machine.
    val signingProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    fun signingValue(key: String, env: String): String? =
        signingProps.getProperty(key) ?: System.getenv(env)

    val keystorePath = signingValue("storeFile", "JAENAL_KEYSTORE")
    val keystoreFile = keystorePath?.let { file(it) }
    val signingReady = keystoreFile?.exists() == true

    signingConfigs {
        if (signingReady) {
            create("release") {
                storeFile = keystoreFile
                storePassword = signingValue("storePassword", "JAENAL_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "JAENAL_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "JAENAL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].jniLibs.srcDirs(
        "src/main/jniLibs",
        // Produced by scripts/build-rust.sh
        rootProject.projectDir.parentFile.resolve("rust/target/jniLibs").absolutePath,
    )
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit)

    // Instrumented tests need a device or an emulator; they are not part of the
    // debug APK, only of the androidTest variant.
    androidTestImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

/**
 * Builds the Rust core for every target ABI and drops the .so files into
 * rust/target/jniLibs, which is on the jniLibs path above.
 *
 * Kept non-fatal so that `./gradlew` still syncs on machines without a Rust
 * toolchain; run scripts/build-rust.sh by hand in that case.
 */
val buildRust by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir.parentFile.resolve("rust")
    commandLine("bash", "build-android.sh")
    isIgnoreExitValue = true
}

tasks.named("preBuild") {
    dependsOn(buildRust)
}
