import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The version lives in version.properties, written by the Release workflow only.
val versionProps =
    Properties().apply {
        rootProject.file("version.properties").inputStream().use { load(it) }
    }
val appVersionName: String = versionProps.getProperty("versionName")

// versionCode from the semver: 1.2.3 -> 10203. Monotonic as long as minor and
// patch stay under 100, which the Release workflow checks.
val appVersionCode: Int =
    appVersionName.split(".").map { it.toInt() }.let { (major, minor, patch) ->
        major * 10_000 + minor * 100 + patch
    }

// Release signing comes from the environment (the Release workflow), never
// from a file in the repository. Without it the release APK stays unsigned.
val signingStoreFile: String? = System.getenv("SIGNING_STORE_FILE")

android {
    namespace = "co.milcent.gladys"
    compileSdk = 37

    defaultConfig {
        applicationId = "co.milcent.gladys"
        // Android 10: every API used here (PixelCopy, default network callback,
        // WebView visual state callback) exists there.
        minSdk = 29
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (signingStoreFile != null) {
            create("release") {
                storeFile = file(signingStoreFile)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingStoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // Per-app language (Android 13+, system settings): the list comes from the res/values-*
    // folders, so a new translation shows up there by itself.
    androidResources {
        generateLocaleConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Reproducible APKs for Obtainium / F-Droid: no dependency metadata blob.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        checkReleaseBuilds = true
        // Version checks need the network and say nothing about the code.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    testImplementation(libs.junit)
}
